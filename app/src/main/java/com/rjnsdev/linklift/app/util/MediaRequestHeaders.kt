package com.rjnsdev.linklift.app.util

import com.rjnsdev.linklift.app.linkLiftUserAgent
import java.util.Locale

/**
 * Single source of truth for which extractor-provided HTTP headers are forwarded when fetching
 * media (downloads, chunked GoogleVideo requests, in-app preview). Previously duplicated in four
 * places with slightly different lists (#64).
 */
internal object MediaRequestHeaders {

    /**
     * Browser-fingerprint headers that make the GoogleVideo CDN reject range requests with 403
     * (#8, #13). The User-Agent is set separately by callers via [userAgent].
     */
    private val GOOGLEVIDEO_STRIPPED = setOf(
        "accept",
        "sec-fetch-mode",
        "sec-fetch-user",
        "sec-fetch-site",
        "sec-fetch-dest",
    )

    fun isGoogleVideo(url: String?): Boolean = url?.contains("googlevideo.com") == true

    /** The extractor's User-Agent if it supplied one, otherwise the app default. */
    fun userAgent(headers: Map<String, String>): String =
        headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
            ?: linkLiftUserAgent

    /**
     * Headers to forward for [url]. Always excludes `User-Agent` (callers set exactly one, from
     * [userAgent]) and `Range` (owned by the downloader / player). For GoogleVideo URLs the
     * browser-fingerprint headers are stripped as well.
     */
    fun forwardable(url: String?, headers: Map<String, String>): Map<String, String> =
        forwardable(headers, googleVideo = isGoogleVideo(url))

    /** As [forwardable], for callers that already know whether the request targets GoogleVideo. */
    fun forwardable(headers: Map<String, String>, googleVideo: Boolean): Map<String, String> {
        return headers.filterKeys { name ->
            val key = name.lowercase(Locale.ROOT)
            key != "user-agent" && key != "range" && !(googleVideo && key in GOOGLEVIDEO_STRIPPED)
        }
    }
}
