package com.rjnsdev.linklift.app.util

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout

/** Thrown when link resolution exceeds its overall deadline (#80). */
class ResolutionTimeoutException(timeoutMs: Long) : Exception(
    "This link took too long to analyze (over ${timeoutMs / 1000} s). " +
        "Check your connection and try again.",
)

/**
 * Detached on purpose: resolution blocks in calls that can't be interrupted (Chaquopy/yt-dlp,
 * DNS lookups). Run as a child of the caller, a stuck worker would keep the caller's scope from
 * completing, so neither the timeout nor Cancel could return. Detached, the caller stops waiting
 * immediately and the worker finishes (or hits its own socket timeouts) in the background.
 */
private val resolutionWorkers = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * Runs [block] and waits at most [timeoutMs] for it (#80). Cancelling the caller stops waiting
 * at once. Throws [ResolutionTimeoutException] on timeout; other exceptions propagate unchanged.
 */
internal suspend fun <T> withResolutionDeadline(timeoutMs: Long, block: suspend () -> T): T {
    val work = resolutionWorkers.async { block() }
    try {
        return withTimeout(timeoutMs) { work.await() }
    } catch (timeout: TimeoutCancellationException) {
        work.cancel()
        throw ResolutionTimeoutException(timeoutMs)
    } finally {
        // Caller cancelled (e.g. "Cancel analysis"): don't keep the result around.
        if (!work.isCompleted) work.cancel()
    }
}

/** Overall budget for analysing one link: covers yt-dlp's client fallbacks and retries. */
internal const val RESOLUTION_TIMEOUT_MS = 90_000L
