package com.rjnsdev.linklift.app.extractor

/**
 * Runs [start] at most once, even when several threads ask at the same time, and makes every
 * caller wait until it has finished. Used for the embedded Python runtime: `Python.start()`
 * throws if called twice, and the background warm-up (#57) can race with the first analysis
 * of a link shared into a cold app.
 *
 * If [start] throws, nothing is recorded and the next caller retries.
 */
internal class StartOnce(
    private val isStarted: () -> Boolean,
    private val start: () -> Unit,
) {
    private val lock = Any()

    fun ensureStarted() {
        if (isStarted()) return
        synchronized(lock) {
            if (!isStarted()) start()
        }
    }
}
