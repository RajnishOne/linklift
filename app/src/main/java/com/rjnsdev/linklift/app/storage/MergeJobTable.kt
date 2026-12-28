package com.rjnsdev.linklift.app.storage

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.rjnsdev.linklift.app.MergeJobRecord
import com.rjnsdev.linklift.app.MergeJobState

/**
 * Merge-job history, one row per job (#56). Replaces re-serialising every job into a single
 * DataStore string on each change. Rows are never pruned: they are the Downloads history, and
 * Failed rows feed "Retry all" (#28).
 */
internal class MergeJobTable(private val database: LinkLiftDatabase) {
    constructor(context: Context) : this(LinkLiftDatabase.get(context))

    fun loadAll(): Map<String, MergeJobRecord> {
        val db = database.readableDatabase
        return db.query(TABLE, null, null, null, null, null, null).use { cursor ->
            buildMap {
                while (cursor.moveToNext()) {
                    val record = cursor.toRecord()
                    put(record.id, record)
                }
            }
        }
    }

    fun upsert(records: Collection<MergeJobRecord>) {
        if (records.isEmpty()) return
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            records.forEach { record ->
                db.insertWithOnConflict(TABLE, null, record.toValues(), SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun delete(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            ids.chunked(500).forEach { chunk ->
                val placeholders = chunk.joinToString(",") { "?" }
                db.delete(TABLE, "$ID IN ($placeholders)", chunk.toTypedArray())
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun clear() {
        database.writableDatabase.delete(TABLE, null, null)
    }

    private fun MergeJobRecord.toValues() = ContentValues().apply {
        put(ID, id)
        put(TITLE, title)
        put(DESCRIPTION, description)
        put(SOURCE_URL, sourceUrl)
        put(OUTPUT_FILE_NAME, outputFileName)
        put(STATE, state.name)
        put(VIDEO_BYTES, videoBytes)
        put(VIDEO_TOTAL, videoTotal)
        put(AUDIO_BYTES, audioBytes)
        put(AUDIO_TOTAL, audioTotal)
        put(RESULT_URI, resultUri)
        put(ERROR_MESSAGE, errorMessage)
        put(UPDATED_AT, updatedAt)
        put(MIME_TYPE, mimeType)
        put(SUBFOLDER, subfolder)
        put(FORMAT_ID, formatId)
        put(VIDEO_HEIGHT, videoHeight)
    }

    private fun Cursor.toRecord(): MergeJobRecord {
        fun str(column: String) = getColumnIndexOrThrow(column).let { if (isNull(it)) null else getString(it) }
        fun long(column: String) = getLong(getColumnIndexOrThrow(column))
        return MergeJobRecord(
            id = str(ID).orEmpty(),
            title = str(TITLE).orEmpty(),
            description = str(DESCRIPTION).orEmpty(),
            sourceUrl = str(SOURCE_URL).orEmpty(),
            outputFileName = str(OUTPUT_FILE_NAME).orEmpty(),
            state = runCatching { MergeJobState.valueOf(str(STATE).orEmpty()) }.getOrDefault(MergeJobState.Failed),
            videoBytes = long(VIDEO_BYTES),
            videoTotal = long(VIDEO_TOTAL),
            audioBytes = long(AUDIO_BYTES),
            audioTotal = long(AUDIO_TOTAL),
            resultUri = str(RESULT_URI),
            errorMessage = str(ERROR_MESSAGE),
            updatedAt = long(UPDATED_AT),
            mimeType = str(MIME_TYPE).orEmpty().ifBlank { "video/mp4" },
            subfolder = str(SUBFOLDER),
            formatId = str(FORMAT_ID),
            videoHeight = getColumnIndexOrThrow(VIDEO_HEIGHT).let { if (isNull(it)) null else getInt(it) },
        )
    }

    companion object {
        const val TABLE = "merge_jobs"
        const val ID = "id"
        const val TITLE = "title"
        const val DESCRIPTION = "description"
        const val SOURCE_URL = "source_url"
        const val OUTPUT_FILE_NAME = "output_file_name"
        const val STATE = "state"
        const val VIDEO_BYTES = "video_bytes"
        const val VIDEO_TOTAL = "video_total"
        const val AUDIO_BYTES = "audio_bytes"
        const val AUDIO_TOTAL = "audio_total"
        const val RESULT_URI = "result_uri"
        const val ERROR_MESSAGE = "error_message"
        const val UPDATED_AT = "updated_at"
        const val MIME_TYPE = "mime_type"
        const val SUBFOLDER = "subfolder"
        const val FORMAT_ID = "format_id"
        const val VIDEO_HEIGHT = "video_height"
    }
}
