package com.rjnsdev.linklift.app.extractor

import com.rjnsdev.linklift.engine.model.*
import com.rjnsdev.linklift.engine.util.*

import android.net.Uri
import com.rjnsdev.linklift.engine.model.MediaKind
import com.rjnsdev.linklift.engine.util.fallbackMimeType
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URI
import java.util.Locale

/**
 * Extracts Instagram media URLs from page HTML / JSON (og: tags and embedded payloads).
 * Pure: no network, no Context, so it's unit-testable and portable to the future
 * engine-instagram module. Network fallbacks stay in [InstagramExtractor].
 */
internal object InstagramHtmlExtractor {

    /** Page title from og:title / twitter:title / <title>, minus site suffixes. */
    fun pageTitle(document: Document): String? = firstNonBlank(
        metaContent(document, "meta[property=og:title]"),
        metaContent(document, "meta[name=twitter:title]"),
        document.title(),
    )?.let { sanitizedPageTitle(it) }

    fun extract(
        pageUrl: String,
        html: String,
        pageTitle: String?,
    ): ExtractedPageMedia? = extract(pageUrl, html, Jsoup.parse(html, pageUrl), pageTitle)

    /** As above, reusing an already-parsed [document] of [html] (avoids re-parsing, #59). */
    fun extract(
        pageUrl: String,
        html: String,
        document: Document,
        pageTitle: String?,
    ): ExtractedPageMedia? {
        val normalizedHtml = normalizeEscapedHtml(html)

        val videoCandidate = firstNonBlank(
            metaContent(document, "meta[property=og:video:secure_url]"),
            metaContent(document, "meta[property=og:video:url]"),
            metaContent(document, "meta[property=og:video]"),
            metaContent(document, "meta[name=twitter:player:stream]"),
            matchFirst(normalizedHtml, VIDEO_URL_PATTERNS),
        )
        if (videoCandidate != null) {
            return buildExtractedPageMedia(
                pageUrl = pageUrl,
                rawMediaUrl = videoCandidate,
                mimeType = "video/*",
                kindHint = MediaKind.Video,
                title = pageTitle,
                description = description(pageUrl),
                platformLabel = "Instagram",
            )
        }

        val imageCandidate = firstNonBlank(
            metaContent(document, "meta[property=og:image:secure_url]"),
            metaContent(document, "meta[property=og:image]"),
            metaContent(document, "meta[name=twitter:image]"),
            matchFirst(normalizedHtml, IMAGE_URL_PATTERNS),
        )
        if (imageCandidate != null) {
            return buildExtractedPageMedia(
                pageUrl = pageUrl,
                rawMediaUrl = imageCandidate,
                mimeType = "image/*",
                kindHint = MediaKind.Image,
                title = pageTitle,
                description = description(pageUrl),
                platformLabel = "Instagram",
            )
        }

        return null
    }

    fun description(pageUrl: String): String {
        val lowered = pageUrl.lowercase(Locale.ROOT)
        return when {
            "/reel/" in lowered -> "From a public Instagram reel"
            "/reels/" in lowered -> "From a public Instagram reel"
            "/p/" in lowered -> "From a public Instagram post"
            else -> "From a public Instagram page"
        }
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
        document: Document,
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

    // Compiled once: several use DOT_MATCHES_ALL over megabyte-sized pages (#59).
    private val VIDEO_URL_PATTERNS = listOf(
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
    )

    private val IMAGE_URL_PATTERNS = listOf(
        Regex(""""display_url":"(https://[^"]+)"""", RegexOption.IGNORE_CASE),
        Regex(""""display_resources":\[\{"src":"(https://[^"]+)"""", RegexOption.IGNORE_CASE),
        Regex(""""image_versions2":\{"candidates":\[\{"url":"(https://[^"]+)"""", RegexOption.IGNORE_CASE),
        Regex("""https://scontent[^"'\\s<>()]+?\.(?:jpg|jpeg|png|webp)(?:\?[^"'\\s<>()]*)?""", RegexOption.IGNORE_CASE),
    )
}
