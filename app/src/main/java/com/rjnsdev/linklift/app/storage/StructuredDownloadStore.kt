package com.rjnsdev.linklift.app.storage

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.rjnsdev.linklift.app.PreferenceKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * SQLite-backed structured storage for tracking download metadata (source URLs, subfolders, timestamps),
 * replacing legacy ad-hoc JSON blobs in DataStore preferences.
 */
class StructuredDownloadStore internal constructor(private val dbHelper: LinkLiftDatabase) {

    constructor(context: Context) : this(LinkLiftDatabase.get(context))

    /**
     * Persist or update a download record.
     */
    suspend fun save(
        id: Long,
        sourceUrl: String,
        subfolder: String? = null,
        createdAt: Long = System.currentTimeMillis()
    ) = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val values = ContentValues().apply {
            put(LinkLiftDatabase.COLUMN_ID, id)
            put(LinkLiftDatabase.COLUMN_SOURCE_URL, sourceUrl)
            put(LinkLiftDatabase.COLUMN_SUBFOLDER, subfolder)
            put(LinkLiftDatabase.COLUMN_CREATED_AT, createdAt)
        }
        db.insertWithOnConflict(
            LinkLiftDatabase.TABLE_DOWNLOADS,
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    /**
     * Get a download record by id.
     */
    suspend fun get(id: Long): DownloadRecord? = withContext(Dispatchers.IO) {
        val db = dbHelper.readableDatabase
        val cursor = db.query(
            LinkLiftDatabase.TABLE_DOWNLOADS,
            arrayOf(
                LinkLiftDatabase.COLUMN_ID,
                LinkLiftDatabase.COLUMN_SOURCE_URL,
                LinkLiftDatabase.COLUMN_SUBFOLDER,
                LinkLiftDatabase.COLUMN_CREATED_AT
            ),
            "${LinkLiftDatabase.COLUMN_ID} = ?",
            arrayOf(id.toString()),
            null,
            null,
            null
        )
        cursor.use {
            if (it.moveToFirst()) {
                it.toDownloadRecord()
            } else null
        }
    }

    /**
     * Return all source URLs mapped by download id.
     */
    suspend fun getAllSourceUrls(): Map<Long, String> = withContext(Dispatchers.IO) {
        val db = dbHelper.readableDatabase
        val cursor = db.query(
            LinkLiftDatabase.TABLE_DOWNLOADS,
            arrayOf(LinkLiftDatabase.COLUMN_ID, LinkLiftDatabase.COLUMN_SOURCE_URL),
            null,
            null,
            null,
            null,
            null
        )
        cursor.use { c ->
            buildMap {
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val url = c.getString(1)
                    if (url.isNotBlank()) {
                        put(id, url)
                    }
                }
            }
        }
    }

    /**
     * Return all subfolders mapped by download id (excluding null or blank values).
     */
    suspend fun getAllSubfolders(): Map<Long, String> = withContext(Dispatchers.IO) {
        val db = dbHelper.readableDatabase
        val cursor = db.query(
            LinkLiftDatabase.TABLE_DOWNLOADS,
            arrayOf(LinkLiftDatabase.COLUMN_ID, LinkLiftDatabase.COLUMN_SUBFOLDER),
            "${LinkLiftDatabase.COLUMN_SUBFOLDER} IS NOT NULL AND ${LinkLiftDatabase.COLUMN_SUBFOLDER} != ''",
            null,
            null,
            null,
            null
        )
        cursor.use { c ->
            buildMap {
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val sub = c.getString(1)
                    if (!sub.isNullOrBlank()) {
                        put(id, sub)
                    }
                }
            }
        }
    }

    /**
     * Return all download IDs tracked in the database.
     */
    suspend fun getAllIds(): Set<Long> = withContext(Dispatchers.IO) {
        val db = dbHelper.readableDatabase
        val cursor = db.query(
            LinkLiftDatabase.TABLE_DOWNLOADS,
            arrayOf(LinkLiftDatabase.COLUMN_ID),
            null,
            null,
            null,
            null,
            null
        )
        cursor.use { c ->
            buildSet {
                while (c.moveToNext()) {
                    add(c.getLong(0))
                }
            }
        }
    }

    /**
     * Return all download records sorted by creation date descending.
     */
    suspend fun getAllRecords(): List<DownloadRecord> = withContext(Dispatchers.IO) {
        val db = dbHelper.readableDatabase
        val cursor = db.query(
            LinkLiftDatabase.TABLE_DOWNLOADS,
            arrayOf(
                LinkLiftDatabase.COLUMN_ID,
                LinkLiftDatabase.COLUMN_SOURCE_URL,
                LinkLiftDatabase.COLUMN_SUBFOLDER,
                LinkLiftDatabase.COLUMN_CREATED_AT
            ),
            null,
            null,
            null,
            null,
            "${LinkLiftDatabase.COLUMN_CREATED_AT} DESC"
        )
        cursor.use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(c.toDownloadRecord())
                }
            }
        }
    }

    /**
     * Remove a single download record.
     */
    suspend fun remove(id: Long): Boolean = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val count = db.delete(
            LinkLiftDatabase.TABLE_DOWNLOADS,
            "${LinkLiftDatabase.COLUMN_ID} = ?",
            arrayOf(id.toString())
        )
        count > 0
    }

    /**
     * Remove multiple download records by ID.
     */
    suspend fun remove(ids: Collection<Long>): Int = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext 0
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
            var count = 0
            ids.chunked(500).forEach { chunk ->
                val placeholders = chunk.joinToString(",") { "?" }
                val args = chunk.map { it.toString() }.toTypedArray()
                count += db.delete(
                    LinkLiftDatabase.TABLE_DOWNLOADS,
                    "${LinkLiftDatabase.COLUMN_ID} IN ($placeholders)",
                    args
                )
            }
            db.setTransactionSuccessful()
            count
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Clear all records.
     */
    suspend fun clear() = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        db.delete(LinkLiftDatabase.TABLE_DOWNLOADS, null, null)
    }

    /**
     * One-time migration of the legacy DataStore keys into SQLite, after which the keys are
     * removed and never read again (#55):
     * - `download_source_urls` / `download_subfolders` JSON maps;
     * - the `download_ids` set. Downloads tracked only there get a row with a blank source URL,
     *   so they stay in the Downloads list.
     */
    suspend fun migrateFromDataStoreIfNeeded(dataStore: DataStore<Preferences>) {
        withContext(Dispatchers.IO) {
            val prefs = dataStore.data.firstOrNull() ?: return@withContext
            val sourceUrlsJson = prefs[PreferenceKeys.downloadSourceUrls]
            val subfoldersJson = prefs[PreferenceKeys.downloadSubfolders]
            val legacyIds = prefs[PreferenceKeys.downloadIds]

            if (sourceUrlsJson == null && subfoldersJson == null && legacyIds == null) {
                return@withContext
            }

            val sourceUrls = parseJsonMap(sourceUrlsJson)
            val subfolders = parseJsonMap(subfoldersJson)
            val trackedIds = legacyIds.orEmpty().mapNotNull { it.toLongOrNull() }

            val allIds = sourceUrls.keys + subfolders.keys + trackedIds
            if (allIds.isNotEmpty()) {
                val db = dbHelper.writableDatabase
                db.beginTransaction()
                try {
                    allIds.forEach { id ->
                        val existing = get(id)
                        val sourceUrl = sourceUrls[id] ?: existing?.sourceUrl ?: ""
                        val subfolder = subfolders[id] ?: existing?.subfolder
                        val createdAt = existing?.createdAt ?: System.currentTimeMillis()
                        val values = ContentValues().apply {
                            put(LinkLiftDatabase.COLUMN_ID, id)
                            put(LinkLiftDatabase.COLUMN_SOURCE_URL, sourceUrl)
                            put(LinkLiftDatabase.COLUMN_SUBFOLDER, subfolder)
                            put(LinkLiftDatabase.COLUMN_CREATED_AT, createdAt)
                        }
                        db.insertWithOnConflict(
                            LinkLiftDatabase.TABLE_DOWNLOADS,
                            null,
                            values,
                            SQLiteDatabase.CONFLICT_REPLACE
                        )
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }

            dataStore.edit { editPrefs ->
                editPrefs.remove(PreferenceKeys.downloadSourceUrls)
                editPrefs.remove(PreferenceKeys.downloadSubfolders)
                editPrefs.remove(PreferenceKeys.downloadIds)
            }
        }
    }

    private fun parseJsonMap(raw: String?): Map<Long, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val json = JSONObject(raw)
            buildMap {
                val keys = json.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val id = key.toLongOrNull() ?: continue
                    val value = json.optString(key).takeIf { it.isNotBlank() } ?: continue
                    put(id, value)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun Cursor.toDownloadRecord(): DownloadRecord {
        val id = getLong(getColumnIndexOrThrow(LinkLiftDatabase.COLUMN_ID))
        val sourceUrl = getString(getColumnIndexOrThrow(LinkLiftDatabase.COLUMN_SOURCE_URL))
        val subfolder = if (isNull(getColumnIndexOrThrow(LinkLiftDatabase.COLUMN_SUBFOLDER))) {
            null
        } else {
            getString(getColumnIndexOrThrow(LinkLiftDatabase.COLUMN_SUBFOLDER))
        }
        val createdAt = getLong(getColumnIndexOrThrow(LinkLiftDatabase.COLUMN_CREATED_AT))
        return DownloadRecord(
            id = id,
            sourceUrl = sourceUrl,
            subfolder = subfolder,
            createdAt = createdAt
        )
    }
}
