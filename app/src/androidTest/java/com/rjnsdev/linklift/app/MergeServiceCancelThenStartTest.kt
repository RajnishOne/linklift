package com.rjnsdev.linklift.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Retry cancels the old merge job and immediately enqueues a new one. The cancel used to end in an
 * unconditional stopSelf() on a background thread; when that ran after the new
 * startForegroundService() but before its startForeground(), Android crashed the app with
 * ForegroundServiceDidNotStartInTimeException. A crash kills this test process, so reaching the
 * end means no crash. The stop also must not destroy the service under the new job.
 */
@RunWith(AndroidJUnit4::class)
class MergeServiceCancelThenStartTest {

    @Test
    fun cancelFollowedByStartNeverCrashes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        MergeJobStore.ensureLoaded(context)
        repeat(25) { i ->
            MergeDownloadService.cancel(context, "missing-job-$i")
            MergeDownloadService.enqueue(
                context,
                MergeDownloadRequest(
                    jobId = "race-$i-${System.nanoTime()}",
                    sourceUrl = "https://example.com/race/$i",
                    title = "Race $i",
                    description = "test",
                    outputFileName = "race-$i.mp4",
                    mimeType = "video/mp4",
                    // Unreachable: the job fails fast and the service stops again.
                    videoUrl = "http://127.0.0.1:9/v.mp4",
                    videoExt = "mp4",
                    audioUrl = "http://127.0.0.1:9/a.m4a",
                    audioExt = "m4a",
                ),
            )
            Thread.sleep(1_500)
        }
        Thread.sleep(3_000)
        val raceJobs = MergeJobStore.snapshot().values.filter { it.id.startsWith("race-") }
        // A stop that lands after the new start was delivered used to destroy the service and
        // cancel the new job ("Cancelled") instead of letting it run.
        val killed = raceJobs.filter { it.state == MergeJobState.Cancelled || it.errorMessage == "Cancelled" }
        // Clean up the test jobs from the store.
        MergeJobStore.remove(context, raceJobs.map { it.id })
        Thread.sleep(1_000)
        assertTrue("Jobs cancelled by a racing stop: ${killed.map { it.id }}", killed.isEmpty())
    }
}
