package com.rjnsdev.linklift.app.data

import android.app.DownloadManager
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import com.rjnsdev.linklift.app.DownloadEntry
import com.rjnsdev.linklift.app.DownloadId
import com.rjnsdev.linklift.app.DownloadState
import com.rjnsdev.linklift.app.MergeDownloadService
import com.rjnsdev.linklift.app.MergeJobRecord
import com.rjnsdev.linklift.app.MergeJobState
import com.rjnsdev.linklift.app.MergeJobStore
import com.rjnsdev.linklift.app.R
import com.rjnsdev.linklift.app.linkLiftDataStore
import com.rjnsdev.linklift.app.storage.StructuredDownloadStore
import com.rjnsdev.linklift.app.util.extractSubfolderFromUriString
import com.rjnsdev.linklift.app.util.toDownloadEntry
import com.rjnsdev.linklift.engine.download.deleteDownloadedPhysicalFile
import com.rjnsdev.linklift.engine.model.*
import com.rjnsdev.linklift.engine.util.MediaRequestHeaders
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Downloads (#65): the system DownloadManager, the SQLite tracking store, file deletion,
 * merge-job list bridging and the adaptive polling loop.
 *
 * @param locationFor display label for a download folder (null = the current target folder).
 */
class DownloadRepository(
    context: Context,
    private val locationFor: (String?) -> String,
) {
    private val appContext = context.applicationContext
    private val store = StructuredDownloadStore(appContext)
    private val manager: DownloadManager? = runCatching {
        appContext.getSystemService(DownloadManager::class.java)
    }.getOrNull()

    /** False when the system download service is unavailable on this device. */
    val isAvailable: Boolean get() = manager != null

    private val pollWakeup = Channel<Unit>(Channel.CONFLATED)
    private val completedUriCache = ConcurrentHashMap<Long, String>()

    /** Completed once the legacy DataStore download keys are migrated into SQLite (#55). */
    private val storeReady = CompletableDeferred<Unit>()

    /** False while no activity is started; polling pauses until the app is back (#55). */
    @Volatile
    private var appInForeground = true

    /** One-time migration of the legacy DataStore keys; refreshes wait for it (#55). */
    suspend fun migrateLegacyStore() {
        runCatching { store.migrateFromDataStoreIfNeeded(appContext.linkLiftDataStore) }
        storeReady.complete(Unit)
    }

    /** Ends the current polling wait early (new download, screen change, merge-job change). */
    fun wakePolling() {
        pollWakeup.trySend(Unit)
    }

    fun setAppInForeground(inForeground: Boolean) {
        appInForeground = inForeground
        if (inForeground) wakePolling()
    }

    /**
     * Adaptive polling (#20): every 2 s while downloads are active, 8 s on the Downloads screen,
     * otherwise 30 s; paused entirely while the app is in the background (#55).
     */
    suspend fun runPollingLoop(
        hasActiveDownloads: () -> Boolean,
        isDownloadsVisible: () -> Boolean,
        refresh: suspend () -> Unit,
    ) {
        while (currentCoroutineContext().isActive) {
            if (!appInForeground) {
                pollWakeup.receive()
                continue
            }
            if (shouldPollDownloads(hasActiveDownloads(), isDownloadsVisible())) {
                runCatching { refresh() }
            }
            val pollDelay = calculatePollingIntervalMs(hasActiveDownloads(), isDownloadsVisible())
            withTimeoutOrNull(pollDelay) {
                pollWakeup.receive()
            }
        }
    }

    /**
     * The tracked system downloads, or null when the download service is unavailable.
     * One query for everything tracked (#55).
     */
    suspend fun querySystemDownloads(): List<DownloadEntry>? {
        storeReady.await()
        val manager = manager ?: return null
        val records = store.getAllRecords()
        val ids = records.map { it.id }
        val sourceUrls = records.filter { it.sourceUrl.isNotBlank() }.associate { it.id to it.sourceUrl }
        val subfolders = records.mapNotNull { r -> r.subfolder?.takeIf { it.isNotBlank() }?.let { r.id to it } }.toMap()
        if (ids.isEmpty()) return emptyList()
        // setFilterById puts every id into one SQL IN (...); older SQLite allows at most 999
        // variables, so query in chunks (PR #95 review).
        return buildList {
            ids.chunked(QUERY_CHUNK_SIZE).forEach { chunk ->
                val query = DownloadManager.Query().setFilterById(*chunk.toLongArray())
                manager.query(query)?.use {
                    while (it.moveToNext()) {
                        val downloadId = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_ID))
                        add(
                            it.toDownloadEntry(
                                sourceUrl = sourceUrls[downloadId],
                                subfolder = subfolders[downloadId],
                                manager = manager,
                            )
                        )
                    }
                }
            }
        }
    }

    suspend fun trackedSubfolders(): Map<Long, String> = store.getAllSubfolders()

    /**
     * Enqueues one file with the system DownloadManager into Download/LinkLift[/subfolder] and
     * tracks it. Throws if the service is unavailable or rejects the request.
     */
    suspend fun enqueueSystemDownload(
        sourceUrl: String,
        item: PreviewMediaItem,
        description: String,
        fileName: String,
        cleanSubfolder: String,
        headers: Map<String, String>,
        notifyOnCompletion: Boolean,
        wifiOnly: Boolean,
    ): Long {
        val manager = manager ?: throw IllegalStateException("Download service is unavailable on this device.")
        val destinationSubpath = if (cleanSubfolder.isBlank()) {
            "LinkLift/$fileName"
        } else {
            "LinkLift/$cleanSubfolder/$fileName"
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            runCatching {
                @Suppress("DEPRECATION")
                val publicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val baseDir = File(publicDir, "LinkLift")
                val targetDir = if (cleanSubfolder.isBlank()) baseDir else File(baseDir, cleanSubfolder)
                if (!targetDir.exists()) {
                    targetDir.mkdirs()
                }
            }
        }
        val request = DownloadManager.Request(Uri.parse(item.resolvedUrl))
            .setTitle(item.title)
            .setDescription(description)
            .setMimeType(item.mimeType)
            .setNotificationVisibility(
                if (notifyOnCompletion) {
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                } else {
                    DownloadManager.Request.VISIBILITY_VISIBLE
                }
            )
            .setAllowedOverMetered(!wifiOnly)
            .setDestinationInExternalPublicDir(
                Environment.DIRECTORY_DOWNLOADS,
                destinationSubpath,
            )

        // addRequestHeader appends, so forward everything except the User-Agent and add
        // exactly one (previously an extractor UA was sent twice).
        MediaRequestHeaders.forwardable(item.resolvedUrl, headers).forEach { (name, value) ->
            runCatching { request.addRequestHeader(name, value) }
        }
        runCatching { request.addRequestHeader("User-Agent", MediaRequestHeaders.userAgent(headers)) }

        val downloadId = manager.enqueue(request)
        val cleanSub = MergeDownloadService.sanitizeSubfolder(cleanSubfolder).takeIf { it.isNotBlank() }
        store.save(downloadId, sourceUrl, cleanSub)
        return downloadId
    }

    /** Cancels/removes one system download and stops tracking it (the file is not deleted). */
    suspend fun removeSystemDownload(id: Long) {
        runCatching { manager?.remove(id) }
        store.remove(id)
        completedUriCache.remove(id)
    }

    /** Stops tracking [ids]; with [deleteFiles] also deletes the files and the DownloadManager rows. */
    suspend fun deleteSystemDownloads(
        ids: Set<Long>,
        entries: Map<DownloadId, DownloadEntry>,
        deleteFiles: Boolean,
    ) {
        if (ids.isEmpty()) return
        if (deleteFiles) {
            ids.forEach { id ->
                val entry = entries[DownloadId.System(id)]
                val (rawLocalUri, mediaProviderUri) = runCatching {
                    val q = DownloadManager.Query().setFilterById(id)
                    manager?.query(q)?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val col = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                            val raw = if (col >= 0) cursor.getString(col) else null
                            val mediaCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                cursor.getColumnIndex(DownloadManager.COLUMN_MEDIAPROVIDER_URI)
                            } else -1
                            val media = if (mediaCol >= 0) cursor.getString(mediaCol) else null
                            Pair(raw, media)
                        } else null
                    }
                }.getOrNull() ?: Pair(null, null)

                var deleted = false
                if (!rawLocalUri.isNullOrBlank()) {
                    deleted = deleteDownloadedPhysicalFile(appContext, rawLocalUri)
                }
                if (!mediaProviderUri.isNullOrBlank()) {
                    val mediaDeleted = deleteDownloadedPhysicalFile(appContext, mediaProviderUri)
                    deleted = deleted || mediaDeleted
                }
                if (!deleted && !entry?.localUri.isNullOrBlank()) {
                    deleteDownloadedPhysicalFile(appContext, entry?.localUri)
                }
                runCatching { manager?.remove(id) }
            }
        }
        store.remove(ids)
        ids.forEach { completedUriCache.remove(it) }
    }

    /** Deletes the output files of merge jobs (the records themselves are removed by the caller). */
    fun deleteMergeJobFiles(jobs: Collection<MergeJobRecord>, entries: Map<DownloadId, DownloadEntry>) {
        jobs.forEach { jobRecord ->
            val entry = entries[DownloadId.Merge(jobRecord.id)]
            val uriToDelete = jobRecord.resultUri ?: entry?.localUri
            var deleted = false
            if (!uriToDelete.isNullOrBlank()) {
                deleted = deleteDownloadedPhysicalFile(appContext, uriToDelete)
            }
            if (!deleted && jobRecord.state == MergeJobState.Completed) {
                val clean = MergeDownloadService.sanitizeSubfolder(jobRecord.subfolder)
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val baseDir = File(dir, "LinkLift")
                val targetDir = if (clean.isBlank()) baseDir else File(baseDir, clean)
                val fallbackFile = File(targetDir, jobRecord.outputFileName)
                if (fallbackFile.exists()) {
                    deleteDownloadedPhysicalFile(appContext, fallbackFile.absolutePath)
                }
            }
        }
    }

    private fun Cursor.toDownloadEntry(
        sourceUrl: String?,
        subfolder: String? = null,
        manager: DownloadManager? = null,
    ): DownloadEntry {
        val id = getLong(getColumnIndexOrThrow(DownloadManager.COLUMN_ID))
        val title = getString(getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)).orEmpty()
        val description = getString(getColumnIndexOrThrow(DownloadManager.COLUMN_DESCRIPTION)).orEmpty()
        val mimeType = getString(getColumnIndexOrThrow(DownloadManager.COLUMN_MEDIA_TYPE))
        val rawLocalUri = getString(getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI))
        val downloadedBytes = getLong(getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
        val totalBytesRaw = getLong(getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
        val totalBytes = totalBytesRaw.takeIf { it > 0L }
        val status = getInt(getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
        val reason = getInt(getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
        val updatedAt = runCatching {
            getLong(getColumnIndexOrThrow(DownloadManager.COLUMN_LAST_MODIFIED_TIMESTAMP))
        }.getOrDefault(System.currentTimeMillis())

        val state = when (status) {
            DownloadManager.STATUS_PENDING -> DownloadState.Queued
            DownloadManager.STATUS_RUNNING -> DownloadState.Downloading
            DownloadManager.STATUS_PAUSED -> DownloadState.Paused
            DownloadManager.STATUS_SUCCESSFUL -> DownloadState.Completed
            else -> DownloadState.Failed
        }

        val localUri = if (state == DownloadState.Completed && manager != null) {
            // A completed download's URI never changes: resolve it once, not on every refresh (#55).
            completedUriCache[id] ?: (
                runCatching { manager.getUriForDownloadedFile(id)?.toString() }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?.also { completedUriCache[id] = it }
                    ?: rawLocalUri
                )
        } else {
            rawLocalUri
        }

        val effectiveSubfolder = subfolder?.takeIf { it.isNotBlank() }
            ?: extractSubfolderFromUriString(localUri)

        return DownloadEntry(
            id = DownloadId.System(id),
            title = title.ifBlank { appContext.getString(R.string.download_untitled, id) },
            description = if (description.isBlank()) downloadStatusDescription(status, reason, effectiveSubfolder) else description,
            mimeType = mimeType,
            kind = MediaKind.fromMimeType(mimeType, localUri.orEmpty()),
            state = state,
            progress = if (totalBytes != null && totalBytes > 0) {
                (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            },
            downloadedBytes = downloadedBytes,
            totalBytes = totalBytes,
            localUri = localUri,
            sourceUrl = sourceUrl,
            updatedAt = updatedAt,
            dmFailureCode = if (state == DownloadState.Failed) reason else null,
            subfolder = effectiveSubfolder,
        )
    }

    private fun downloadStatusDescription(status: Int, reason: Int, subfolder: String? = null): String {
        return when (status) {
            DownloadManager.STATUS_PENDING -> appContext.getString(R.string.download_status_pending)
            DownloadManager.STATUS_RUNNING -> appContext.getString(R.string.download_status_running)
            DownloadManager.STATUS_PAUSED -> appContext.getString(R.string.download_status_paused)
            DownloadManager.STATUS_SUCCESSFUL -> appContext.getString(R.string.download_status_saved_to, locationFor(subfolder))
            // Keep the numeric reason in the text: DownloadsScreen looks for "403" to offer sign-in.
            else -> appContext.getString(R.string.download_status_failed, reason)
        }
    }

    companion object {
        private const val QUERY_CHUNK_SIZE = 500

        internal fun hasActiveDownloads(
            downloads: List<DownloadEntry>,
            mergeJobs: Map<String, MergeJobRecord>,
        ): Boolean {
            val hasActiveSystem = downloads.any {
                it.state == DownloadState.Downloading || it.state == DownloadState.Queued
            }
            if (hasActiveSystem) return true
            return mergeJobs.values.any { MergeJobStore.isJobActiveState(it.state) }
        }

        internal fun calculatePollingIntervalMs(
            hasActiveDownloads: Boolean,
            isDownloadsScreenVisible: Boolean,
        ): Long = when {
            hasActiveDownloads -> 2_000L
            isDownloadsScreenVisible -> 8_000L
            else -> 30_000L
        }

        internal fun shouldPollDownloads(
            hasActiveDownloads: Boolean,
            isDownloadsScreenVisible: Boolean,
        ): Boolean = hasActiveDownloads || isDownloadsScreenVisible

        internal fun mergeJobsUiFingerprint(jobs: Map<String, MergeJobRecord>): Int {
            var fingerprint = jobs.size
            jobs.values.forEach { job ->
                fingerprint = 31 * fingerprint + job.id.hashCode()
                fingerprint = 31 * fingerprint + job.state.ordinal
                fingerprint = 31 * fingerprint + (job.progress * 100f).toInt()
                fingerprint = 31 * fingerprint + (job.resultUri?.hashCode() ?: 0)
                fingerprint = 31 * fingerprint + (job.errorMessage?.hashCode() ?: 0)
            }
            return fingerprint
        }

        internal fun mergeDownloadsList(
            base: List<DownloadEntry>,
            mergeJobs: List<MergeJobRecord>,
            previous: List<DownloadEntry> = emptyList(),
        ): List<DownloadEntry> {
            val previousById = previous.associateBy { it.id }
            val mergeEntries = mergeJobs.map { job ->
                val next = job.toDownloadEntry()
                val prev = previousById[next.id]
                if (prev != null && prev.hasSameDownloadIdentity(next)) {
                    prev.copy(
                        description = next.description,
                        state = next.state,
                        progress = next.progress,
                        downloadedBytes = next.downloadedBytes,
                        totalBytes = next.totalBytes,
                        localUri = next.localUri,
                        updatedAt = next.updatedAt,
                        subfolder = next.subfolder ?: prev.subfolder,
                    )
                } else {
                    next
                }
            }
            return (base + mergeEntries).sortedByDescending { it.updatedAt }
        }

        private fun DownloadEntry.hasSameDownloadIdentity(other: DownloadEntry): Boolean =
            id == other.id &&
                title == other.title &&
                kind == other.kind &&
                mimeType == other.mimeType &&
                localUri == other.localUri &&
                sourceUrl == other.sourceUrl &&
                subfolder == other.subfolder
    }
}
