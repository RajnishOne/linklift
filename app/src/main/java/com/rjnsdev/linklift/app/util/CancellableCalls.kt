package com.rjnsdev.linklift.app.util

import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Call
import okhttp3.Response
import java.io.IOException

/**
 * Executes a blocking OkHttp [Call] and runs [block] on the response, aborting the call as soon
 * as the calling coroutine starts cancelling.
 *
 * Coroutine cancellation alone can't interrupt a thread blocked in a socket read (e.g. a CDN
 * that never sends response headers). [Call.cancel] can: it closes the socket so the blocked
 * read throws immediately, the coroutine unwinds, and temp files are cleaned up.
 *
 * `onCancelling = true` (an internal but long-stable kotlinx API) is required: a plain
 * `invokeOnCompletion` would only fire after the job completes, which can't happen while the
 * thread is still blocked. `inline` keeps non-local `return`/`break` working inside [block].
 */
@OptIn(InternalCoroutinesApi::class)
internal suspend inline fun <T> Call.executeCancellable(block: (Response) -> T): T {
    val call = this
    val handle = currentCoroutineContext()[Job]
        ?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { call.cancel() }
    try {
        return call.execute().use(block)
    } catch (error: IOException) {
        // An abort triggered by our own cancellation surfaces as IOException("Canceled").
        // Report it as cancellation so callers/parents don't treat it as a failure.
        currentCoroutineContext().ensureActive()
        throw error
    } finally {
        handle?.dispose()
    }
}
