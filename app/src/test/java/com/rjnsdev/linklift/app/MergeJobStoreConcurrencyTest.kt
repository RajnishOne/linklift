package com.rjnsdev.linklift.app

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** #46: parallel video/audio progress callbacks must not overwrite each other's fields. */
class MergeJobStoreConcurrencyTest {

    private val jobId = "concurrency-job"

    @Before
    fun setUp() {
        MergeJobStore.resetForTest()
        MergeJobStore.upsert(
            MergeJobRecord(
                id = jobId,
                title = "Concurrent",
                description = "",
                sourceUrl = "https://example.com",
                outputFileName = "out.mp4",
                state = MergeJobState.DownloadingVideo,
                videoBytes = 0L,
                videoTotal = 1_000_000L,
                audioBytes = 0L,
                audioTotal = 1_000_000L,
                resultUri = null,
                errorMessage = null,
                updatedAt = 0L,
                mimeType = "video/mp4",
            ),
            null,
        )
    }

    @After
    fun tearDown() {
        MergeJobStore.resetForTest()
    }

    @Test
    fun parallelVideoAndAudioUpdatesAreNotLost() {
        val updatesPerStream = 20_000
        val pool = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        try {
            val video = pool.submit {
                start.await()
                repeat(updatesPerStream) {
                    MergeJobStore.update(null, jobId) { it.copy(videoBytes = it.videoBytes + 1) }
                }
            }
            val audio = pool.submit {
                start.await()
                repeat(updatesPerStream) {
                    MergeJobStore.update(null, jobId) { it.copy(audioBytes = it.audioBytes + 1) }
                }
            }
            start.countDown()
            video.get(30, TimeUnit.SECONDS)
            audio.get(30, TimeUnit.SECONDS)
        } finally {
            pool.shutdownNow()
        }

        val record = MergeJobStore.snapshot().getValue(jobId)
        assertEquals(updatesPerStream.toLong(), record.videoBytes)
        assertEquals(updatesPerStream.toLong(), record.audioBytes)
    }

    @Test
    fun updateForAbsentJobIsIgnored() {
        // Same state remove() leaves behind (no record in memory or in the flow); a late progress
        // callback from a cancelled download must not resurrect the job.
        MergeJobStore.resetForTest()
        MergeJobStore.update(null, jobId) { it.copy(videoBytes = 42L) }
        assertNull(MergeJobStore.snapshot()[jobId])
        assertNull(MergeJobStore.jobs.value[jobId])
    }
}
