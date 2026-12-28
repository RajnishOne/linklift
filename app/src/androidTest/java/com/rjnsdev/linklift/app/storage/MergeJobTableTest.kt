package com.rjnsdev.linklift.app.storage

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rjnsdev.linklift.app.MergeJobRecord
import com.rjnsdev.linklift.app.MergeJobState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MergeJobTableTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    // Separate database file: never touches the app's real merge history.
    private val database = LinkLiftDatabase.forTest(context, TEST_DB)
    private lateinit var table: MergeJobTable

    @Before
    fun setUp() {
        table = MergeJobTable(database)
        table.clear()
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase(TEST_DB)
    }

    private companion object {
        const val TEST_DB = "linklift_merge_jobs_test.db"
    }

    private fun job(id: String, state: MergeJobState = MergeJobState.Completed, subfolder: String? = "Music") =
        MergeJobRecord(
            id = id,
            title = "Title $id",
            description = "720p",
            sourceUrl = "https://example.com/$id",
            outputFileName = "$id.mp4",
            state = state,
            videoBytes = 10L,
            videoTotal = 20L,
            audioBytes = 3L,
            audioTotal = 4L,
            resultUri = if (state == MergeJobState.Completed) "content://media/external/downloads/1" else null,
            errorMessage = if (state == MergeJobState.Failed) "boom" else null,
            updatedAt = 1234L,
            mimeType = "video/mp4",
            subfolder = subfolder,
            formatId = "313",
            videoHeight = 1350,
        )

    @Test
    fun upsertLoadRoundTripsEveryField() {
        val records = listOf(job("a"), job("b", MergeJobState.Failed, subfolder = null))
        table.upsert(records)
        assertEquals(records.associateBy { it.id }, table.loadAll())
    }

    @Test
    fun upsertReplacesSingleRowOnly() {
        table.upsert(listOf(job("a"), job("b")))
        table.upsert(listOf(job("a", MergeJobState.Failed)))
        val all = table.loadAll()
        assertEquals(MergeJobState.Failed, all["a"]?.state)
        assertEquals(MergeJobState.Completed, all["b"]?.state)
    }

    @Test
    fun deleteRemovesOnlyGivenIds() {
        table.upsert((1..1200).map { job("j$it") })
        table.delete((1..1100).map { "j$it" })
        val all = table.loadAll()
        assertEquals(100, all.size)
        assertNull(all["j1"])
        assertTrue("j1200" in all)
    }

    @Test
    fun upgradeFromVersion2KeepsJobsAndAddsFormatColumns() {
        val name = "linklift_merge_jobs_upgrade_test.db"
        context.deleteDatabase(name)
        context.openOrCreateDatabase(name, 0, null).use { db ->
            db.execSQL(
                "CREATE TABLE merge_jobs (id TEXT PRIMARY KEY, title TEXT NOT NULL, description TEXT NOT NULL, " +
                    "source_url TEXT NOT NULL, output_file_name TEXT NOT NULL, state TEXT NOT NULL, " +
                    "video_bytes INTEGER NOT NULL, video_total INTEGER NOT NULL, audio_bytes INTEGER NOT NULL, " +
                    "audio_total INTEGER NOT NULL, result_uri TEXT, error_message TEXT, updated_at INTEGER NOT NULL, " +
                    "mime_type TEXT NOT NULL, subfolder TEXT)"
            )
            db.execSQL("INSERT INTO merge_jobs VALUES ('old','T','720p','u','o.mp4','Failed',1,2,3,4,NULL,'boom',5,'video/mp4',NULL)")
            db.version = 2
        }
        val upgraded = LinkLiftDatabase.forTest(context, name)
        try {
            val upgradedTable = MergeJobTable(upgraded)
            val old = upgradedTable.loadAll().getValue("old")
            assertEquals(MergeJobState.Failed, old.state)
            assertNull(old.formatId)
            assertNull(old.videoHeight)
            upgradedTable.upsert(listOf(job("new")))
            assertEquals(1350, upgradedTable.loadAll().getValue("new").videoHeight)
        } finally {
            upgraded.close()
            context.deleteDatabase(name)
        }
    }
}
