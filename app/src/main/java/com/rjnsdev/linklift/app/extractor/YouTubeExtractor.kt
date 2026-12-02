package com.rjnsdev.linklift.app.extractor

import com.rjnsdev.linklift.engine.model.*
import com.rjnsdev.linklift.engine.util.*

import android.content.Context
import com.rjnsdev.linklift.app.*
import com.rjnsdev.linklift.app.util.*

class YouTubeExtractor(
    private val context: Context,
    private val pythonMediaResolver: PythonMediaResolver = PythonMediaResolver(context),
) {
    fun ensurePythonStarted() {
        pythonMediaResolver.ensurePythonStarted()
    }

    /** Resolves [url] with yt-dlp. Callers must route non-yt-dlp hosts elsewhere first. */
    fun resolveWithPython(url: String): MediaPreview {
        if (!isYtDlpSupportedHost(url)) {
            throw UnsupportedOperationException("Not a python-handled URL")
        }

        return runCatching { invokePythonResolver(url) }
            .getOrElse { error ->
                val message = error.message?.takeIf { it.isNotBlank() }
                    ?: "yt-dlp couldn't read this link."
                throw IllegalArgumentException(ytDlpFailureMessage(url, message))
            }
            ?: throw IllegalArgumentException(
                "yt-dlp returned no playable streams for this link. The video may be private, age-restricted, or region-locked."
            )
    }

    fun invokePythonResolver(url: String): MediaPreview? {
        return pythonMediaResolver.invokePythonResolver(url)
    }

    fun resolvePlaylist(rawUrl: String, limit: Int): LinkBatch? {
        return pythonMediaResolver.resolvePlaylist(rawUrl, limit)
    }

    fun ytDlpFailureMessage(url: String, message: String): String {
        var text = message.trim()
        for (prefix in listOf("java.lang.IllegalArgumentException:", "IllegalArgumentException:", "ValueError:", "Exception:")) {
            if (text.startsWith(prefix, ignoreCase = true)) {
                text = text.substring(prefix.length).trim()
            }
        }
        val cleaned = text.trimEnd('.').take(160)
        val isYt = isYouTubeUrl(url)
        val hasCookies = CookieHelper.hasValidCookies(context)
        if (isYt && !hasCookies && (
            cleaned.contains("bot", ignoreCase = true) ||
            cleaned.contains("Sign in", ignoreCase = true) ||
            cleaned.contains("Forbidden", ignoreCase = true) ||
            cleaned.contains("403", ignoreCase = true) ||
            cleaned.contains("reloaded", ignoreCase = true) ||
            cleaned.contains("format is not available", ignoreCase = true)
        )) {
            return "YouTube bot protection blocked extraction. Sign in or import cookies in Settings to download."
        }
        return "This link could not be processed: $cleaned. Try another link or update the app."
    }
}
