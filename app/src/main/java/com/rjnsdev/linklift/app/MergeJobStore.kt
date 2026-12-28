package com.rjnsdev.linklift.app


import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.rjnsdev.linklift.app.storage.MergeJobTable
import org.json.JSONArray
import java.io.File
import java.util.concurrent.ConcurrentHashMap

enum class MergeJobState {
    Queued,
    DownloadingVideo,
    DownloadingAudio,
    Muxing,
    ConvertingAudio,
    Completed,
    Failed,
    Cancelled,
}

data class MergeJobRecord(
    val id: String,
    val title: String,
    val description: String,
    val sourceUrl: String,
    val outputFileName: String,
    val state: MergeJobState,
    val videoBytes: Long,
    val videoTotal: Long,
    val audioBytes: Long,
    val audioTotal: Long,
    val resultUri: String?,
    val errorMessage: String?,
    val updatedAt: Long,
    val mimeType: String,
    val subfolder: String? = null,
    /** The format the user picked, so a retry keeps it (#119). Null for jobs saved before v3 of the database. */
    val formatId: String? = null,
    val videoHeight: Int? = null,
) {
    val totalBytes: Long? get() {
        val v = videoTotal.takeIf { it > 0L }
        val a = audioTotal.takeIf { it > 0L }
        return when {
            v != null && a != null -> v + a
            v != null -> v
            a != null -> a
            else -> null
        }
    }

    val downloadedBytes: Long get() = videoBytes.coerceAtLeast(0L) + audioBytes.coerceAtLeast(0L)

    val progress: Float get() {
        val total = totalBytes ?: return when (state) {
            MergeJobState.Completed -> 1f
            MergeJobState.Failed, MergeJobState.Cancelled -> 0f
            else -> 0f
        }
        if (total <= 0L) return 0f
        return (downloadedBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    }
}

private val Context.mergeJobDataStore by androidx.datastore.preferences.preferencesDataStore(
    name = "linklift_merge_jobs"
)

private val MERGE_JOBS_KEY = stringPreferencesKey("merge_jobs_v1")

object MergeJobStore {
    const val ERROR_DOWNLOAD_INTERRUPTED = "Download interrupted when app closed"
    const val ERROR_EMPTY_MEDIA_URL = "No valid media stream URL found"
    private const val UI_EMIT_INTERVAL_MS = 1_000L
    private const val PERSIST_INTERVAL_MS = 8_000L

    private val mutex = Any()
    private val persistMutex = Mutex()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Always holds the latest in-memory job state (for service snapshot / notifications). */
    private val latestById = ConcurrentHashMap<String, MergeJobRecord>()
    private val lastUiEmitAt = ConcurrentHashMap<String, Long>()
    private val lastPersistAt = ConcurrentHashMap<String, Long>()

    private val _jobs = MutableStateFlow<Map<String, MergeJobRecord>>(emptyMap())
    val jobs: StateFlow<Map<String, MergeJobRecord>> = _jobs.asStateFlow()

    @Volatile
    private var loaded = false

    var activeJobChecker: (String) -> Boolean = { MergeDownloadService.isJobActive(it) }

    fun isJobActiveState(state: MergeJobState): Boolean = when (state) {
        MergeJobState.Queued,
        MergeJobState.DownloadingVideo,
        MergeJobState.DownloadingAudio,
        MergeJobState.Muxing,
        MergeJobState.ConvertingAudio -> true
        MergeJobState.Completed,
        MergeJobState.Failed,
        MergeJobState.Cancelled -> false
    }

    fun reconcileJobs(
        jobs: Map<String, MergeJobRecord>,
        isWorkerActive: (String) -> Boolean = activeJobChecker,
    ): Pair<Map<String, MergeJobRecord>, Boolean> {
        var changed = false
        val reconciled = jobs.mapValues { (_, job) ->
            if (isJobActiveState(job.state) && !isWorkerActive(job.id)) {
                changed = true
                job.copy(
                    state = MergeJobState.Failed,
                    errorMessage = ERROR_DOWNLOAD_INTERRUPTED,
                    updatedAt = System.currentTimeMillis(),
                )
            } else {
                job
            }
        }
        return reconciled to changed
    }

    fun cleanupOrphanedJobFiles(baseDir: File?, orphanedJobIds: Collection<String>) {
        if (baseDir == null || orphanedJobIds.isEmpty()) return
        runCatching {
            val tempDir = File(baseDir, "merge")
            if (tempDir.exists() && tempDir.isDirectory) {
                orphanedJobIds.forEach { jobId ->
                    tempDir.listFiles { file -> file.name.startsWith(jobId) }?.forEach { file ->
                        runCatching { file.delete() }
                    }
                }
            }
        }
    }

    fun cleanupOrphanedJobFiles(context: Context, orphanedJobIds: Collection<String>) {
        cleanupOrphanedJobFiles(context.applicationContext?.cacheDir, orphanedJobIds)
    }

    fun reconcileActiveJobs(context: Context): Boolean {
        val current = snapshot()
        if (current.isEmpty()) return false
        val (reconciled, changed) = reconcileJobs(current)
        if (changed) {
            val changedEntries = reconciled.filter { (id, job) ->
                val prev = current[id]
                prev == null || prev.state != job.state || prev.errorMessage != job.errorMessage
            }
            if (changedEntries.isNotEmpty()) {
                latestById.putAll(changedEntries)
                _jobs.update { cur -> cur + changedEntries }
                cleanupOrphanedJobFiles(context, changedEntries.keys)
                persist(context, changedEntries.keys)
            }
        }
        return changed
    }

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(mutex) {
            if (loaded) return@synchronized
            loaded = true
            ioScope.launch {
                runCatching {
                    val table = table(context)
                    persistMutex.withLock { migrateLegacyJson(context, table) }
                    val parsed = table.loadAll()
                    if (parsed.isNotEmpty()) {
                        val (reconciled, changed) = reconcileJobs(parsed)
                        reconciled.forEach { (id, job) ->
                            latestById.putIfAbsent(id, job)
                        }
                        // Merge with jobs created before the load finished; never replace them (#16).
                        _jobs.update { current ->
                            reconciled + current
                        }
                        val orphanedIds = reconciled.filter { (id, job) ->
                            parsed[id]?.state != job.state && job.state == MergeJobState.Failed
                        }.keys
                        cleanupOrphanedJobFiles(context, orphanedIds)
                        if (changed) {
                            persist(context, orphanedIds)
                        }
                    }
                }
            }
        }
    }

    /**
     * One-time move of the legacy DataStore JSON (every job in one string) into [MergeJobTable]
     * (#56). Rows already in the table win; the key is removed only after the rows are written.
     */
    private suspend fun migrateLegacyJson(context: Context, table: MergeJobTable) {
        val dataStore = context.applicationContext.mergeJobDataStore
        val raw = dataStore.data.catch { emit(emptyPreferences()) }.first()[MERGE_JOBS_KEY]
        if (raw == null) return
        val legacy = parse(raw)
        if (legacy.isNotEmpty()) {
            val existing = table.loadAll().keys
            table.upsert(legacy.filterKeys { it !in existing }.values)
        }
        dataStore.edit { it.remove(MERGE_JOBS_KEY) }
    }

    fun upsert(record: MergeJobRecord, context: Context? = null) {
        val sanitized = record.copy(updatedAt = System.currentTimeMillis())
        latestById[sanitized.id] = sanitized
        _jobs.update { current -> current + (sanitized.id to sanitized) }
        lastUiEmitAt[sanitized.id] = System.currentTimeMillis()
        lastPersistAt[sanitized.id] = System.currentTimeMillis()
        if (context != null) {
            persist(context, listOf(sanitized.id))
        }
    }

    fun upsert(context: Context, record: MergeJobRecord) {
        upsert(record, context)
    }

    /**
     * Atomically applies [transform] to job [id]. Video and audio progress callbacks run in
     * parallel, so the read-modify-write must be atomic or one stream's fields overwrite the
     * other's (#46). [transform] may run more than once under contention; it must be pure.
     * Updates for jobs that were removed (cancelled/deleted) are ignored.
     */
    fun update(context: Context?, id: String, transform: (MergeJobRecord) -> MergeJobRecord) {
        var previous: MergeJobRecord? = null
        var next = latestById.computeIfPresent(id) { _, existing ->
            previous = existing
            transform(existing).copy(id = existing.id, updatedAt = System.currentTimeMillis())
        }
        if (next == null) {
            // Fallback for a record only present in the flow; insert only if still absent.
            val fromFlow = _jobs.value[id] ?: return
            val candidate = transform(fromFlow).copy(id = fromFlow.id, updatedAt = System.currentTimeMillis())
            if (latestById.putIfAbsent(id, candidate) != null) {
                // Another writer seeded it concurrently; apply on top of theirs instead.
                return update(context, id, transform)
            }
            previous = fromFlow
            next = candidate
        }
        val existing = previous ?: return
        val updated = next ?: return

        if (shouldEmitToUi(existing, updated)) {
            lastUiEmitAt[id] = System.currentTimeMillis()
            // Emit the latest record, not `updated`: a concurrent update may already be newer.
            _jobs.update { current -> current + (id to (latestById[id] ?: updated)) }
        }
        if (context != null && shouldPersist(existing, updated)) {
            lastPersistAt[id] = System.currentTimeMillis()
            persist(context, listOf(id))
        }
    }

    fun remove(context: Context, ids: Collection<String>) {
        if (ids.isEmpty()) return
        ids.forEach { id ->
            latestById.remove(id)
            lastUiEmitAt.remove(id)
            lastPersistAt.remove(id)
        }
        _jobs.update { current -> current.filterKeys { it !in ids } }
        persist(context, ids.toList())
    }

    fun snapshot(): Map<String, MergeJobRecord> =
        if (latestById.isEmpty()) _jobs.value else latestById.toMap()

    private fun shouldEmitToUi(previous: MergeJobRecord, next: MergeJobRecord): Boolean {
        if (previous.state != next.state) return true
        if (previous.resultUri != next.resultUri) return true
        if (previous.errorMessage != next.errorMessage) return true
        val progressChanged = progressUiPercent(previous) != progressUiPercent(next) ||
            previous.videoBytes != next.videoBytes ||
            previous.audioBytes != next.audioBytes
        if (!progressChanged) return false
        val now = System.currentTimeMillis()
        val lastEmit = lastUiEmitAt[next.id] ?: 0L
        return now - lastEmit >= UI_EMIT_INTERVAL_MS
    }

    private fun shouldPersist(previous: MergeJobRecord, next: MergeJobRecord): Boolean {
        if (previous.state != next.state) return true
        if (previous.resultUri != next.resultUri) return true
        if (previous.errorMessage != next.errorMessage) return true
        val now = System.currentTimeMillis()
        val lastPersist = lastPersistAt[next.id] ?: 0L
        return now - lastPersist >= PERSIST_INTERVAL_MS
    }

    private fun progressUiPercent(record: MergeJobRecord): Int =
        (record.progress * 100f).toInt().coerceIn(0, 100)

    @Volatile
    private var tableInstance: MergeJobTable? = null

    private fun table(context: Context): MergeJobTable =
        tableInstance ?: synchronized(mutex) {
            tableInstance ?: MergeJobTable(runCatching { context.applicationContext }.getOrNull() ?: context)
                .also { tableInstance = it }
        }

    /**
     * Writes only the rows for [ids] (#56): the latest in-memory record is upserted, and an id
     * that is no longer known (removed) is deleted. Writes are serialised, and each reads the
     * latest state when it runs, so out-of-order launches can't write stale data.
     */
    private fun persist(context: Context, ids: Collection<String>) {
        if (ids.isEmpty()) return
        val targetIds = ids.toList()
        ioScope.launch {
            persistMutex.withLock {
                runCatching {
                    val table = table(context)
                    val current = _jobs.value
                    val present = targetIds.mapNotNull { latestById[it] ?: current[it] }
                    val removed = targetIds.filter { latestById[it] == null && current[it] == null }
                    table.upsert(present)
                    table.delete(removed)
                }
            }
        }
    }

    /** Parses the legacy DataStore JSON (pre-#56); used only by the one-time migration. */
    internal fun parse(raw: String): Map<String, MergeJobRecord> {
        return runCatching {
            val array = JSONArray(raw)
            buildMap {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val state = runCatching { MergeJobState.valueOf(obj.optString("state")) }
                        .getOrDefault(MergeJobState.Failed)
                    put(
                        id,
                        MergeJobRecord(
                            id = id,
                            title = obj.optString("title").ifBlank { "Merge download" },
                            description = obj.optString("description"),
                            sourceUrl = obj.optString("sourceUrl"),
                            outputFileName = obj.optString("outputFileName").ifBlank { "$id.mp4" },
                            state = state,
                            videoBytes = obj.optLong("videoBytes", 0L),
                            videoTotal = obj.optLong("videoTotal", 0L),
                            audioBytes = obj.optLong("audioBytes", 0L),
                            audioTotal = obj.optLong("audioTotal", 0L),
                            resultUri = obj.optString("resultUri").takeIf { it.isNotBlank() && it != "null" },
                            errorMessage = obj.optString("errorMessage").takeIf { it.isNotBlank() && it != "null" },
                            updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
                            mimeType = obj.optString("mimeType").ifBlank { "video/mp4" },
                            subfolder = obj.optString("subfolder").takeIf { it.isNotBlank() && it != "null" },
                        ),
                    )
                }
            }
        }.getOrDefault(emptyMap())
    }

    internal fun resetForTest() {
        latestById.clear()
        lastUiEmitAt.clear()
        lastPersistAt.clear()
        _jobs.value = emptyMap()
        loaded = false
        activeJobChecker = { MergeDownloadService.isJobActive(it) }
    }
}

