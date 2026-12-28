package com.rjnsdev.linklift.app.storage

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * The app's SQLite database (`linklift_downloads.db`), shared by [StructuredDownloadStore] and
 * [MergeJobTable]. One process-wide helper so both use the same connection.
 *
 * Version history:
 * - 1: `downloads` (DownloadManager ids -> source URL / subfolder).
 * - 2: `merge_jobs` (merge-job history, previously one JSON string in DataStore, #56).
 * - 3: `merge_jobs` gains `format_id` / `video_height`, so a retry keeps the chosen quality (#119).
 */
internal class LinkLiftDatabase private constructor(context: Context, name: String) : SQLiteOpenHelper(
    context,
    name,
    null,
    DATABASE_VERSION,
) {
    override fun onCreate(db: SQLiteDatabase) {
        createDownloadsTable(db)
        createMergeJobsTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createMergeJobsTable(db) // already has the version 3 columns
        } else if (oldVersion < 3) {
            db.execSQL("ALTER TABLE ${MergeJobTable.TABLE} ADD COLUMN ${MergeJobTable.FORMAT_ID} TEXT")
            db.execSQL("ALTER TABLE ${MergeJobTable.TABLE} ADD COLUMN ${MergeJobTable.VIDEO_HEIGHT} INTEGER")
        }
    }

    private fun createDownloadsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_DOWNLOADS (
                $COLUMN_ID INTEGER PRIMARY KEY,
                $COLUMN_SOURCE_URL TEXT NOT NULL,
                $COLUMN_SUBFOLDER TEXT,
                $COLUMN_CREATED_AT INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_downloads_created_at ON $TABLE_DOWNLOADS ($COLUMN_CREATED_AT)"
        )
    }

    private fun createMergeJobsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS ${MergeJobTable.TABLE} (
                ${MergeJobTable.ID} TEXT PRIMARY KEY,
                ${MergeJobTable.TITLE} TEXT NOT NULL,
                ${MergeJobTable.DESCRIPTION} TEXT NOT NULL,
                ${MergeJobTable.SOURCE_URL} TEXT NOT NULL,
                ${MergeJobTable.OUTPUT_FILE_NAME} TEXT NOT NULL,
                ${MergeJobTable.STATE} TEXT NOT NULL,
                ${MergeJobTable.VIDEO_BYTES} INTEGER NOT NULL,
                ${MergeJobTable.VIDEO_TOTAL} INTEGER NOT NULL,
                ${MergeJobTable.AUDIO_BYTES} INTEGER NOT NULL,
                ${MergeJobTable.AUDIO_TOTAL} INTEGER NOT NULL,
                ${MergeJobTable.RESULT_URI} TEXT,
                ${MergeJobTable.ERROR_MESSAGE} TEXT,
                ${MergeJobTable.UPDATED_AT} INTEGER NOT NULL,
                ${MergeJobTable.MIME_TYPE} TEXT NOT NULL,
                ${MergeJobTable.SUBFOLDER} TEXT,
                ${MergeJobTable.FORMAT_ID} TEXT,
                ${MergeJobTable.VIDEO_HEIGHT} INTEGER
            )
            """.trimIndent()
        )
    }

    companion object {
        const val DATABASE_NAME = "linklift_downloads.db"
        const val DATABASE_VERSION = 3

        const val TABLE_DOWNLOADS = "downloads"
        const val COLUMN_ID = "id"
        const val COLUMN_SOURCE_URL = "source_url"
        const val COLUMN_SUBFOLDER = "subfolder"
        const val COLUMN_CREATED_AT = "created_at"

        @Volatile
        private var instance: LinkLiftDatabase? = null

        fun get(context: Context): LinkLiftDatabase =
            instance ?: synchronized(this) {
                instance ?: LinkLiftDatabase(context.applicationContext, DATABASE_NAME).also { instance = it }
            }

        /** A separate database file for instrumented tests, so they never touch the app's data. */
        fun forTest(context: Context, name: String): LinkLiftDatabase =
            LinkLiftDatabase(context.applicationContext, name)
    }
}
