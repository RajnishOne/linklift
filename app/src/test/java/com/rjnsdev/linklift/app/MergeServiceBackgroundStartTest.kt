package com.rjnsdev.linklift.app

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** #49: a refused foreground-service start must not crash; the job waits as Queued. */
class MergeServiceBackgroundStartTest {

    @Before
    fun setUp() {
        MergeDownloadService.clearActiveJobsForTest()
        MergeJobStore.resetForTest()
    }

    @After
    fun tearDown() {
        MergeDownloadService.clearActiveJobsForTest()
        MergeJobStore.resetForTest()
    }

    private fun request(id: String) = MergeDownloadRequest(
        jobId = id,
        sourceUrl = "https://example.com/watch?v=$id",
        title = "Video $id",
        description = "720p",
        outputFileName = "$id.mp4",
        mimeType = "video/mp4",
        videoUrl = "https://cdn.example.com/$id.mp4",
        videoExt = "mp4",
        audioUrl = "https://cdn.example.com/$id.m4a",
        audioExt = "m4a",
        subfolder = "Playlist",
    )

    @Test
    fun refusedStartIsRecordedAsQueuedAndDeferred() {
        val req = request("job-bg")
        MergeDownloadService.startOrDefer(req, null) {
            throw IllegalStateException("startForegroundService() not allowed due to mAllowStartForeground false")
        }

        val record = MergeJobStore.snapshot()["job-bg"]
        assertEquals(MergeJobState.Queued, record?.state)
        assertEquals("Playlist", record?.subfolder)
        assertEquals(setOf("job-bg"), MergeDownloadService.deferredJobIds())
        // Still counts as active, so reconciliation doesn't mark it "interrupted".
        assertTrue(MergeDownloadService.isJobActive("job-bg"))
        val (reconciled, changed) = MergeJobStore.reconcileJobs(MergeJobStore.snapshot())
        assertEquals(false, changed)
        assertEquals(MergeJobState.Queued, reconciled["job-bg"]?.state)
    }

    @Test
    fun deferredJobsStartOnceInOrderWhenAppReturns() {
        listOf("a", "b", "c").forEach { id ->
            MergeDownloadService.startOrDefer(request(id), null) { throw IllegalStateException("bg") }
        }
        val started = mutableListOf<String>()
        MergeDownloadService.startDeferred(null) { started += it.jobId }
        assertEquals(listOf("a", "b", "c"), started)

        MergeDownloadService.startDeferred(null) { started += it.jobId }
        assertEquals("Deferred jobs are started only once", 3, started.size)
        assertTrue(MergeDownloadService.deferredJobIds().isEmpty())
    }

    @Test
    fun successfulStartIsNotDeferred() {
        var started = false
        MergeDownloadService.startOrDefer(request("ok"), null) { started = true }
        assertTrue(started)
        assertTrue(MergeDownloadService.deferredJobIds().isEmpty())
        assertEquals(null, MergeJobStore.snapshot()["ok"])
    }

    @Test
    fun otherStartFailureIsNotDeferredAndDoesNotLeakActiveId() {
        val failure = runCatching {
            MergeDownloadService.startOrDefer(request("sec"), null) { throw SecurityException("no") }
        }.exceptionOrNull()
        assertTrue(failure is SecurityException)
        assertTrue(MergeDownloadService.deferredJobIds().isEmpty())
        assertEquals(false, MergeDownloadService.isJobActive("sec"))
    }

    @Test
    fun deferredRecordStoresSanitizedSubfolder() {
        val req = request("san").copy(subfolder = "  My/Playlist:  ")
        MergeDownloadService.startOrDefer(req, null) { throw IllegalStateException("bg") }
        assertEquals(
            MergeDownloadService.sanitizeSubfolder("  My/Playlist:  "),
            MergeJobStore.snapshot()["san"]?.subfolder,
        )
    }
}
