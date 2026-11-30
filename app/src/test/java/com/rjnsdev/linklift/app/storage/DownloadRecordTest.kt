package com.rjnsdev.linklift.app.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadRecordTest {

    @Test
    fun testDownloadRecordProperties() {
        val now = System.currentTimeMillis()
        val record = DownloadRecord(
            id = 12345L,
            sourceUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            subfolder = "Rick Astley",
            createdAt = now
        )

        assertEquals(12345L, record.id)
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", record.sourceUrl)
        assertEquals("Rick Astley", record.subfolder)
        assertEquals(now, record.createdAt)
    }

    @Test
    fun testDownloadRecordDefaultSubfolderAndTimestamp() {
        val before = System.currentTimeMillis()
        val record = DownloadRecord(
            id = 999L,
            sourceUrl = "https://instagram.com/reel/123456",
        )
        val after = System.currentTimeMillis()

        assertNull(record.subfolder)
        assertTrue(record.createdAt in before..after)
    }

    @Test
    fun testDownloadRecordCopy() {
        val record = DownloadRecord(
            id = 555L,
            sourceUrl = "https://example.com/video.mp4",
            subfolder = null,
        )

        val updated = record.copy(subfolder = "My Videos")
        assertEquals(555L, updated.id)
        assertEquals("https://example.com/video.mp4", updated.sourceUrl)
        assertEquals("My Videos", updated.subfolder)
        assertEquals(record.createdAt, updated.createdAt)
    }

    @Test
    fun testDownloadRecordEquality() {
        val now = 1700000000000L
        val r1 = DownloadRecord(1L, "url1", "sub1", now)
        val r2 = DownloadRecord(1L, "url1", "sub1", now)
        val r3 = DownloadRecord(2L, "url1", "sub1", now)

        assertEquals(r1, r2)
        assertEquals(r1.hashCode(), r2.hashCode())
        assertTrue(r1 != r3)
    }
}
