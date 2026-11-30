package com.rjnsdev.linklift.app


import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat
import com.rjnsdev.linklift.app.util.AudioToMp3Converter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.Locale
import java.util.PriorityQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.min
import com.rjnsdev.linklift.app.util.buildGoogleVideoChunkUrl
import com.rjnsdev.linklift.app.util.deleteDownloadedPhysicalFile
import com.rjnsdev.linklift.app.util.findExistingMediaFile
import com.rjnsdev.linklift.app.util.isYouTubeUrl
import com.rjnsdev.linklift.app.util.mergeJobToDownloadId

class MergeDownloadService : Service() {
    companion object {
        /** New id so devices that already created the old LOW-importance channel get DEFAULT. */
        const val CHANNEL_ID = "linklift_merge_downloads_progress"
        const val SUMMARY_NOTIFICATION_ID = 41010

        const val ACTION_START_MERGE = "com.rjnsdev.linklift.action.MERGE_START"
        const val ACTION_CANCEL_MERGE = "com.rjnsdev.linklift.action.MERGE_CANCEL"

        const val EXTRA_JOB_ID = "job_id"
        const val EXTRA_VIDEO_URL = "video_url"
        const val EXTRA_VIDEO_EXT = "video_ext"
        const val EXTRA_VIDEO_HEADERS = "video_headers"
        const val EXTRA_VIDEO_SIZE = "video_size"
        const val EXTRA_AUDIO_URL = "audio_url"
        const val EXTRA_AUDIO_EXT = "audio_ext"
        const val EXTRA_AUDIO_HEADERS = "audio_headers"
        const val EXTRA_AUDIO_SIZE = "audio_size"
        const val EXTRA_OUTPUT_FILENAME = "output_filename"
        const val EXTRA_TITLE = "title"
        const val EXTRA_DESCRIPTION = "description"
        const val EXTRA_SOURCE_URL = "source_url"
        const val EXTRA_MIME_TYPE = "mime_type"
        const val EXTRA_SUBFOLDER = "subfolder"
        const val EXTRA_IS_PRIORITY = "is_priority"
        const val EXTRA_CONFLICT_BEHAVIOR = "conflict_behavior"
        const val EXTRA_SUBTITLE_URL = "subtitle_url"
        const val EXTRA_SUBTITLE_EXT = "subtitle_ext"
        const val EXTRA_DOWNLOAD_SUBTITLES = "download_subtitles"
        const val EXTRA_THUMBNAIL_URL = "thumbnail_url"
        const val EXTRA_DOWNLOAD_THUMBNAILS = "download_thumbnails"
        const val EXTRA_VIDEO_DESCRIPTION = "video_description"
        const val EXTRA_DOWNLOAD_DESCRIPTIONS = "download_descriptions"

        private const val DOWNLOAD_MAX_ATTEMPTS = 4
        private const val DOWNLOAD_RETRY_BASE_MS = 1_000L
        private const val DOWNLOAD_RETRY_MAX_MS = 8_000L

        fun sanitizeSubfolder(name: String?): String {
            if (name.isNullOrBlank()) return ""
            return name.trim()
                .trim('/', '\\', '.')
                .replace(Regex("""[\\:*?"<>|]+"""), "_")
                .replace(Regex("""/+"""), "/")
                .take(80)
        }

        private val runningJobIds = ConcurrentHashMap.newKeySet<String>()

        fun isJobActive(jobId: String): Boolean = runningJobIds.contains(jobId)

        fun getActiveJobIds(): Set<String> = runningJobIds.toSet()

        internal fun markJobActiveForTest(jobId: String) {
            runningJobIds.add(jobId)
        }

        internal fun clearActiveJobsForTest() {
            runningJobIds.clear()
        }

        internal var startForegroundServiceInvoker: ((Context, Intent) -> Unit) = { ctx, intent ->
            androidx.core.content.ContextCompat.startForegroundService(ctx, intent)
        }

        fun enqueue(
            context: Context? = null,
            request: MergeDownloadRequest,
        ) {
            if (request.videoUrl.isBlank() && request.audioUrl.isBlank()) {
                runningJobIds.remove(request.jobId)
                val failedRecord = MergeJobRecord(
                    id = request.jobId,
                    title = request.title.ifBlank { "Merge download" },
                    description = request.description,
                    sourceUrl = request.sourceUrl,
                    outputFileName = request.outputFileName.ifBlank { "${request.jobId}.mp4" },
                    state = MergeJobState.Failed,
                    videoBytes = 0L,
                    videoTotal = request.videoSize,
                    audioBytes = 0L,
                    audioTotal = request.audioSize,
                    resultUri = null,
                    errorMessage = MergeJobStore.ERROR_EMPTY_MEDIA_URL,
                    updatedAt = System.currentTimeMillis(),
                    mimeType = request.mimeType.ifBlank { "video/mp4" },
                    subfolder = sanitizeSubfolder(request.subfolder).takeIf { it.isNotBlank() },
                )
                MergeJobStore.upsert(failedRecord, context)
                return
            }
            val nonNullContext = context ?: return
            runningJobIds.add(request.jobId)
            val intent = Intent(nonNullContext, MergeDownloadService::class.java).apply {
                action = ACTION_START_MERGE
                putExtra(EXTRA_JOB_ID, request.jobId)
                putExtra(EXTRA_SOURCE_URL, request.sourceUrl)
                putExtra(EXTRA_TITLE, request.title)
                putExtra(EXTRA_DESCRIPTION, request.description)
                putExtra(EXTRA_OUTPUT_FILENAME, request.outputFileName)
                putExtra(EXTRA_MIME_TYPE, request.mimeType)
                putExtra(EXTRA_SUBFOLDER, sanitizeSubfolder(request.subfolder))
                putExtra(EXTRA_VIDEO_URL, request.videoUrl)
                putExtra(EXTRA_VIDEO_EXT, request.videoExt)
                putExtra(EXTRA_VIDEO_SIZE, request.videoSize)
                putExtra(EXTRA_VIDEO_HEADERS, headersToBundle(request.videoHeaders))
                putExtra(EXTRA_AUDIO_URL, request.audioUrl)
                putExtra(EXTRA_AUDIO_EXT, request.audioExt)
                putExtra(EXTRA_AUDIO_SIZE, request.audioSize)
                putExtra(EXTRA_AUDIO_HEADERS, headersToBundle(request.audioHeaders))
                putExtra(EXTRA_IS_PRIORITY, request.isPriority)
                putExtra(EXTRA_CONFLICT_BEHAVIOR, request.conflictBehavior)
                putExtra(EXTRA_SUBTITLE_URL, request.subtitleUrl)
                putExtra(EXTRA_SUBTITLE_EXT, request.subtitleExt)
                putExtra(EXTRA_DOWNLOAD_SUBTITLES, request.downloadSubtitles)
                putExtra(EXTRA_THUMBNAIL_URL, request.thumbnailUrl)
                putExtra(EXTRA_DOWNLOAD_THUMBNAILS, request.downloadThumbnails)
                putExtra(EXTRA_VIDEO_DESCRIPTION, request.videoDescription)
                putExtra(EXTRA_DOWNLOAD_DESCRIPTIONS, request.downloadDescriptions)
            }
            startForegroundServiceInvoker(nonNullContext, intent)
        }

        fun enqueue(
            context: Context? = null,
            jobId: String,
            sourceUrl: String,
            title: String,
            description: String,
            outputFileName: String,
            mimeType: String,
            videoUrl: String,
            videoExt: String,
            videoHeaders: Map<String, String>,
            videoSize: Long,
            audioUrl: String,
            audioExt: String,
            audioHeaders: Map<String, String>,
            audioSize: Long,
            subfolder: String? = null,
            isPriority: Boolean = false,
            conflictBehavior: String? = null,
            subtitleUrl: String? = null,
            subtitleExt: String? = null,
            downloadSubtitles: Boolean = false,
            thumbnailUrl: String? = null,
            downloadThumbnails: Boolean = false,
            videoDescription: String? = null,
            downloadDescriptions: Boolean = false,
        ) {
            enqueue(
                context = context,
                request = MergeDownloadRequest(
                    jobId = jobId,
                    sourceUrl = sourceUrl,
                    title = title,
                    description = description,
                    outputFileName = outputFileName,
                    mimeType = mimeType,
                    videoUrl = videoUrl,
                    videoExt = videoExt,
                    videoHeaders = videoHeaders,
                    videoSize = videoSize,
                    audioUrl = audioUrl,
                    audioExt = audioExt,
                    audioHeaders = audioHeaders,
                    audioSize = audioSize,
                    subfolder = subfolder,
                    isPriority = isPriority,
                    conflictBehavior = conflictBehavior,
                    subtitleUrl = subtitleUrl,
                    subtitleExt = subtitleExt,
                    downloadSubtitles = downloadSubtitles,
                    thumbnailUrl = thumbnailUrl,
                    downloadThumbnails = downloadThumbnails,
                    videoDescription = videoDescription,
                    downloadDescriptions = downloadDescriptions,
                )
            )
        }

        fun cancel(context: Context, jobId: String) {
            val intent = Intent(context, MergeDownloadService::class.java).apply {
                action = ACTION_CANCEL_MERGE
                putExtra(EXTRA_JOB_ID, jobId)
            }
            context.startService(intent)
        }

        private fun headersToBundle(headers: Map<String, String>): Bundle {
            val bundle = Bundle()
            headers.forEach { (key, value) -> bundle.putString(key, value) }
            return bundle
        }

        private fun bundleToHeaders(bundle: Bundle?): Map<String, String> {
            if (bundle == null || bundle.isEmpty) return emptyMap()
            return buildMap {
                bundle.keySet().forEach { key ->
                    val value = bundle.getString(key)
                    if (!value.isNullOrBlank()) put(key, value)
                }
            }
        }

        internal fun resolveGoogleVideoExpectedSize(url: String, metadataSize: Long?): Long? {
            val clen = url.toHttpUrlOrNull()?.queryParameter("clen")?.toLongOrNull()?.takeIf { it > 0L }
            return clen ?: metadataSize?.takeIf { it > 0L }
        }

        internal fun parseContentRangeTotal(contentRange: String?): Long? {
            if (contentRange.isNullOrBlank()) return null
            val totalPart = contentRange.substringAfter('/', "").trim()
            return totalPart.toLongOrNull()?.takeIf { it > 0L }
        }

        internal fun calculateSamplePts(
            rawPts: Long,
            isAudio: Boolean,
            lastAudioPts: Long = -1L,
            firstPtsOffset: Long = 0L,
        ): Long {
            val normalizedPts = if (firstPtsOffset < 0L) {
                maxOf(rawPts - firstPtsOffset, 0L)
            } else {
                maxOf(rawPts, 0L)
            }
            return if (isAudio) {
                if (normalizedPts <= lastAudioPts) lastAudioPts + 1L else normalizedPts
            } else {
                // Video frames (especially H.264 / H.265 with B-frames) arrive in decode order (DTS).
                // Their presentation timestamps (PTS) are naturally non-monotonic.
                // We must preserve the original container presentation timestamps to prevent frame judder and stutter.
                normalizedPts
            }
        }
    }

    private data class QueuedTask(
        val jobId: String,
        val isPriority: Boolean,
        val sequenceNumber: Long,
        val execute: suspend () -> Unit,
    ) : Comparable<QueuedTask> {
        override fun compareTo(other: QueuedTask): Int {
            if (this.isPriority != other.isPriority) {
                return if (this.isPriority) -1 else 1
            }
            return this.sequenceNumber.compareTo(other.sequenceNumber)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = mutableMapOf<String, Job>()
    private val pendingQueue = PriorityQueue<QueuedTask>()
    private val queueMutex = Mutex()
    private val taskSequence = AtomicLong(0L)
    private var activeWorkerCount = 0
    private val notificationManager by lazy {
        getSystemService(NOTIFICATION_SERVICE) as NotificationManager
    }
    private val okHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            // No per-chunk read timeout — large CDN streams can pause briefly on mobile networks.
            .readTimeout(0, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        MergeJobStore.ensureLoaded(applicationContext)
        ensureNotificationChannel()
        serviceScope.launch { observeJobsForSummary() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_MERGE -> handleStart(intent)
            ACTION_CANCEL_MERGE -> handleCancel(intent.getStringExtra(EXTRA_JOB_ID))
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        val jobsToClean = synchronized(activeJobs) { activeJobs.keys.toList() }
        jobsToClean.forEach { runningJobIds.remove(it) }
        serviceScope.launch {
            queueMutex.withLock { pendingQueue.clear() }
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    internal var startForegroundDispatcher: ((MergeJobRecord) -> Unit)? = null
    internal var stopForegroundDispatcher: (() -> Unit)? = null
    internal var stopSelfDispatcher: (() -> Unit)? = null

    internal fun hasActiveWork(): Boolean =
        runningJobIds.isNotEmpty() || synchronized(activeJobs) { activeJobs.isNotEmpty() }

    internal fun handleStart(intent: Intent) {
        val jobId = intent.getStringExtra(EXTRA_JOB_ID)
        val request = MergeDownloadRequest(
            jobId = jobId ?: "unknown",
            sourceUrl = intent.getStringExtra(EXTRA_SOURCE_URL).orEmpty(),
            title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Merge download" },
            description = intent.getStringExtra(EXTRA_DESCRIPTION).orEmpty(),
            outputFileName = intent.getStringExtra(EXTRA_OUTPUT_FILENAME).orEmpty().ifBlank { "${jobId ?: "unknown"}.mp4" },
            mimeType = intent.getStringExtra(EXTRA_MIME_TYPE).orEmpty().ifBlank { "video/mp4" },
            videoUrl = intent.getStringExtra(EXTRA_VIDEO_URL).orEmpty(),
            videoExt = intent.getStringExtra(EXTRA_VIDEO_EXT).orEmpty().ifBlank { "mp4" },
            videoHeaders = bundleToHeaders(intent.getBundleExtra(EXTRA_VIDEO_HEADERS)),
            videoSize = intent.getLongExtra(EXTRA_VIDEO_SIZE, 0L),
            audioUrl = intent.getStringExtra(EXTRA_AUDIO_URL).orEmpty(),
            audioExt = intent.getStringExtra(EXTRA_AUDIO_EXT).orEmpty().ifBlank { "m4a" },
            audioHeaders = bundleToHeaders(intent.getBundleExtra(EXTRA_AUDIO_HEADERS)),
            audioSize = intent.getLongExtra(EXTRA_AUDIO_SIZE, 0L),
            subfolder = sanitizeSubfolder(intent.getStringExtra(EXTRA_SUBFOLDER)).takeIf { it.isNotBlank() },
            isPriority = intent.getBooleanExtra(EXTRA_IS_PRIORITY, false),
            conflictBehavior = intent.getStringExtra(EXTRA_CONFLICT_BEHAVIOR),
            subtitleUrl = intent.getStringExtra(EXTRA_SUBTITLE_URL),
            subtitleExt = intent.getStringExtra(EXTRA_SUBTITLE_EXT),
            downloadSubtitles = intent.getBooleanExtra(EXTRA_DOWNLOAD_SUBTITLES, false),
            thumbnailUrl = intent.getStringExtra(EXTRA_THUMBNAIL_URL),
            downloadThumbnails = intent.getBooleanExtra(EXTRA_DOWNLOAD_THUMBNAILS, false),
            videoDescription = intent.getStringExtra(EXTRA_VIDEO_DESCRIPTION),
            downloadDescriptions = intent.getBooleanExtra(EXTRA_DOWNLOAD_DESCRIPTIONS, false),
        )

        processStartMerge(request)
    }

    internal fun processStartMerge(request: MergeDownloadRequest) {
        val jobId = request.jobId
        if (jobId.isBlank() || jobId == "unknown") {
            val fallback = MergeJobRecord(
                id = "unknown",
                title = "Merge download",
                description = "",
                sourceUrl = "",
                outputFileName = "unknown.mp4",
                state = MergeJobState.Failed,
                videoBytes = 0L,
                videoTotal = 0L,
                audioBytes = 0L,
                audioTotal = 0L,
                resultUri = null,
                errorMessage = "Invalid job id",
                updatedAt = System.currentTimeMillis(),
                mimeType = "video/mp4",
            )
            val activeRecord = MergeJobStore.snapshot().values.firstOrNull { it.state in ACTIVE_STATES }
            startForegroundIfNeeded(activeRecord ?: fallback)
            if (!hasActiveWork()) {
                stopForegroundCompat()
                stopSelfCompat()
            }
            return
        }

        if (request.videoUrl.isBlank() && request.audioUrl.isBlank()) {
            runningJobIds.remove(jobId)
            val failedRecord = MergeJobRecord(
                id = jobId,
                title = request.title,
                description = request.description,
                sourceUrl = request.sourceUrl,
                outputFileName = request.outputFileName,
                state = MergeJobState.Failed,
                videoBytes = 0L,
                videoTotal = 0L,
                audioBytes = 0L,
                audioTotal = 0L,
                resultUri = null,
                errorMessage = MergeJobStore.ERROR_EMPTY_MEDIA_URL,
                updatedAt = System.currentTimeMillis(),
                mimeType = request.mimeType,
                subfolder = request.subfolder,
            )
            MergeJobStore.upsert(failedRecord, runCatching { applicationContext }.getOrNull())
            val activeRecord = MergeJobStore.snapshot().values.firstOrNull { it.state in ACTIVE_STATES }
            startForegroundIfNeeded(activeRecord ?: failedRecord)
            if (!hasActiveWork()) {
                stopForegroundCompat()
                stopSelfCompat()
            }
            return
        }

        runningJobIds.add(jobId)
        val initial = MergeJobRecord(
            id = jobId,
            title = request.title,
            description = request.description,
            sourceUrl = request.sourceUrl,
            outputFileName = request.outputFileName,
            state = MergeJobState.Queued,
            videoBytes = 0L,
            videoTotal = request.videoSize,
            audioBytes = 0L,
            audioTotal = request.audioSize,
            resultUri = null,
            errorMessage = null,
            updatedAt = System.currentTimeMillis(),
            mimeType = request.mimeType,
            subfolder = request.subfolder,
        )
        MergeJobStore.upsert(initial, runCatching { applicationContext }.getOrNull())
        startForegroundIfNeeded(initial)

        val task = QueuedTask(
            jobId = jobId,
            isPriority = request.isPriority,
            sequenceNumber = taskSequence.incrementAndGet(),
            execute = {
                runMergeJob(request)
            }
        )

        serviceScope.launch {
            queueMutex.withLock {
                if (activeJobs[jobId]?.isActive == true) return@withLock
                pendingQueue.add(task)
                drainQueueLocked()
            }
        }
    }

    internal fun processStartMerge(
        jobId: String?,
        videoUrl: String,
        audioUrl: String,
        title: String,
        description: String,
        outputFileName: String,
        mimeType: String,
        sourceUrl: String,
        videoExt: String = "mp4",
        audioExt: String = "m4a",
        videoSize: Long = 0L,
        audioSize: Long = 0L,
        videoHeaders: Map<String, String> = emptyMap(),
        audioHeaders: Map<String, String> = emptyMap(),
        subfolder: String? = null,
        isPriority: Boolean = false,
        conflictBehavior: String? = null,
        subtitleUrl: String? = null,
        subtitleExt: String? = null,
        downloadSubtitles: Boolean = false,
        thumbnailUrl: String? = null,
        downloadThumbnails: Boolean = false,
        videoDescription: String? = null,
        downloadDescriptions: Boolean = false,
    ) {
        processStartMerge(
            MergeDownloadRequest(
                jobId = jobId ?: "unknown",
                sourceUrl = sourceUrl,
                title = title,
                description = description,
                outputFileName = outputFileName,
                mimeType = mimeType,
                videoUrl = videoUrl,
                videoExt = videoExt,
                videoHeaders = videoHeaders,
                videoSize = videoSize,
                audioUrl = audioUrl,
                audioExt = audioExt,
                audioHeaders = audioHeaders,
                audioSize = audioSize,
                subfolder = subfolder,
                isPriority = isPriority,
                conflictBehavior = conflictBehavior,
                subtitleUrl = subtitleUrl,
                subtitleExt = subtitleExt,
                downloadSubtitles = downloadSubtitles,
                thumbnailUrl = thumbnailUrl,
                downloadThumbnails = downloadThumbnails,
                videoDescription = videoDescription,
                downloadDescriptions = downloadDescriptions,
            )
        )
    }

    private fun drainQueueLocked() {
        while (activeWorkerCount < 2 && pendingQueue.isNotEmpty()) {
            val nextTask = pendingQueue.poll() ?: break
            activeWorkerCount++
            val job = serviceScope.launch {
                try {
                    nextTask.execute()
                } finally {
                    queueMutex.withLock {
                        activeWorkerCount--
                        drainQueueLocked()
                    }
                    onJobFinished(nextTask.jobId)
                }
            }
            activeJobs[nextTask.jobId] = job
        }
    }

    private fun handleCancel(jobId: String?) {
        if (jobId.isNullOrBlank()) return
        serviceScope.launch {
            queueMutex.withLock {
                pendingQueue.removeIf { it.jobId == jobId }
                activeJobs.remove(jobId)?.cancel()
            }
            MergeJobStore.update(applicationContext, jobId) { record ->
                if (record.state == MergeJobState.Completed) record
                else record.copy(
                    state = MergeJobState.Cancelled,
                    errorMessage = "Cancelled by user",
                )
            }
            onJobFinished(jobId)
        }
    }

    private suspend fun onJobFinished(jobId: String) {
        runningJobIds.remove(jobId)
        queueMutex.withLock {
            activeJobs.remove(jobId)
            if (activeJobs.isEmpty() && pendingQueue.isEmpty() && activeWorkerCount == 0) {
                stopForegroundCompat()
                stopSelfCompat()
            }
        }
    }

    private suspend fun runMergeJob(request: MergeDownloadRequest) {
        val conflictPolicy = FileConflictBehavior.fromStorageKey(request.conflictBehavior)
        val resolution = FileConflictResolver.resolve(applicationContext, request.outputFileName, request.subfolder, conflictPolicy)
        if (resolution is FileConflictResolution.Skip) {
            updateState(request.jobId) {
                it.copy(
                    state = MergeJobState.Completed,
                    resultUri = resolution.existingUri.toString(),
                    description = "Skipped (already exists)",
                    updatedAt = System.currentTimeMillis(),
                )
            }
            return
        }

        val jobId = request.jobId
        val videoExt = request.videoExt
        val audioExt = request.audioExt
        val outputFileName = request.outputFileName
        val mimeType = request.mimeType
        val videoUrl = request.videoUrl
        val audioUrl = request.audioUrl
        val videoHeaders = request.videoHeaders
        val audioHeaders = request.audioHeaders
        val videoSize = request.videoSize
        val audioSize = request.audioSize
        val subfolder = request.subfolder
        val subtitleUrl = request.subtitleUrl
        val subtitleExt = request.subtitleExt
        val downloadSubtitles = request.downloadSubtitles
        val thumbnailUrl = request.thumbnailUrl
        val downloadThumbnails = request.downloadThumbnails
        val videoDescription = request.videoDescription
        val downloadDescriptions = request.downloadDescriptions
        val title = request.title
        val description = request.description
        val sourceUrl = request.sourceUrl
        val conflictBehavior = request.conflictBehavior
        val isPriority = request.isPriority

        val tempDir = File(applicationContext.cacheDir, "merge").apply { mkdirs() }
        val videoTemp = File(tempDir, "${jobId}_video.${videoExt}")
        val audioTemp = File(tempDir, "${jobId}_audio.${audioExt}")
        val muxedTemp = File(tempDir, "${jobId}_muxed.${outputExtension(outputFileName, mimeType)}")
        val mp3Temp = File(tempDir, "${jobId}_converted.mp3")
        val srtTemp = File(tempDir, "${jobId}_subtitles.srt")
        val thumbTemp = File(tempDir, "${jobId}_thumb.tmp")
        val descTemp = File(tempDir, "${jobId}_desc.txt")

        try {
            val hasVideo = videoUrl.isNotBlank()
            val hasAudio = audioUrl.isNotBlank()

            if (hasVideo) {
                updateState(jobId) { it.copy(state = MergeJobState.DownloadingVideo) }
            } else if (hasAudio) {
                updateState(jobId) { it.copy(state = MergeJobState.DownloadingAudio) }
            }

            coroutineScope {
                val videoTask = if (hasVideo) {
                    async {
                        downloadFile(
                            url = videoUrl,
                            headers = videoHeaders,
                            target = videoTemp,
                            expectedSize = videoSize.takeIf { it > 0L },
                        ) { bytes, total ->
                            updateState(jobId) {
                                it.copy(
                                    state = if (it.state == MergeJobState.Queued) MergeJobState.DownloadingVideo else it.state,
                                    videoBytes = bytes,
                                    videoTotal = total ?: it.videoTotal,
                                )
                            }
                        }
                    }
                } else null

                val audioTask = if (hasAudio) {
                    async {
                        downloadFile(
                            url = audioUrl,
                            headers = audioHeaders,
                            target = audioTemp,
                            expectedSize = audioSize.takeIf { it > 0L },
                        ) { bytes, total ->
                            updateState(jobId) { record ->
                                val nextState = if (record.state == MergeJobState.DownloadingVideo) {
                                    MergeJobState.DownloadingAudio
                                } else record.state
                                record.copy(
                                    state = nextState,
                                    audioBytes = bytes,
                                    audioTotal = total ?: record.audioTotal,
                                )
                            }
                        }
                    }
                } else null

                listOfNotNull(videoTask, audioTask).awaitAll()
            }

            val isMp3Conversion = !hasVideo && hasAudio &&
                (outputFileName.endsWith(".mp3", ignoreCase = true) || mimeType.equals("audio/mpeg", ignoreCase = true) || mimeType.equals("audio/mp3", ignoreCase = true)) &&
                !audioExt.equals("mp3", ignoreCase = true)

            val finalSourceFile = if (hasVideo && hasAudio) {
                updateState(jobId) { it.copy(state = MergeJobState.Muxing) }
                muxFiles(
                    videoFile = videoTemp,
                    audioFile = audioTemp,
                    outputFile = muxedTemp,
                    outputMimeType = mimeType,
                )
                muxedTemp
            } else if (hasVideo) {
                videoTemp
            } else if (isMp3Conversion) {
                updateState(jobId) { it.copy(state = MergeJobState.ConvertingAudio) }
                val currentJob = kotlinx.coroutines.currentCoroutineContext()[Job]
                AudioToMp3Converter.convert(
                    inputFile = audioTemp,
                    outputFile = mp3Temp,
                    title = title,
                    artist = null,
                    bitrateKbps = 192,
                    isCancelled = { currentJob?.isActive != true },
                )
                mp3Temp
            } else {
                audioTemp
            }

            val finalUri = publishToDownloads(
                source = finalSourceFile,
                fileName = outputFileName,
                mimeType = mimeType,
                description = description,
                subfolder = subfolder,
            )

            if (downloadSubtitles && !subtitleUrl.isNullOrBlank()) {
                runCatching {
                    downloadAndConvertSubtitle(subtitleUrl, subtitleExt, srtTemp)
                    if (srtTemp.exists() && srtTemp.length() > 0L) {
                        val baseName = outputFileName.substringBeforeLast('.', outputFileName)
                        val srtFileName = "$baseName.srt"
                        publishToDownloads(
                            source = srtTemp,
                            fileName = srtFileName,
                            mimeType = "application/x-subrip",
                            description = "Subtitles for $title",
                            subfolder = subfolder,
                        )
                    }
                }
            }

            if (downloadThumbnails && !thumbnailUrl.isNullOrBlank()) {
                runCatching {
                    val thumbExt = downloadThumbnailFile(thumbnailUrl, thumbTemp)
                    if (thumbExt != null && thumbTemp.exists() && thumbTemp.length() > 0L) {
                        val baseName = outputFileName.substringBeforeLast('.', outputFileName)
                        val thumbFileName = "$baseName.$thumbExt"
                        val thumbMime = when (thumbExt) {
                            "webp" -> "image/webp"
                            "png" -> "image/png"
                            else -> "image/jpeg"
                        }
                        publishToDownloads(
                            source = thumbTemp,
                            fileName = thumbFileName,
                            mimeType = thumbMime,
                            description = "Thumbnail for $title",
                            subfolder = subfolder,
                        )
                    }
                    runCatching { if (thumbTemp.exists()) thumbTemp.delete() }
                }
            }

            if (downloadDescriptions && !videoDescription.isNullOrBlank()) {
                runCatching {
                    descTemp.writeText(videoDescription, Charsets.UTF_8)
                    if (descTemp.exists() && descTemp.length() > 0L) {
                        val baseName = outputFileName.substringBeforeLast('.', outputFileName)
                        val descFileName = "$baseName.description.txt"
                        publishToDownloads(
                            source = descTemp,
                            fileName = descFileName,
                            mimeType = "text/plain",
                            description = "Description for $title",
                            subfolder = subfolder,
                        )
                    }
                    runCatching { if (descTemp.exists()) descTemp.delete() }
                }
            }

            updateState(jobId) {
                it.copy(
                    state = MergeJobState.Completed,
                    resultUri = finalUri.toString(),
                    errorMessage = null,
                    videoBytes = if (hasVideo) videoTemp.length().takeIf { len -> len > 0L } ?: it.videoBytes else 0L,
                    audioBytes = if (hasAudio) audioTemp.length().takeIf { len -> len > 0L } ?: it.audioBytes else 0L,
                )
            }
            val notifyEnabled = runCatching {
                applicationContext.linkLiftDataStore.data.first()[PreferenceKeys.completionNotifications] ?: true
            }.getOrDefault(true)
            if (notifyEnabled) {
                showCompletionNotification(jobId, title)
            }
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            updateState(jobId) { record ->
                if (record.state == MergeJobState.Completed) record
                else record.copy(
                    state = MergeJobState.Cancelled,
                    errorMessage = record.errorMessage ?: "Cancelled",
                )
            }
            throw cancellation
        } catch (error: Throwable) {
            updateState(jobId) {
                it.copy(
                    state = MergeJobState.Failed,
                    errorMessage = error.message ?: error.javaClass.simpleName,
                )
            }
            showFailureNotification(jobId, title, error.message)

        } finally {
            runCatching { if (videoTemp.exists()) videoTemp.delete() }
            runCatching { if (audioTemp.exists()) audioTemp.delete() }
            runCatching { if (muxedTemp.exists()) muxedTemp.delete() }
            runCatching { if (mp3Temp.exists()) mp3Temp.delete() }
            runCatching { if (srtTemp.exists()) srtTemp.delete() }
            runCatching { if (thumbTemp.exists()) thumbTemp.delete() }
            runCatching { if (descTemp.exists()) descTemp.delete() }
        }
    }

    private fun downloadAndConvertSubtitle(url: String, ext: String?, target: File) {
        val request = Request.Builder().url(url).build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return
            val srt = if (ext.equals("vtt", ignoreCase = true) || body.contains("WEBVTT")) {
                convertVttToSrt(body)
            } else {
                body
            }
            target.writeText(srt, Charsets.UTF_8)
        }
    }

    private fun downloadThumbnailFile(url: String, target: File): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", linkLiftUserAgent)
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body ?: return null
            target.outputStream().use { out ->
                body.byteStream().copyTo(out)
            }
            val contentType = response.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
            return when {
                contentType.contains("webp") -> "webp"
                contentType.contains("png") -> "png"
                url.contains(".webp", ignoreCase = true) -> "webp"
                url.contains(".png", ignoreCase = true) -> "png"
                else -> "jpg"
            }
        }
    }

    private suspend fun downloadFile(
        url: String,
        headers: Map<String, String>,
        target: File,
        expectedSize: Long? = null,
        onProgress: (Long, Long?) -> Unit,
    ) {
        var attempt = 0
        var lastError: Throwable? = null
        while (attempt < DOWNLOAD_MAX_ATTEMPTS) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            try {
                downloadFileAttempt(url, headers, target, expectedSize, onProgress)
                return
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                lastError = error
                attempt++
                if (attempt >= DOWNLOAD_MAX_ATTEMPTS || !isTransientDownloadFailure(error)) {
                    throw error
                }
                delay(downloadRetryDelayMs(attempt))
            }
        }
        throw lastError ?: IOException("Download failed after $DOWNLOAD_MAX_ATTEMPTS attempts")
    }

    private suspend fun downloadFileAttempt(
        url: String,
        headers: Map<String, String>,
        target: File,
        expectedSize: Long? = null,
        onProgress: (Long, Long?) -> Unit,
    ) {
        val resumeFrom = target.takeIf { it.exists() }?.length()?.takeIf { it > 0L } ?: 0L
        val builder = Request.Builder().url(url)
        val isGoogleVideo = url.contains("googlevideo.com")

        val extractionUserAgent = headers.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
        val effectiveUserAgent = extractionUserAgent ?: linkLiftUserAgent

        if (isGoogleVideo) {
            val totalBytes = resolveGoogleVideoExpectedSize(url, expectedSize)
            downloadGoogleVideoChunked(url, headers, target, effectiveUserAgent, totalBytes, onProgress)
            return
        }

        builder.header("User-Agent", effectiveUserAgent)

        headers.forEach { (name, value) ->
            if (!name.equals("Range", ignoreCase = true)) {
                val shouldSkip = isGoogleVideo && (
                    name.equals("User-Agent", ignoreCase = true) ||
                    name.equals("Sec-Fetch-Mode", ignoreCase = true) ||
                    name.equals("Sec-Fetch-User", ignoreCase = true) ||
                    name.equals("Sec-Fetch-Site", ignoreCase = true) ||
                    name.equals("Sec-Fetch-Dest", ignoreCase = true)
                )
                if (!shouldSkip) {
                    builder.header(name, value)
                }
            }
        }
        if (resumeFrom > 0L) {
            builder.header("Range", "bytes=$resumeFrom-")
        }

        Log.d("MergeDownloadService", "Starting HTTP download from: ${url.take(80)}... target: ${target.name} resumeFrom: $resumeFrom UA: $effectiveUserAgent")
        val response = okHttpClient.newCall(builder.get().build()).execute()
        response.use { resp ->
            Log.d("MergeDownloadService", "HTTP response code: ${resp.code} for target: ${target.name} content-length: ${resp.header("Content-Length")}")
            if (resp.code == 416 && resumeFrom > 0L) {
                onProgress(resumeFrom, resumeFrom)
                return
            }
            if (!resp.isSuccessful) {
                val retryable = isRetryableHttpCode(resp.code)
                Log.e("MergeDownloadService", "Download failed: HTTP ${resp.code} for $url")
                val isYt = isYouTubeUrl(url) || url.contains("googlevideo.com")
                val detail = if (resp.code == 403 && isYt) {
                    "HTTP 403 (GoogleVideo stream forbidden)"
                } else {
                    "HTTP ${resp.code}${if (retryable) " (retryable)" else ""}"
                }
                throw IOException("Download failed: $detail for $url")
            }
            val body = resp.body ?: throw IOException("Empty response body for $url")
            val append = resp.code == 206
            if (resumeFrom > 0L && !append) {
                target.delete()
            }
            val total = contentLengthTotal(resp, resumeFrom, body.contentLength())
            FileOutputStream(target, append).use { output ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var read: Int
                    var bytesSoFar = if (append) resumeFrom else 0L
                    var lastReported = 0L
                    while (input.read(buffer).also { read = it } > 0) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        output.write(buffer, 0, read)
                        bytesSoFar += read
                        val now = System.currentTimeMillis()
                        if (now - lastReported >= 250L) {
                            lastReported = now
                            onProgress(bytesSoFar, total)
                        }
                    }
                    onProgress(bytesSoFar, total)
                }
            }
        }
    }

    private suspend fun downloadGoogleVideoChunked(
        url: String,
        headers: Map<String, String>,
        target: File,
        effectiveUserAgent: String,
        initialTotalBytes: Long?,
        onProgress: (Long, Long?) -> Unit,
    ) {
        val chunkSize = 10 * 1024 * 1024L // 10MB chunks
        var totalBytes = initialTotalBytes
        var bytesSoFar = target.takeIf { it.exists() }?.length() ?: 0L
        if (totalBytes != null && totalBytes > 0L && bytesSoFar >= totalBytes) {
            onProgress(totalBytes, totalBytes)
            return
        }

        val sanitizedHeaders = mutableMapOf<String, String>()
        headers.forEach { (name, value) ->
            if (!name.equals("Range", ignoreCase = true) &&
                !name.equals("User-Agent", ignoreCase = true) &&
                !name.equals("Sec-Fetch-Mode", ignoreCase = true) &&
                !name.equals("Sec-Fetch-User", ignoreCase = true) &&
                !name.equals("Sec-Fetch-Site", ignoreCase = true) &&
                !name.equals("Sec-Fetch-Dest", ignoreCase = true) &&
                !name.equals("Accept", ignoreCase = true)
            ) {
                sanitizedHeaders[name] = value
            }
        }

        var requestNumber = (bytesSoFar / chunkSize).toInt()
        FileOutputStream(target, true).use { output ->
            while (totalBytes == null || bytesSoFar < totalBytes!!) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val chunkEnd = totalBytes?.let { minOf(bytesSoFar + chunkSize - 1L, it - 1L) }
                    ?: (bytesSoFar + chunkSize - 1L)
                requestNumber++
                val chunkUrl = buildGoogleVideoChunkUrl(url, bytesSoFar, chunkEnd, requestNumber)
                val reqBuilder = Request.Builder()
                    .url(chunkUrl)
                    .header("User-Agent", effectiveUserAgent)

                sanitizedHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }

                val response = okHttpClient.newCall(reqBuilder.get().build()).execute()
                response.use { resp ->
                    if (resp.code == 416 && bytesSoFar > 0L) {
                        onProgress(bytesSoFar, bytesSoFar)
                        return
                    }
                    if (!resp.isSuccessful) {
                        val isYt = url.contains("googlevideo.com")
                        val retryNote = if (isRetryableHttpCode(resp.code)) " (retryable)" else ""
                        val detail = if (resp.code == 403 && isYt) {
                            "HTTP 403 (GoogleVideo CDN rejected range $bytesSoFar-$chunkEnd)"
                        } else {
                            "HTTP ${resp.code}$retryNote"
                        }
                        throw IOException("Download chunk failed: $detail for $chunkUrl")
                    }

                    if (totalBytes == null || totalBytes!! <= 0L) {
                        val resolvedTotal = parseContentRangeTotal(resp.header("Content-Range"))
                        if (resolvedTotal != null && resolvedTotal > 0L) {
                            totalBytes = resolvedTotal
                        }
                    }

                    val body = resp.body ?: throw IOException("Empty response body for $chunkUrl")
                    val buffer = ByteArray(64 * 1024)
                    var read: Int
                    var chunkBytesRead = 0L
                    var lastReported = 0L
                    body.byteStream().use { input ->
                        while (input.read(buffer).also { read = it } > 0) {
                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                            output.write(buffer, 0, read)
                            bytesSoFar += read
                            chunkBytesRead += read
                            val now = System.currentTimeMillis()
                            if (now - lastReported >= 250L) {
                                lastReported = now
                                onProgress(bytesSoFar, totalBytes)
                            }
                        }
                    }
                    val expectedChunkBytes = chunkEnd - (bytesSoFar - chunkBytesRead) + 1L
                    if (totalBytes == null && chunkBytesRead < expectedChunkBytes) {
                        totalBytes = bytesSoFar
                    }
                    if (chunkBytesRead == 0L) {
                        break
                    }
                }
                onProgress(bytesSoFar, totalBytes)
            }
        }
    }

    private fun contentLengthTotal(
        response: Response,
        resumeFrom: Long,
        bodyLength: Long,
    ): Long? {
        parseContentRangeTotal(response.header("Content-Range"))?.let { return it }
        if (bodyLength > 0L) {
            return if (resumeFrom > 0L) resumeFrom + bodyLength else bodyLength
        }
        return null
    }

    private fun downloadRetryDelayMs(attempt: Int): Long {
        val exponent = attempt - 1
        val scaled = DOWNLOAD_RETRY_BASE_MS * (1L shl exponent.coerceAtMost(3))
        return min(scaled, DOWNLOAD_RETRY_MAX_MS)
    }

    private fun isRetryableHttpCode(code: Int): Boolean =
        code == 408 || code == 429 || code in 500..599

    private fun isTransientDownloadFailure(error: Throwable): Boolean {
        var cause: Throwable? = error
        while (cause != null) {
            when (cause) {
                is SocketException,
                is SocketTimeoutException,
                is ProtocolException,
                -> return true
                is IOException -> {
                    val message = cause.message?.lowercase(Locale.ROOT).orEmpty()
                    if (message.contains("connection reset") ||
                        message.contains("connection abort") ||
                        message.contains("software caused connection abort") ||
                        message.contains("broken pipe") ||
                        message.contains("unexpected end of stream") ||
                        message.contains("connection closed") ||
                        message.contains("timeout") ||
                        message.contains("timed out") ||
                        message.contains("(retryable)")
                    ) {
                        return true
                    }
                }
            }
            cause = cause.cause
        }
        return false
    }

    private fun muxFiles(
        videoFile: File,
        audioFile: File,
        outputFile: File,
        outputMimeType: String,
    ) {
        if (outputFile.exists()) outputFile.delete()

        val containerFormat = when {
            outputMimeType.contains("webm", ignoreCase = true) ->
                MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
            else -> MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
        }
        val muxer = MediaMuxer(outputFile.absolutePath, containerFormat)
        val videoExtractor = MediaExtractor().apply { setDataSource(videoFile.absolutePath) }
        val audioExtractor = MediaExtractor().apply { setDataSource(audioFile.absolutePath) }

        var success = false
        try {
            val videoTrack = selectTrack(videoExtractor, "video/") ?: error("No video track in downloaded stream")
            val audioTrack = selectTrack(audioExtractor, "audio/") ?: error("No audio track in downloaded stream")

            val audioMime = audioTrack.format.getString(MediaFormat.KEY_MIME).orEmpty()
            if (containerFormat == MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4 && audioMime.contains("opus", ignoreCase = true)) {
                throw IllegalArgumentException("Cannot mux Opus audio ($audioMime) into an MP4 container.")
            }
            if (containerFormat == MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM &&
                (audioMime.contains("mp4a", ignoreCase = true) || audioMime.contains("aac", ignoreCase = true))) {
                throw IllegalArgumentException("Cannot mux AAC audio ($audioMime) into a WebM container.")
            }

            videoExtractor.selectTrack(videoTrack.index)
            audioExtractor.selectTrack(audioTrack.index)

            val outVideoIndex = muxer.addTrack(videoTrack.format)
            val outAudioIndex = muxer.addTrack(audioTrack.format)
            muxer.start()

            val initialBufferSize = maxOf(
                pickBufferSize(videoTrack.format),
                pickBufferSize(audioTrack.format),
                4 * 1024 * 1024 // 4 MB default for high-bitrate / 4K frames
            )

            muxTracksInterleaved(
                videoExtractor = videoExtractor,
                videoTrackIndex = outVideoIndex,
                audioExtractor = audioExtractor,
                audioTrackIndex = outAudioIndex,
                muxer = muxer,
                initialBufferSize = initialBufferSize,
            )

            success = true
        } finally {
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
            runCatching {
                if (success) muxer.stop()
                muxer.release()
            }
            if (!success && outputFile.exists()) outputFile.delete()
        }
    }

    private data class SelectedTrack(val index: Int, val format: MediaFormat)

    private fun selectTrack(extractor: MediaExtractor, mimePrefix: String): SelectedTrack? {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(mimePrefix, ignoreCase = true)) {
                return SelectedTrack(i, format)
            }
        }
        return null
    }

    private fun pickBufferSize(format: MediaFormat): Int {
        return runCatching {
            format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
        }.getOrDefault(2 * 1024 * 1024)
    }

    private fun muxTracksInterleaved(
        videoExtractor: MediaExtractor,
        videoTrackIndex: Int,
        audioExtractor: MediaExtractor,
        audioTrackIndex: Int,
        muxer: MediaMuxer,
        initialBufferSize: Int,
    ) {
        var buffer = ByteBuffer.allocate(initialBufferSize.coerceAtLeast(2 * 1024 * 1024))
        val info = MediaCodec.BufferInfo()

        var videoDone = false
        var audioDone = false
        var lastAudioPts = -1L
        var firstVideoPts: Long? = null
        var firstAudioPts: Long? = null

        while (!videoDone || !audioDone) {
            val videoPts = if (!videoDone) videoExtractor.sampleTime else -1L
            val audioPts = if (!audioDone) audioExtractor.sampleTime else -1L

            if (videoPts < 0L && !videoDone) {
                videoDone = true
            }
            if (audioPts < 0L && !audioDone) {
                audioDone = true
            }
            if (videoDone && audioDone) break

            val writeVideo = if (videoDone) {
                false
            } else if (audioDone) {
                true
            } else {
                videoPts <= audioPts
            }

            val extractor = if (writeVideo) videoExtractor else audioExtractor
            val trackIndex = if (writeVideo) videoTrackIndex else audioTrackIndex

            val needed = runCatching { extractor.sampleSize.toInt() }.getOrDefault(-1)
            if (needed > 0 && needed > buffer.capacity()) {
                val newCap = maxOf(buffer.capacity() * 2, needed + 512 * 1024)
                buffer = ByteBuffer.allocate(newCap)
            }

            buffer.clear()
            val sampleSize = extractor.readSampleData(buffer, 0)
            if (sampleSize < 0) {
                if (writeVideo) videoDone = true else audioDone = true
                continue
            }

            val rawPts = extractor.sampleTime
            val pts = if (writeVideo) {
                val offset = firstVideoPts ?: run {
                    firstVideoPts = rawPts
                    rawPts
                }
                calculateSamplePts(rawPts, isAudio = false, lastAudioPts = -1L, firstPtsOffset = offset)
            } else {
                val offset = firstAudioPts ?: run {
                    firstAudioPts = rawPts
                    rawPts
                }
                val samplePts = calculateSamplePts(rawPts, isAudio = true, lastAudioPts = lastAudioPts, firstPtsOffset = offset)
                lastAudioPts = samplePts
                samplePts
            }

            info.offset = 0
            info.size = sampleSize
            info.presentationTimeUs = pts
            info.flags = extractor.sampleFlags

            buffer.position(0)
            buffer.limit(sampleSize)

            muxer.writeSampleData(trackIndex, buffer, info)
            extractor.advance()
        }
    }

    private fun publishToDownloads(
        source: File,
        fileName: String,
        mimeType: String,
        description: String,
        subfolder: String? = null,
    ): Uri {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            publishViaMediaStore(source, fileName, mimeType, description, subfolder)
        } else {
            publishViaLegacyFile(source, fileName, mimeType, subfolder)
        }
    }

    private fun publishViaMediaStore(
        source: File,
        fileName: String,
        mimeType: String,
        description: String,
        subfolder: String? = null,
    ): Uri {
        val clean = sanitizeSubfolder(subfolder)
        val relativePath = if (clean.isBlank()) {
            "${Environment.DIRECTORY_DOWNLOADS}/LinkLift"
        } else {
            "${Environment.DIRECTORY_DOWNLOADS}/LinkLift/$clean"
        }
        val resolver = applicationContext.contentResolver
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            if (description.isNotBlank()) {
                put(MediaStore.MediaColumns.TITLE, description.take(120))
            }
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values)
            ?: error("MediaStore refused the Downloads entry for $fileName")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(source).use { input -> input.copyTo(out) }
            } ?: error("Couldn't open output stream for $fileName")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return uri
        } catch (error: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
    }

    @Suppress("DEPRECATION")
    private fun publishViaLegacyFile(
        source: File,
        fileName: String,
        mimeType: String,
        subfolder: String? = null,
    ): Uri {
        val clean = sanitizeSubfolder(subfolder)
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val baseDir = File(dir, "LinkLift")
        val targetDir = if (clean.isBlank()) baseDir else File(baseDir, clean)
        if (!targetDir.exists()) {
            val created = targetDir.mkdirs()
            if (!created && !targetDir.exists()) {
                throw IOException("Failed to create download directory: ${targetDir.absolutePath}")
            }
        }
        val target = File(targetDir, fileName)
        FileInputStream(source).use { input ->
            FileOutputStream(target).use { out -> input.copyTo(out) }
        }
        runCatching {
            MediaScannerConnection.scanFile(
                applicationContext,
                arrayOf(target.absolutePath),
                arrayOf(mimeType),
                null,
            )
        }
        return Uri.fromFile(target)
    }

    private fun outputExtension(fileName: String, mimeType: String): String {
        val ext = fileName.substringAfterLast('.', "").ifBlank {
            when {
                mimeType.contains("webm", ignoreCase = true) -> "webm"
                else -> "mp4"
            }
        }
        return ext.lowercase()
    }

    private fun updateState(jobId: String, transform: (MergeJobRecord) -> MergeJobRecord) {
        MergeJobStore.update(applicationContext, jobId, transform)
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val existing = notificationManager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Merge downloads",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Ongoing progress when LinkLift combines video and audio (1080p+). Appears while the foreground download is active."
            setShowBadge(true)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun startForegroundIfNeeded(record: MergeJobRecord) {
        val customDispatcher = startForegroundDispatcher
        if (customDispatcher != null) {
            customDispatcher(record)
            return
        }
        val notification = buildSummaryNotification(record)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                SUMMARY_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                SUMMARY_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(SUMMARY_NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        val customDispatcher = stopForegroundDispatcher
        if (customDispatcher != null) {
            customDispatcher()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    private fun stopSelfCompat() {
        val customDispatcher = stopSelfDispatcher
        if (customDispatcher != null) {
            customDispatcher()
            return
        }
        stopSelf()
    }

    private suspend fun observeJobsForSummary() {
        var lastFingerprint: Int = 0
        while (serviceScope.isActive) {
            val jobs = MergeJobStore.snapshot()
            val active = jobs.values.filter { it.state in ACTIVE_STATES }
            if (active.isNotEmpty()) {
                val fingerprint = active.sumOf { abs(it.state.ordinal) * 31 + (it.progress * 100).toInt() }
                if (fingerprint != lastFingerprint) {
                    lastFingerprint = fingerprint
                    val first = active.first()
                    runCatching {
                        notificationManager.notify(SUMMARY_NOTIFICATION_ID, buildSummaryNotification(first, active.size))
                    }
                }
            }
            delay(500L)
        }
    }

    private fun buildSummaryNotification(
        record: MergeJobRecord,
        activeCount: Int = 1,
    ): Notification {
        val total = record.totalBytes ?: 0L
        val downloaded = record.downloadedBytes
        val percent = if (total > 0L) ((downloaded.toDouble() / total) * 100).toInt() else 0
        val stateText = when (record.state) {
            MergeJobState.Queued -> "Starting"
            MergeJobState.DownloadingVideo -> "Downloading video"
            MergeJobState.DownloadingAudio -> "Downloading audio"
            MergeJobState.Muxing -> "Combining tracks"
            MergeJobState.ConvertingAudio -> "Converting to MP3"
            MergeJobState.Completed -> "Saved"
            MergeJobState.Failed -> "Failed"
            MergeJobState.Cancelled -> "Cancelled"
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(record.title)
            .setContentText(if (activeCount > 1) "$stateText • $activeCount active downloads" else stateText)
            .setContentIntent(createTapPendingIntent(downloadId = mergeJobToDownloadId(record.id), requestCode = SUMMARY_NOTIFICATION_ID))
            .setOngoing(record.state in ACTIVE_STATES)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)

        when (record.state) {
            MergeJobState.Muxing,
            MergeJobState.ConvertingAudio -> builder.setProgress(0, 0, true)
            MergeJobState.DownloadingVideo,
            MergeJobState.DownloadingAudio -> {
                if (total > 0L) builder.setProgress(100, percent, false)
                else builder.setProgress(0, 0, true)
            }
            else -> Unit
        }
        return builder.build()
    }

    private fun createTapPendingIntent(downloadId: Long? = null, requestCode: Int): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = ACTION_VIEW_DOWNLOADS
            putExtra(EXTRA_TARGET_SCREEN, AppScreen.Downloads.name)
            if (downloadId != null) {
                putExtra(EXTRA_DOWNLOAD_ID, downloadId)
            }
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun showCompletionNotification(jobId: String, title: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ensureNotificationChannel()
        val notifId = completionNotificationIdFor(jobId)
        val downloadId = mergeJobToDownloadId(jobId)
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText("Saved to Download/LinkLift")
            .setContentIntent(createTapPendingIntent(downloadId = downloadId, requestCode = notifId))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        notificationManager.notify(notifId, notification)
    }

    private fun showFailureNotification(jobId: String, title: String, error: String?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ensureNotificationChannel()
        val notifId = completionNotificationIdFor(jobId)
        val downloadId = mergeJobToDownloadId(jobId)
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Couldn't finish download")
            .setContentText(error?.take(120) ?: title)
            .setContentIntent(createTapPendingIntent(downloadId = downloadId, requestCode = notifId))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        notificationManager.notify(notifId, notification)
    }

    private fun completionNotificationIdFor(jobId: String): Int {
        // Stable but non-colliding id derived from jobId.
        return 41100 + (jobId.hashCode() and 0xFFFF)
    }

    private val ACTIVE_STATES = setOf(
        MergeJobState.Queued,
        MergeJobState.DownloadingVideo,
        MergeJobState.DownloadingAudio,
        MergeJobState.Muxing,
        MergeJobState.ConvertingAudio,
    )
}

internal fun convertVttToSrt(vtt: String): String {
    val lines = vtt.lines()
    val out = StringBuilder()
    var cueIndex = 1
    var i = 0
    // Skip WEBVTT header and header comments/styles
    while (i < lines.size) {
        val line = lines[i].trim()
        if (line.contains("-->")) break
        i++
    }

    var inCue = false
    while (i < lines.size) {
        val line = lines[i].trim()
        if (line.contains("-->")) {
            val parts = line.split("-->")
            if (parts.size >= 2) {
                val start = normalizeVttTimestamp(parts[0].trim())
                val endPart = parts[1].trim()
                val end = normalizeVttTimestamp(endPart.substringBefore(" ").trim())
                if (out.isNotEmpty()) out.append("\n")
                out.append(cueIndex++).append("\n")
                out.append("$start --> $end\n")
                inCue = true
            }
        } else if (line.isBlank()) {
            if (inCue) {
                out.append("\n")
                inCue = false
            }
        } else if (inCue) {
            val cleaned = line.replace(Regex("<[^>]+>"), "")
            out.append(cleaned).append("\n")
        }
        i++
    }
    return out.toString().trim() + "\n"
}

private fun normalizeVttTimestamp(raw: String): String {
    val comma = raw.replace('.', ',')
    val parts = comma.split(":")
    return when (parts.size) {
        2 -> "00:${parts[0].padStart(2, '0')}:${parts[1]}"
        3 -> "${parts[0].padStart(2, '0')}:${parts[1]}:${parts[2]}"
        else -> comma
    }
}
