package com.rjnsdev.linklift.engine.util


import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** #80: analysis must end on time even when the work is stuck in a call that can't be interrupted. */
class DeadlineTest {

    /** Simulates yt-dlp/DNS: blocks the thread and ignores coroutine cancellation. */
    private fun uninterruptibleBlock(release: CountDownLatch) {
        while (!release.await(50, TimeUnit.MILLISECONDS)) {
            // keep blocking regardless of interrupts/cancellation
        }
    }

    @Test(timeout = 10_000)
    fun timesOutEvenWhenWorkCannotBeInterrupted() = runBlocking {
        val release = CountDownLatch(1)
        val started = System.nanoTime()
        val error = runCatching {
            withResolutionDeadline(300) { uninterruptibleBlock(release); "never" }
        }.exceptionOrNull()
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        release.countDown()

        assertTrue("expected ResolutionTimeoutException, got $error", error is ResolutionTimeoutException)
        assertTrue("returned after ${elapsedMs}ms", elapsedMs < 2_000)
        assertTrue(error!!.message!!.contains("took too long"))
    }

    @Test(timeout = 10_000)
    fun callerCancellationReturnsImmediately() = runBlocking {
        val release = CountDownLatch(1)
        val analysis = async(Dispatchers.Default) {
            withResolutionDeadline(60_000) { uninterruptibleBlock(release); "never" }
        }
        Thread.sleep(100)
        analysis.cancel() // "Cancel analysis"
        val finished = withTimeoutOrNull(2_000) { analysis.join(); true }
        release.countDown()
        assertEquals("cancel must not wait for the stuck worker", true, finished)
    }

    @Test
    fun resultsAndErrorsPassThrough() = runBlocking {
        assertEquals("ok", withResolutionDeadline(5_000) { "ok" })
        val error = runCatching { withResolutionDeadline(5_000) { throw IOException("boom") } }.exceptionOrNull()
        assertTrue(error is IOException && error.message == "boom")
    }
}
