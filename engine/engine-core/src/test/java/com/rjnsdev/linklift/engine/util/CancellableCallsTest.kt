package com.rjnsdev.linklift.engine.util

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.job
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * #42: a CDN that accepts the connection but never sends response headers blocked the download
 * worker forever (readTimeout was 0) and cancelling the job couldn't unblock it.
 */
class CancellableCallsTest {

    private lateinit var server: MockWebServer

    // Downloads run in a detached scope: if a regression leaves the call blocked, the test
    // fails on its assertion instead of runBlocking waiting forever for a stuck child.
    private val detached = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Infinite read timeout, as before the fix, so only cancellation can unblock the call.
    private val noTimeoutClient = OkHttpClient.Builder().readTimeout(0, TimeUnit.SECONDS).build()

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        detached.cancel()
        server.shutdown() // also unblocks any thread a regression left stuck in a socket read
    }

    @Test(timeout = 20_000)
    fun cancellingTheCoroutineAbortsACallThatNeverGetsAResponse() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val request = Request.Builder().url(server.url("/videoplayback")).build()
        val started = CompletableDeferred<Unit>()

        val download = detached.async {
            started.complete(Unit)
            noTimeoutClient.newCall(request).executeCancellable { it.code }
        }
        started.await()
        server.takeRequest(5, TimeUnit.SECONDS) // the request reached the server and is now stuck
        Thread.sleep(200)

        // Must unwind promptly; with a plain execute() the thread stays blocked forever.
        // join() (unlike await) can't mistake withTimeoutOrNull's own cancellation for success.
        download.cancel()
        val finished = withTimeoutOrNull(5_000) { download.join(); true }
        assertEquals("cancelled download must release its worker", true, finished)
        assertTrue(download.isCancelled)
    }

    @Test
    fun normalResponsesAreUnaffected() = runBlocking {
        server.enqueue(MockResponse().setBody("ok"))
        val request = Request.Builder().url(server.url("/ok")).build()

        val body = noTimeoutClient.newCall(request).executeCancellable { it.body!!.string() }

        assertEquals("ok", body)
    }

    @Test(timeout = 20_000)
    fun callStartedFromAnAlreadyCancellingCoroutineIsAbortedImmediately() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val request = Request.Builder().url(server.url("/never")).build()

        val download = detached.async {
            coroutineContext.job.cancel() // e.g. user cancelled between two chunk requests
            noTimeoutClient.newCall(request).executeCancellable { it.code }
        }
        val finished = withTimeoutOrNull(5_000) { download.join(); true }
        assertEquals(true, finished)
        assertTrue(download.isCancelled)
    }
}
