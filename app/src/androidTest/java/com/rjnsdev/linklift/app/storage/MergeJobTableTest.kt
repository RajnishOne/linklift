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
}
