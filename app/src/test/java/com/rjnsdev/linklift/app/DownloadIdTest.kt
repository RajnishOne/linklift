package com.rjnsdev.linklift.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadIdTest {

    @Test
    fun systemDownloadIdPreservesId() {
        val downloadId = DownloadId.System(12345L)
        assertEquals(12345L, downloadId.id)
        assertEquals("12345", downloadId.toString())

        val parsed = DownloadId.fromLong(12345L)
        assertTrue(parsed is DownloadId.System)
        assertEquals(12345L, (parsed as DownloadId.System).id)
    }

    @Test
    fun mergeDownloadIdPreservesJobId() {
        val jobId = "job_test_123"
        val downloadId = DownloadId.Merge(jobId)
        assertEquals(jobId, downloadId.jobId)
        assertEquals(jobId, downloadId.toString())
    }

    @Test
    fun fromStringHandlesPositiveAndNonNumericStrings() {
        val sys = DownloadId.fromString("98765")
        assertTrue(sys is DownloadId.System)
        assertEquals(98765L, (sys as DownloadId.System).id)

        val customJob = DownloadId.fromString("custom_job_id")
        assertTrue(customJob is DownloadId.Merge)
        assertEquals("custom_job_id", (customJob as DownloadId.Merge).jobId)
    }
}
