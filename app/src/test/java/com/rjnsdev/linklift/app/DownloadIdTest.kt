package com.rjnsdev.linklift.app

import com.rjnsdev.linklift.app.util.mergeJobToDownloadId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadIdTest {

    @Test
    fun systemDownloadIdPreservesPositiveNumericId() {
        val downloadId = DownloadId.System(12345L)
        assertEquals(12345L, downloadId.id)
        assertEquals(12345L, downloadId.numericId)
        assertEquals("12345", downloadId.toString())

        val parsed = DownloadId.fromLong(12345L)
        assertTrue(parsed is DownloadId.System)
        assertEquals(12345L, (parsed as DownloadId.System).id)
    }

    @Test
    fun mergeDownloadIdGeneratesNegativeNumericId() {
        val jobId = "job_test_123"
        val downloadId = DownloadId.Merge(jobId)
        assertEquals(jobId, downloadId.jobId)
        assertTrue(downloadId.numericId < 0L)
        assertEquals(mergeJobToDownloadId(jobId), downloadId.numericId)
        assertEquals(jobId, downloadId.toString())

        val parsed = DownloadId.fromLong(downloadId.numericId)
        assertTrue(parsed is DownloadId.Merge)
        assertEquals(downloadId.numericId, parsed.numericId)
    }

    @Test
    fun fromStringHandlesPositiveNegativeAndNonNumericStrings() {
        val sys = DownloadId.fromString("98765")
        assertTrue(sys is DownloadId.System)
        assertEquals(98765L, sys.numericId)

        val mergeNumeric = mergeJobToDownloadId("merge_uuid_abc")
        val mergeParsed = DownloadId.fromString(mergeNumeric.toString())
        assertTrue(mergeParsed is DownloadId.Merge)
        assertEquals(mergeNumeric, mergeParsed.numericId)

        val customJob = DownloadId.fromString("custom_job_id")
        assertTrue(customJob is DownloadId.Merge)
        assertEquals("custom_job_id", (customJob as DownloadId.Merge).jobId)
        assertEquals(mergeJobToDownloadId("custom_job_id"), customJob.numericId)
    }
}
