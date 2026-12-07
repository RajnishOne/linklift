package com.rjnsdev.linklift.app.storage

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StructuredDownloadStoreTest {

    private lateinit var store: StructuredDownloadStore

    @Before
    fun setUp() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // Separate database file: never touches the app's real download tracking.
        database = LinkLiftDatabase.forTest(context, TEST_DB)
        store = StructuredDownloadStore(database)
        store.clear()
        Unit // JUnit requires @Before/@After to return void
    }

    private lateinit var database: LinkLiftDatabase

    private companion object {
        const val TEST_DB = "linklift_downloads_store_test.db"
    }

    @After
    fun tearDown() {
        database.close()
        InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(TEST_DB)
    }

    @Test
    fun testSaveAndGetRecord() = runBlocking {
        store.save(id = 1001L, sourceUrl = "https://example.com/video.mp4", subfolder = "Movies")
        val record = store.get(1001L)

        assertNotNull(record)
        assertEquals(1001L, record?.id)
        assertEquals("https://example.com/video.mp4", record?.sourceUrl)
        assertEquals("Movies", record?.subfolder)
    }

    @Test
    fun testGetAllIdsAndUrls() = runBlocking {
        store.save(id = 1L, sourceUrl = "https://example.com/1.mp4", subfolder = "A")
        store.save(id = 2L, sourceUrl = "https://example.com/2.mp4", subfolder = null)

        val ids = store.getAllIds()
        assertEquals(setOf(1L, 2L), ids)

        val urls = store.getAllSourceUrls()
        assertEquals(2, urls.size)
        assertEquals("https://example.com/1.mp4", urls[1L])
        assertEquals("https://example.com/2.mp4", urls[2L])

        val subfolders = store.getAllSubfolders()
        assertEquals(1, subfolders.size)
        assertEquals("A", subfolders[1L])
    }

    @Test
    fun testRemoveRecord() = runBlocking {
        store.save(id = 42L, sourceUrl = "https://example.com/42.mp4")
        assertTrue(store.getAllIds().contains(42L))

        store.remove(42L)
        assertNull(store.get(42L))
        assertTrue(store.getAllIds().isEmpty())
    }

    @Test
    fun testRemoveBatchRecords() = runBlocking {
        store.save(id = 10L, sourceUrl = "https://example.com/10.mp4")
        store.save(id = 20L, sourceUrl = "https://example.com/20.mp4")
        store.save(id = 30L, sourceUrl = "https://example.com/30.mp4")

        store.remove(listOf(10L, 20L))
        val remainingIds = store.getAllIds()
        assertEquals(setOf(30L), remainingIds)
    }

    @Test
    fun testClearAllRecords() = runBlocking {
        store.save(id = 1L, sourceUrl = "https://example.com/1.mp4")
        store.save(id = 2L, sourceUrl = "https://example.com/2.mp4")

        store.clear()
        assertTrue(store.getAllIds().isEmpty())
        assertTrue(store.getAllRecords().isEmpty())
    }
}
