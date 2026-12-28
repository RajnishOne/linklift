package com.rjnsdev.linklift.app

import com.rjnsdev.linklift.app.data.AnalysisRepository
import com.rjnsdev.linklift.app.util.YouTubeLinkRefresher
import com.rjnsdev.linklift.engine.download.*

import com.rjnsdev.linklift.engine.model.*
import com.rjnsdev.linklift.engine.util.*

import com.rjnsdev.linklift.engine.download.FileConflictResolver
import com.rjnsdev.linklift.engine.download.FileConflictResolution


import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.rjnsdev.linklift.engine.mp3.AudioToMp3Converter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import com.rjnsdev.linklift.engine.download.DownloadPublisher
import com.rjnsdev.linklift.app.util.formatBytes
import java.io.File
import java.io.IOException
import java.util.PriorityQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import com.rjnsdev.linklift.engine.util.buildGoogleVideoChunkUrl
import com.rjnsdev.linklift.engine.download.deleteDownloadedPhysicalFile
import com.rjnsdev.linklift.engine.util.isYouTubeUrl
import com.rjnsdev.linklift.app.util.mergeJobToDownloadId

class MergeDownloadService : Service() {
    companion object {
        /** New id so devices that already created the old LOW-importance channel get DEFAULT. */
        const val CHANNEL_ID = "linklift_merge_downloads_progress"
        const val SUMMARY_NOTIFICATION_ID = 41010

        const val ACTION_START_MERGE = "com.rjnsdev.linklift.action.MERGE_START"
        const val ACTION_CANCEL_MERGE = "com.rjnsdev.linklift.action.MERGE_CANCEL"

        const val EXTRA_JOB_ID = "job_id"
        const val EXTRA_REQUEST = "merge_request"


        fun sanitizeSubfolder(name: String?): String = DownloadFolder.sanitizeSubfolder(name)

        private val runningJobIds = ConcurrentHashMap.newKeySet<String>()

        fun isJobActive(jobId: String): Boolean = runningJobIds.contains(jobId)

        fun getActiveJobIds(): Set<String> = runningJobIds.toSet()

        internal fun markJobActiveForTest(jobId: String) {
            runningJobIds.add(jobId)
        }

        internal fun clearActiveJobsForTest() {
            runningJobIds.clear()
            synchronized(deferredRequests) { deferredRequests.clear() }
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
                    formatId = request.formatId,
                    videoHeight = request.videoHeight,
                )
                MergeJobStore.upsert(failedRecord, context)
                return
            }
            val nonNullContext = context ?: return
            runningJobIds.add(request.jobId)
            startOrDefer(request, nonNullContext) {
                val intent = Intent(nonNullContext, MergeDownloadService::class.java).apply {
                    action = ACTION_START_MERGE
                    putExtra(EXTRA_REQUEST, request)
                    putExtra(EXTRA_JOB_ID, request.jobId)
                }
                startForegroundServiceInvoker(nonNullContext, intent)
            }
        }

        /** Jobs whose service start was refused while the app was in the background (#49). */
        private val deferredRequests = LinkedHashMap<String, MergeDownloadRequest>()

        /**
         * Runs [start]; if Android refuses to start the foreground service, keeps the job as
         * Queued and starts it from [startDeferred] once the app is in the foreground again.
         *
         * A playlist batch resolves entries for minutes. If the service stopped in between and
         * the user left the app, Android 12+ throws ForegroundServiceStartNotAllowedException
         * (an IllegalStateException) from startForegroundService (#49).
         */
        internal fun startOrDefer(request: MergeDownloadRequest, context: Context?, start: () -> Unit) {
            try {
                start()
            } catch (other: RuntimeException) {
                if (other !is IllegalStateException) {
                    // Not a background-start refusal: the job never reached the service.
                    runningJobIds.remove(request.jobId)
                    throw other
                }
                val refused = other
                runCatching { android.util.Log.w("MergeDownloadService", "Service start refused; deferring ${request.jobId}", refused) }
                synchronized(deferredRequests) { deferredRequests[request.jobId] = request }
                // Stays in runningJobIds, so reconciliation doesn't mark it interrupted. If the
                // process dies first, the next load marks it Failed and "Retry" picks it up.
                runningJobIds.add(request.jobId)
                MergeJobStore.upsert(
                    MergeJobRecord(
                        id = request.jobId,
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
                        subfolder = sanitizeSubfolder(request.subfolder).takeIf { it.isNotBlank() },
                        formatId = request.formatId,
                        videoHeight = request.videoHeight,
                    ),
                    context,
                )
            }
        }

        internal fun deferredJobIds(): Set<String> = synchronized(deferredRequests) { deferredRequests.keys.toSet() }

        /** Starts the jobs deferred by [startOrDefer]. Call when the app comes to the foreground. */
        fun startDeferred(context: Context?, starter: (MergeDownloadRequest) -> Unit = { enqueue(context, it) }) {
            val pending = synchronized(deferredRequests) {
                deferredRequests.values.toList().also { deferredRequests.clear() }
            }
            pending.forEach(starter)
        }

        fun cancel(context: Context, jobId: String) {
            val wasDeferred = synchronized(deferredRequests) { deferredRequests.remove(jobId) != null }
            if (wasDeferred) runningJobIds.remove(jobId)
            val intent = Intent(context, MergeDownloadService::class.java).apply {
                action = ACTION_CANCEL_MERGE
                putExtra(EXTRA_JOB_ID, jobId)
            }
            context.startService(intent)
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
    private val publisher by lazy { DownloadPublisher(applicationContext, LinkLiftDownloadFolder) }
    private val downloader by lazy { MediaDownloader() }
    private val analysis by lazy { AnalysisRepository(applicationContext) }

    private val notificationManager by lazy {
        getSystemService(NOTIFICATION_SERVICE) as NotificationManager
    }
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        MergeJobStore.ensureLoaded(applicationContext)
        ensureNotificationChannel()
        serviceScope.launch { observeJobsForSummary() }
    }

    /** The latest start id delivered to [onStartCommand]; see [stopWhenIdle]. */
    @Volatile
    private var lastStartId = 0
    private val mainHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        when (intent?.action) {
            ACTION_START_MERGE -> handleStart(intent)
            ACTION_CANCEL_MERGE -> handleCancel(intent.getStringExtra(EXTRA_JOB_ID))
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // Running and queued jobs of this instance die with it; drop their ids from the process-wide
        // set so reconciliation marks them interrupted instead of treating them as still running.
        val jobsToClean = synchronized(activeJobs) { activeJobs.keys.toList() } + acceptedJobIds
        jobsToClean.forEach { runningJobIds.remove(it) }
        acceptedJobIds.clear()
        serviceScope.launch {
            queueMutex.withLock { pendingQueue.clear() }
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    internal var startForegroundDispatcher: ((MergeJobRecord) -> Unit)? = null
    internal var stopForegroundDispatcher: (() -> Unit)? = null
    internal var stopSelfDispatcher: (() -> Unit)? = null

    /**
     * Jobs this service instance accepted and hasn't finished. The stop decision uses only this
     * (and [activeJobs]), not the process-wide [runningJobIds]: an id left behind there (a failed
     * start, a destroyed service) would otherwise block every later stop and keep the foreground
     * notification up indefinitely.
     */
    private val acceptedJobIds = ConcurrentHashMap.newKeySet<String>()

    internal fun hasActiveWork(): Boolean =
        acceptedJobIds.isNotEmpty() || synchronized(activeJobs) { activeJobs.isNotEmpty() }

    internal fun markAcceptedForTest(jobId: String) {
        acceptedJobIds.add(jobId)
        runningJobIds.add(jobId)
    }

    internal fun handleStart(intent: Intent) {
        val request = androidx.core.content.IntentCompat.getParcelableExtra(
            intent,
            EXTRA_REQUEST,
            MergeDownloadRequest::class.java,
        ) ?: run {
            // Every caller sends EXTRA_REQUEST. If it's missing, still go through
            // processStartMerge with blank URLs: it records the job as Failed and satisfies the
            // startForegroundService() contract (startForeground, then stop) instead of crashing.
            val jobId = intent.getStringExtra(EXTRA_JOB_ID) ?: "unknown"
            MergeDownloadRequest(
                jobId = jobId,
                sourceUrl = "",
                title = "Merge download",
                description = "",
                outputFileName = "$jobId.mp4",
                mimeType = "video/mp4",
                videoUrl = "",
                videoExt = "mp4",
                audioUrl = "",
                audioExt = "m4a",
            )
        }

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
                stopWhenIdle()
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
                formatId = request.formatId,
                videoHeight = request.videoHeight,
            )
            MergeJobStore.upsert(failedRecord, runCatching { applicationContext }.getOrNull())
            val activeRecord = MergeJobStore.snapshot().values.firstOrNull { it.state in ACTIVE_STATES }
            startForegroundIfNeeded(activeRecord ?: failedRecord)
            if (!hasActiveWork()) {
                stopWhenIdle()
            }
            return
        }

        runningJobIds.add(jobId)
        acceptedJobIds.add(jobId)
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
            formatId = request.formatId,
            videoHeight = request.videoHeight,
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
        mp3BitrateKbps: Int = 192,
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
                mp3BitrateKbps = mp3BitrateKbps,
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
        acceptedJobIds.remove(jobId)
        queueMutex.withLock {
            activeJobs.remove(jobId)
            if (activeJobs.isEmpty() && pendingQueue.isEmpty() && activeWorkerCount == 0) {
                stopWhenIdle()
            }
        }
    }

    private suspend fun runMergeJob(request: MergeDownloadRequest) {
        val conflictPolicy = FileConflictBehavior.fromStorageKey(request.conflictBehavior)
        val resolution = FileConflictResolver.resolve(applicationContext, request.outputFileName, request.subfolder, conflictPolicy, LinkLiftDownloadFolder)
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
        val outputFileName = when (resolution) {
            is FileConflictResolution.Proceed -> resolution.fileName
            is FileConflictResolution.Replace -> resolution.fileName
            is FileConflictResolution.Skip -> request.outputFileName
        }
        // Overwrite: the existing file is removed only after the new one is fully saved (#44).
        val replacing = (resolution as? FileConflictResolution.Replace)?.existingUri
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
        val mp3Temp = File(tempDir, "${jobId}_converted.mp3")
        val extractedAudioTemp = File(tempDir, "${jobId}_extracted.m4a")
        val srtTemp = File(tempDir, "${jobId}_subtitles.srt")
        val thumbTemp = File(tempDir, "${jobId}_thumb.tmp")
        val descTemp = File(tempDir, "${jobId}_desc.txt")

        try {
            // Peak use is ~2x the media size (downloaded streams + output). Fail fast with a clear
            // message instead of filling the device and failing mid-mux (#53).
            requiredFreeBytes(request.videoSize, request.audioSize)?.let { required ->
                val available = runCatching { android.os.StatFs(tempDir.path).availableBytes }.getOrNull()
                if (available != null && available < required) {
                    throw IOException(
                        getString(R.string.merge_error_not_enough_storage, formatBytes(required), formatBytes(available)),
                    )
                }
            }

            val hasVideo = videoUrl.isNotBlank()
            val hasAudio = audioUrl.isNotBlank()

            if (hasVideo) {
                updateState(jobId) { it.copy(state = MergeJobState.DownloadingVideo) }
            } else if (hasAudio) {
                updateState(jobId) { it.copy(state = MergeJobState.DownloadingAudio) }
            }

            val linkRefresher = YouTubeLinkRefresher(
                request = request,
                onAnalysisFailed = { android.util.Log.w("MergeDownloadService", "Couldn't get a new link for $jobId", it) },
                resolve = {
                    android.util.Log.i("MergeDownloadService", "Link rejected, getting a new one for $jobId")
                    analysis.resolve(it)
                },
            )
            coroutineScope {
                val videoTask = if (hasVideo) {
                    async {
                        downloader.download(
                            url = videoUrl,
                            headers = videoHeaders,
                            target = videoTemp,
                            expectedSize = videoSize.takeIf { it > 0L },
                            refreshSource = linkRefresher::videoSource,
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
                        downloader.download(
                            url = audioUrl,
                            headers = audioHeaders,
                            target = audioTemp,
                            expectedSize = audioSize.takeIf { it > 0L },
                            refreshSource = linkRefresher::audioSource,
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

            val isAudioExtraction = !hasVideo && hasAudio && request.extractAudioOnly && !isMp3Conversion

            val finalSourceFile = if (hasVideo && hasAudio) {
                null // muxed straight into Downloads below (#53)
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
                    bitrateKbps = request.mp3BitrateKbps,
                    isCancelled = { currentJob?.isActive != true },
                )
                mp3Temp
            } else if (isAudioExtraction) {
                updateState(jobId) { it.copy(state = MergeJobState.ConvertingAudio) }
                val currentJob = kotlinx.coroutines.currentCoroutineContext()[Job]
                extractAudioTrackToM4a(
                    inputFile = audioTemp,
                    outputFile = extractedAudioTemp,
                    isCancelled = { currentJob?.isActive != true },
                )
                extractedAudioTemp
            } else {
                audioTemp
            }

            val finalUri = if (finalSourceFile == null) {
                updateState(jobId) { it.copy(state = MergeJobState.Muxing) }
                val muxJob = kotlinx.coroutines.currentCoroutineContext()[Job]
                publisher.publishMuxed(
                    videoFile = videoTemp,
                    audioFile = audioTemp,
                    fileName = outputFileName,
                    mimeType = mimeType,
                    description = description,
                    subfolder = subfolder,
                    replacing = replacing,
                    isCancelled = { muxJob?.isActive == false },
                )
            } else {
                publisher.publishToDownloads(
                    source = finalSourceFile,
                    fileName = outputFileName,
                    mimeType = mimeType,
                    description = description,
                    subfolder = subfolder,
                    replacing = replacing,
                )
            }

            if (downloadSubtitles && !subtitleUrl.isNullOrBlank()) {
                runCatching {
                    downloader.fetchSubtitleAsSrt(subtitleUrl, subtitleExt, srtTemp)
                    if (srtTemp.exists() && srtTemp.length() > 0L) {
                        val baseName = outputFileName.substringBeforeLast('.', outputFileName)
                        val srtFileName = "$baseName.srt"
                        publisher.publishToDownloads(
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
                    val thumbExt = downloader.fetchThumbnail(thumbnailUrl, thumbTemp)
                    if (thumbExt != null && thumbTemp.exists() && thumbTemp.length() > 0L) {
                        val baseName = outputFileName.substringBeforeLast('.', outputFileName)
                        val thumbFileName = "$baseName.$thumbExt"
                        val thumbMime = when (thumbExt) {
                            "webp" -> "image/webp"
                            "png" -> "image/png"
                            else -> "image/jpeg"
                        }
                        publisher.publishToDownloads(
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
                        publisher.publishToDownloads(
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
            runCatching { if (mp3Temp.exists()) mp3Temp.delete() }
            runCatching { if (extractedAudioTemp.exists()) extractedAudioTemp.delete() }
            runCatching { if (srtTemp.exists()) srtTemp.delete() }
            runCatching { if (thumbTemp.exists()) thumbTemp.delete() }
            runCatching { if (descTemp.exists()) descTemp.delete() }
        }
    }

    private fun extractAudioTrackToM4a(
        inputFile: File,
        outputFile: File,
        isCancelled: () -> Boolean,
    ) {
        if (outputFile.exists()) outputFile.delete()
        val extractor = android.media.MediaExtractor().apply {
            setDataSource(inputFile.absolutePath)
        }
        val muxer = android.media.MediaMuxer(
            outputFile.absolutePath,
            android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
        )
        var success = false
        try {
            var audioTrackIndex = -1
            var trackFormat: android.media.MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/", ignoreCase = true)) {
                    audioTrackIndex = i
                    trackFormat = fmt
                    break
                }
            }
            if (audioTrackIndex < 0 || trackFormat == null) {
                throw IllegalStateException("No audio track found in downloaded stream")
            }

            val trackMime = trackFormat.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
            // MPEG-4 muxer only accepts AAC here; webm vorbis/opus would throw or yield broken files.
            if (!trackMime.equals("audio/mp4a-latm", ignoreCase = true)) {
                throw IllegalStateException("Audio codec $trackMime cannot be saved as M4A")
            }

            extractor.selectTrack(audioTrackIndex)
            val outTrackIndex = muxer.addTrack(trackFormat)
            muxer.start()

            val buffer = java.nio.ByteBuffer.allocateDirect(512 * 1024)
            val info = android.media.MediaCodec.BufferInfo()
            var lastPts = -1L
            var samplesWritten = 0
            while (true) {
                if (isCancelled()) throw kotlinx.coroutines.CancellationException("Audio extraction cancelled")
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val rawPts = extractor.sampleTime.coerceAtLeast(0L)
                val pts = if (rawPts <= lastPts) lastPts + 1L else rawPts
                lastPts = pts
                info.offset = 0
                info.size = size
                info.presentationTimeUs = pts
                info.flags = if (extractor.sampleFlags and android.media.MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                    android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else 0
                buffer.position(0)
                buffer.limit(size)
                muxer.writeSampleData(outTrackIndex, buffer, info)
                samplesWritten++
                extractor.advance()
            }
            if (samplesWritten == 0) {
                throw IllegalStateException("Downloaded stream contains no audio samples")
            }
            muxer.stop()
            success = true
        } finally {
            runCatching { extractor.release() }
            runCatching { muxer.release() }
            if (!success && outputFile.exists()) outputFile.delete()
        }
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
            getString(R.string.merge_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = getString(R.string.merge_channel_description)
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

    /**
     * Leaves the foreground and stops once there is no work. Retry cancels the old job and
     * enqueues a new one, so a stop decided on a worker thread can race the new start. Running
     * the decision on the main thread, serialised with [onStartCommand], closes both races:
     * - the new start was already delivered: its job is registered, so we don't stop (stopping
     *   used to destroy the service and cancel the new job);
     * - it wasn't delivered yet: stopSelfResult(lastStartId) is refused by the system (an
     *   unconditional stopSelf() crashed with ForegroundServiceDidNotStartInTimeException).
     */
    private fun stopWhenIdle() {
        if (stopForegroundDispatcher != null || stopSelfDispatcher != null) {
            // Unit tests: no main looper, keep the synchronous order they assert.
            stopForegroundCompat()
            stopSelfCompat()
            return
        }
        mainHandler.post {
            if (hasActiveWork()) return@post
            stopForegroundCompat()
            stopSelfCompat()
        }
    }

    private fun stopSelfCompat() {
        val customDispatcher = stopSelfDispatcher
        if (customDispatcher != null) {
            customDispatcher()
            return
        }
        stopSelfResult(lastStartId)
    }

    /**
     * Keeps the summary notification in sync with job state. Driven by [MergeJobStore.jobs]
     * emissions (state changes immediately, progress at most ~1/s per job) instead of polling.
     */
    private suspend fun observeJobsForSummary() {
        var lastFingerprint: Int = 0
        MergeJobStore.jobs.collect {
            // snapshot() reads the freshest in-memory records (jobs may be throttled for UI).
            val active = MergeJobStore.snapshot().values.filter { it.state in ACTIVE_STATES }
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
            MergeJobState.Queued -> getString(R.string.merge_state_starting)
            MergeJobState.DownloadingVideo -> getString(R.string.merge_state_downloading_video)
            MergeJobState.DownloadingAudio -> getString(R.string.merge_state_downloading_audio)
            MergeJobState.Muxing -> getString(R.string.merge_state_combining)
            MergeJobState.ConvertingAudio -> getString(R.string.merge_state_converting_mp3)
            MergeJobState.Completed -> getString(R.string.merge_state_saved)
            MergeJobState.Failed -> getString(R.string.merge_state_failed)
            MergeJobState.Cancelled -> getString(R.string.merge_state_cancelled)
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
            .setContentTitle(getString(R.string.merge_failure_notification_title))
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
