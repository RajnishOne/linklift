package com.rjnsdev.linklift.app.extractor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** #57: the warm-up and the first analysis may start Python concurrently. */
class StartOnceTest {

    @Test
    fun concurrentCallersStartExactlyOnceAndAllWaitForIt() {
        val started = AtomicBoolean(false)
        val startCalls = AtomicInteger(0)
        // Mirrors Python.start(): slow, and throws if called a second time.
        val once = StartOnce(
            isStarted = { started.get() },
            start = {
                check(startCalls.incrementAndGet() == 1) { "Python.start() called twice" }
                Thread.sleep(200)
                started.set(true)
            },
        )

        val threads = 8
        val pool = Executors.newFixedThreadPool(threads)
        val go = CountDownLatch(1)
        val sawStartedAfterReturn = AtomicInteger(0)
        try {
            val futures = (1..threads).map {
                pool.submit {
                    go.await()
                    once.ensureStarted()
                    if (started.get()) sawStartedAfterReturn.incrementAndGet()
                }
            }
            go.countDown()
            futures.forEach { it.get(10, TimeUnit.SECONDS) } // rethrows "called twice" if it happened
        } finally {
            pool.shutdownNow()
        }

        assertEquals(1, startCalls.get())
        // No caller may proceed (e.g. call Python.getInstance()) before startup has finished.
        assertEquals(threads, sawStartedAfterReturn.get())
    }

    @Test
    fun failedStartIsRetriedByTheNextCaller() {
        var attempts = 0
        var started = false
        val once = StartOnce(isStarted = { started }, start = {
            attempts++
            if (attempts == 1) error("transient failure")
            started = true
        })

        assertTrue(runCatching { once.ensureStarted() }.isFailure)
        once.ensureStarted()

        assertEquals(2, attempts)
        assertTrue(started)
    }
}
