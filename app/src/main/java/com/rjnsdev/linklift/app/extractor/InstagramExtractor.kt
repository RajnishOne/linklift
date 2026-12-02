package com.rjnsdev.linklift.app.extractor

import com.rjnsdev.linklift.engine.model.*

import android.content.Context
import android.net.Uri
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.rjnsdev.linklift.app.*
import com.rjnsdev.linklift.app.util.*
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.util.concurrent.TimeUnit
import java.net.URI
import java.util.Locale

class InstagramExtractor(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val pythonMediaResolver: PythonMediaResolver,
) {
    private val instagramWebAppId = "936619743392459"
    private val instagramReelGraphQlDocId = "24368985919464652"
    private val linkLiftUserAgent = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    fun isInstagramHost(url: String): Boolean {
        val host = Uri.parse(url).host.orEmpty().lowercase(Locale.ROOT)
        return host.contains("instagram.com") || host == "instagr.am"
    }

    fun isInstagramReelUrl(pageUrl: String): Boolean {
        val lowered = pageUrl.lowercase(Locale.ROOT)
        return "instagram.com" in lowered && ("/reel/" in lowered || "/reels/" in lowered)
    }

    fun instagramShortcode(pageUrl: String): String? {
        val segments = Uri.parse(pageUrl).pathSegments
        val mediaIndex = segments.indexOfFirst {
            it.equals("reel", ignoreCase = true) ||
                it.equals("reels", ignoreCase = true) ||
                it.equals("p", ignoreCase = true)
        }
        if (mediaIndex == -1) return null
        return segments.getOrNull(mediaIndex + 1)?.takeIf { it.isNotBlank() }
    }

    fun instagramDescription(pageUrl: String): String = InstagramHtmlExtractor.description(pageUrl)

    fun inspectInstagramWithInstaloader(url: String): MediaPreview? {
        val shortcode = instagramShortcode(url) ?: return null
        return runCatching {
            pythonMediaResolver.ensurePythonStarted()
            val python = Python.getInstance()
            val module = python.getModule("instagram_resolver")
            val payload = module.callAttr("resolve_instagram_shortcode", shortcode).toString()
            pythonMediaResolver.buildPreviewFromPythonPayload(
                sourceUrl = url,
                payload = payload,
                defaultDescription = instagramDescription(url),
                hostLabelOverride = "Instagram",
            )
        }.getOrNull()
    }

    /** Bounded client for the reel fallbacks so a slow endpoint can't stall the chain (#59). */
    private val fallbackClient: OkHttpClient by lazy {
        okHttpClient.newBuilder().callTimeout(FALLBACK_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS).build()
    }

    /** Page title from og:title / twitter:title / <title>, minus site suffixes. */
    fun pageTitle(document: Document): String? = InstagramHtmlExtractor.pageTitle(document)

    fun extractInstagramMedia(pageUrl: String, html: String, pageTitle: String?): ExtractedPageMedia? =
        InstagramHtmlExtractor.extract(pageUrl, html, pageTitle)

    /** Reuses an already-parsed [document] of [html] (avoids re-parsing, #59). */
    fun extractInstagramMedia(pageUrl: String, html: String, document: Document, pageTitle: String?): ExtractedPageMedia? =
        InstagramHtmlExtractor.extract(pageUrl, html, document, pageTitle)

    /**
     * Tries the reel's embed / JSON / GraphQL endpoints, in order, for a video URL. Call it after
     * the reel page itself yielded no video; [pageTitle] comes from that already-parsed page.
     */
    suspend fun extractInstagramReelWithFallbacks(
        pageUrl: String,
        pageTitle: String?,
    ): ExtractedPageMedia? {
        val shortcode = instagramShortcode(pageUrl) ?: return null
        val fallbackUrls = listOf(
            "https://www.instagram.com/reel/$shortcode/embed",
            "https://www.instagram.com/reel/$shortcode/embed/captioned/",
            "https://www.instagram.com/reel/$shortcode/?__a=1&__d=dis",
            "https://www.instagram.com/reel/$shortcode/?__a=1&__d=www",
        )

        fallbackUrls.forEach { fallbackUrl ->
            val extracted = runCatching {
                val req = requestBuilder(fallbackUrl).header("Referer", pageUrl).build()
                fallbackClient.newCall(req).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val body = response.body?.string().orEmpty()
                    if (body.isBlank()) return@use null
                    extractInstagramMedia(
                        pageUrl = response.request.url.toString(),
                        html = body,
                        pageTitle = pageTitle,
                    )?.takeIf { it.kind == MediaKind.Video }
                }
            }.getOrNull()

            if (extracted != null) return extracted
        }

        extractInstagramReelViaGraphQl(pageUrl, shortcode, pageTitle)?.let { return it }

        return null
    }

    fun extractInstagramReelViaGraphQl(
        pageUrl: String,
        shortcode: String,
        pageTitle: String?,
    ): ExtractedPageMedia? {
        val body = FormBody.Builder()
            .add("variables", """{"shortcode":"$shortcode"}""")
            .add("doc_id", instagramReelGraphQlDocId)
            .build()

        val request = requestBuilder("https://www.instagram.com/graphql/query/")
            .header("Referer", pageUrl)
            .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            .post(body)
            .build()

        val responseBody = runCatching {
            fallbackClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                response.body?.string().orEmpty()
            }
        }.getOrNull().orEmpty()

        if (responseBody.isBlank()) return null

        return extractInstagramMedia(
            pageUrl = pageUrl,
            html = responseBody,
            pageTitle = pageTitle,
        )
    }

    suspend fun inspectInstagramLink(
        url: String,
        fallbackInspectMediaUrl: suspend (String) -> MediaPreview,
    ): MediaPreview {
        inspectInstagramWithInstaloader(url)?.let { return it }

        runCatching { fallbackInspectMediaUrl(url) }.getOrNull()?.let { return it }

        return runCatching { pythonMediaResolver.invokePythonResolver(url) }
            .getOrNull()
            ?: throw IllegalArgumentException(
                "Couldn't read this Instagram link. Try another public post or reel link."
            )
    }

    private fun requestBuilder(url: String): Request.Builder {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", linkLiftUserAgent)
            .header("Accept-Language", "en-US,en;q=0.9")
        if (isInstagramHost(url)) {
            builder
                .header("X-IG-App-ID", instagramWebAppId)
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Accept", "*/*")
        }
        return builder
    }

    companion object {
        /** Overall limit per fallback request (connect + headers + body); keeps the chain bounded. */
        private const val FALLBACK_CALL_TIMEOUT_SECONDS = 10L
    }
}
