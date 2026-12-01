package com.rjnsdev.linklift.app.extractor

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

    fun instagramDescription(pageUrl: String): String {
        val lowered = pageUrl.lowercase(Locale.ROOT)
        return when {
            "/reel/" in lowered -> "From a public Instagram reel"
            "/reels/" in lowered -> "From a public Instagram reel"
            "/p/" in lowered -> "From a public Instagram post"
            else -> "From a public Instagram page"
        }
    }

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

    fun extractInstagramMedia(
        pageUrl: String,
        html: String,
        pageTitle: String?,
    ): ExtractedPageMedia? {
        val normalizedHtml = normalizeEscapedHtml(html)
        val document = Jsoup.parse(html, pageUrl)

        val videoCandidate = firstNonBlank(
            metaContent(document, "meta[property=og:video:secure_url]"),
            metaContent(document, "meta[property=og:video:url]"),
            metaContent(document, "meta[property=og:video]"),
            metaContent(document, "meta[name=twitter:player:stream]"),
            matchFirst(normalizedHtml, listOf(
                Regex(""""xdt_api__v1__media__shortcode__web_info":\{.*?"video_versions":\[\{.*?"url":"(https://[^"]+)"""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
                Regex(""""xdt_shortcode_media":\{.*?"video_versions":\[\{.*?"url":"(https://[^"]+)"""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
                Regex(""""video_versions":\[\{.*?"url":"(https://[^"]+)"""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
                Regex(""""browser_native_hd_url":"(https://[^"]+)"""", RegexOption.IGNORE_CASE),
                Regex(""""browser_native_sd_url":"(https://[^"]+)"""", RegexOption.IGNORE_CASE),
                Regex(""""playback_video_uri":"(https://[^"]+)"""", RegexOption.IGNORE_CASE),
                Regex(""""progressive_download_url":"(https://[^"]+)"""", RegexOption.IGNORE_CASE),
                Regex(""""video_url":"(https://[^"]+)"""", RegexOption.IGNORE_CASE),
                Regex(""""contentUrl":"(https://[^"]+)"""", RegexOption.IGNORE_CASE),
                Regex("""https://scontent[^"'\\s<>()]+?\.mp4(?:\?[^"'\\s<>()]*)?""", RegexOption.IGNORE_CASE),
            )),
        )
        if (videoCandidate != null) {
            return buildExtractedPageMedia(
                pageUrl = pageUrl,
                rawMediaUrl = videoCandidate,
                mimeType = "video/*",
                kindHint = MediaKind.Video,
                title = pageTitle,
                description = instagramDescription(pageUrl),
                platformLabel = "Instagram",
            )
        }

        val imageCandidate = firstNonBlank(
            metaContent(document, "meta[property=og:image:secure_url]"),
            metaContent(document, "meta[property=og:image]"),
            metaContent(document, "meta[name=twitter:image]"),
            matchFirst(normalizedHtml, listOf(
                Regex(""""display_url":"(https://[^"]+)"""", RegexOption.IGNORE_CASE),
                Regex(""""display_resources":\[\{"src":"(https://[^"]+)"""", RegexOption.IGNORE_CASE),
                Regex(""""image_versions2":\{"candidates":\[\{"url":"(https://[^"]+)"""", RegexOption.IGNORE_CASE),
                Regex("""https://scontent[^"'\\s<>()]+?\.(?:jpg|jpeg|png|webp)(?:\?[^"'\\s<>()]*)?""", RegexOption.IGNORE_CASE),
            )),
        )
        if (imageCandidate != null) {
            return buildExtractedPageMedia(
                pageUrl = pageUrl,
                rawMediaUrl = imageCandidate,
                mimeType = "image/*",
                kindHint = MediaKind.Image,
                title = pageTitle,
                description = instagramDescription(pageUrl),
                platformLabel = "Instagram",
            )
        }

        return null
    }

    suspend fun extractInstagramReelWithFallbacks(
        pageUrl: String,
        initialHtml: String,
    ): ExtractedPageMedia? {
        val pageTitle = instagramTitleFromHtml(pageUrl, initialHtml)

        extractInstagramMedia(pageUrl, initialHtml, pageTitle)
            ?.takeIf { it.kind == MediaKind.Video }
            ?.let { return it }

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
                okHttpClient.newCall(req).execute().use { response ->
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
            okHttpClient.newCall(request).execute().use { response ->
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

    private fun instagramTitleFromHtml(pageUrl: String, html: String): String? {
        val document = Jsoup.parse(html, pageUrl)
        return firstNonBlank(
            metaContent(document, "meta[property=og:title]"),
            metaContent(document, "meta[name=twitter:title]"),
            document.title(),
        )?.let { sanitizedPageTitle(it) }
    }

    private fun buildExtractedPageMedia(
        pageUrl: String,
        rawMediaUrl: String,
        mimeType: String?,
        kindHint: MediaKind,
        title: String?,
        description: String,
        platformLabel: String,
    ): ExtractedPageMedia? {
        val mediaUrl = normalizeCandidateUrl(pageUrl, rawMediaUrl)
        if (mediaUrl.isBlank()) return null

        val inferredKind = kindHint.takeIf { it != MediaKind.Unknown }
            ?: MediaKind.fromMimeType(mimeType, mediaUrl)
        if (inferredKind == MediaKind.Unknown) return null

        return ExtractedPageMedia(
            mediaUrl = mediaUrl,
            mimeType = mimeType?.takeIf { it.isNotBlank() } ?: fallbackMimeType(mediaUrl, inferredKind),
            kind = inferredKind,
            title = title,
            description = description,
            platformLabel = platformLabel,
        )
    }

    private fun metaContent(
        document: org.jsoup.nodes.Document,
        selector: String,
    ): String? {
        return document.selectFirst(selector)
            ?.attr("content")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    private fun firstNonBlank(vararg values: String?): String? {
        return values.firstOrNull { !it.isNullOrBlank() }?.trim()
    }

    private fun matchFirst(
        html: String,
        regexes: List<Regex>,
    ): String? {
        regexes.forEach { regex ->
            val match = regex.find(html) ?: return@forEach
            val value = match.groupValues.getOrNull(1)
                ?.takeIf { it.isNotBlank() }
                ?: match.value
            return value
        }
        return null
    }

    private fun normalizeEscapedHtml(html: String): String {
        return html
            .replace("\\u002F", "/")
            .replace("\\u002f", "/")
            .replace("\\/", "/")
            .replace("\\u003A", ":")
            .replace("\\u003a", ":")
            .replace("\\u0026", "&")
            .replace("\\u0026amp;", "&")
            .replace("&amp;", "&")
    }

    private fun normalizeCandidateUrl(
        pageUrl: String,
        rawMediaUrl: String,
    ): String {
        var cleaned = rawMediaUrl
            .trim()
            .trim('"', '\'')
            .replace("\\u002F", "/")
            .replace("\\u002f", "/")
            .replace("\\/", "/")
            .replace("\\u003A", ":")
            .replace("\\u003a", ":")
            .replace("\\u0026", "&")
            .replace("\\u0026amp;", "&")
            .replace("&amp;", "&")

        if (cleaned.startsWith("//")) {
            cleaned = "${Uri.parse(pageUrl).scheme ?: "https"}:$cleaned"
        }

        return runCatching { URI(pageUrl).resolve(cleaned).toString() }
            .getOrDefault(cleaned)
    }

    private fun sanitizedPageTitle(title: String?): String? {
        val cleaned = title
            ?.trim()
            ?.replace(Regex("""\s+[|\-–]\s+(Instagram|Reddit|Pinterest)$""", RegexOption.IGNORE_CASE), "")
            ?.replace(Regex("""\s+[|\-–]\s+Watch on Pinterest$""", RegexOption.IGNORE_CASE), "")
        return cleaned?.takeIf { it.isNotBlank() }
    }
}
