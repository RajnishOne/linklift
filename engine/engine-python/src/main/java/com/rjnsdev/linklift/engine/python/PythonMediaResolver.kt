package com.rjnsdev.linklift.engine.python

import com.rjnsdev.linklift.engine.model.*
import com.rjnsdev.linklift.engine.util.*

import android.content.Context
import android.net.Uri
import android.webkit.URLUtil
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale

class PythonMediaResolver(
    private val context: Context,
    private val cookies: CookieSource = CookieSource.None,
) {

    /** Thread-safe: the warm-up and the first analysis may call this concurrently (#57). */
    fun ensurePythonStarted() {
        pythonRuntime(context).ensureStarted()
    }

    /**
     * Starts Python and imports the resolver module (which loads yt-dlp) ahead of the first
     * analysis, so a link shared into the app doesn't pay that cold-start cost (#57).
     * Safe to call from any background thread; returns the time taken in milliseconds.
     */
    fun warmUp(): Long {
        val startedAt = android.os.SystemClock.elapsedRealtime()
        ensurePythonStarted()
        Python.getInstance().getModule("generic_media_resolver")
        return android.os.SystemClock.elapsedRealtime() - startedAt
    }

    companion object {
        @Volatile
        private var runtime: StartOnce? = null

        /** One process-wide initializer: Python itself is a process-wide singleton. */
        private fun pythonRuntime(context: Context): StartOnce =
            runtime ?: synchronized(this) {
                runtime ?: StartOnce(
                    isStarted = { Python.isStarted() },
                    start = { Python.start(AndroidPlatform(context.applicationContext)) },
                ).also { runtime = it }
            }
    }

    fun invokePythonResolver(url: String): MediaPreview? {
        ensurePythonStarted()
        val python = Python.getInstance()
        val module = python.getModule("generic_media_resolver")
        val cookiePath = cookies.cookieFilePath()
        val payload = module.callAttr("resolve_url", url, cookiePath).toString()
        return buildPreviewFromPythonPayload(
            sourceUrl = url,
            payload = payload,
            defaultDescription = "Resolved with yt-dlp from a public media link",
        )
    }

    /**
     * Resolves an Instagram post/reel by shortcode with Instaloader; returns the resolver's JSON
     * payload (see [buildPreviewFromPythonPayload]).
     */
    fun resolveInstagramShortcode(shortcode: String): String {
        ensurePythonStarted()
        return Python.getInstance().getModule("instagram_resolver")
            .callAttr("resolve_instagram_shortcode", shortcode).toString()
    }

    fun resolvePlaylist(rawUrl: String, limit: Int): LinkBatch? {
        if (!URLUtil.isNetworkUrl(rawUrl)) return null
        return runCatching {
            ensurePythonStarted()
            val python = Python.getInstance()
            val module = python.getModule("generic_media_resolver")
            val cookiePath = cookies.cookieFilePath()
            val payload = module.callAttr("resolve_playlist", rawUrl, cookiePath, limit).toString()
            buildPlaylistBatchFromPayload(rawUrl, payload)
        }.getOrNull()
    }

    fun buildPreviewFromPythonPayload(
        sourceUrl: String,
        payload: String,
        defaultDescription: String,
        hostLabelOverride: String? = null,
    ): MediaPreview? {
        val json = JSONObject(payload)
        val items = extractPreviewItemsFromPythonJson(
            sourceUrl = sourceUrl,
            json = json,
            defaultDescription = defaultDescription,
        )
        if (items.isEmpty()) return null

        val primary = items.first()
        val firstFormat = primary.formats.firstOrNull()
        val resolvedUrl = firstFormat?.mediaUrl ?: primary.resolvedUrl
        val mimeType = firstFormat?.mimeType ?: primary.mimeType
        val platformLabel = hostLabelOverride
            ?: platformLabelFromResolver(json.optString("platform"))
            ?: platformLabel(normalizedHost(sourceUrl))

        return MediaPreview(
            sourceUrl = sourceUrl,
            resolvedUrl = resolvedUrl,
            title = json.optString("title").ifBlank { primary.title },
            description = json.optString("description").ifBlank { primary.description },
            mimeType = mimeType,
            kind = primary.kind,
            host = platformLabel,
            fileSizeBytes = primary.fileSizeBytes,
            durationMs = primary.durationMs,
            resolution = primary.resolution,
            fileName = primary.fileName,
            isDirectLink = false,
            items = items,
        )
    }

    fun extractPreviewItemsFromPythonJson(
        sourceUrl: String,
        json: JSONObject,
        defaultDescription: String,
    ): List<PreviewMediaItem> {
        val platformLabel = platformLabelFromResolver(json.optString("platform"))
            ?: platformLabel(normalizedHost(sourceUrl))
        val fallbackTitle = json.optString("title").takeIf { it.isNotBlank() }
        val items = mutableListOf<PreviewMediaItem>()

        val rawItems = json.optJSONArray("items")
        if (rawItems != null && rawItems.length() > 0) {
            for (index in 0 until rawItems.length()) {
                val itemJson = rawItems.optJSONObject(index) ?: continue
                previewItemFromJson(
                    sourceUrl = sourceUrl,
                    platformLabel = platformLabel,
                    json = itemJson,
                    fallbackTitle = fallbackTitle?.let { "$it (Part ${index + 1})" },
                    fallbackDescription = defaultDescription,
                )?.let { items += it }
            }
        }

        if (items.isNotEmpty()) {
            return items
        }

        previewItemFromJson(
            sourceUrl = sourceUrl,
            platformLabel = platformLabel,
            json = json,
            fallbackTitle = fallbackTitle,
            fallbackDescription = json.optString("description").ifBlank { defaultDescription },
        )?.let { items += it }

        return items
    }

    private fun previewItemFromJson(
        sourceUrl: String,
        platformLabel: String,
        json: JSONObject,
        fallbackTitle: String?,
        fallbackDescription: String,
    ): PreviewMediaItem? {
        val parsedFormats = parseMediaFormats(json.optJSONArray("formats"))
        if (parsedFormats.isNotEmpty()) {
            return previewItemFromFormatsPayload(
                json = json,
                formats = parsedFormats,
                fallbackTitle = fallbackTitle,
                fallbackDescription = fallbackDescription,
            )
        }

        val kind = when (json.optString("kind").lowercase(Locale.ROOT)) {
            "video" -> MediaKind.Video
            "image" -> MediaKind.Image
            "audio" -> MediaKind.Audio
            else -> MediaKind.Unknown
        }

        val rawMediaUrl = json.optString("media_url")
        val mediaUrl = normalizeCandidateUrl(sourceUrl, rawMediaUrl)
        if (mediaUrl.isBlank()) return null

        val mimeType = json.optString("mime_type").ifBlank { null }
        val inferredKind = kind.takeIf { it != MediaKind.Unknown }
            ?: MediaKind.fromMimeType(mimeType, mediaUrl)
        if (inferredKind == MediaKind.Unknown) return null

        val finalMime = mimeType?.takeIf { it.isNotBlank() } ?: fallbackMimeType(mediaUrl, inferredKind)
        val title = json.optString("title").ifBlank { fallbackTitle } ?: "Media"
        val desc = json.optString("description").ifBlank { fallbackDescription }
        val fileName = buildSafeFileName(
            title = title,
            ext = formatExtension(mediaUrl, finalMime, inferredKind),
            fallbackUrl = mediaUrl,
            mimeType = finalMime,
        )

        return PreviewMediaItem(
            resolvedUrl = mediaUrl,
            title = title,
            description = desc,
            mimeType = finalMime,
            kind = inferredKind,
            fileSizeBytes = null,
            durationMs = null,
            resolution = null,
            fileName = fileName,
            formats = emptyList(),
        )
    }

    private fun previewItemFromFormatsPayload(
        json: JSONObject,
        formats: List<MediaFormat>,
        fallbackTitle: String?,
        fallbackDescription: String,
    ): PreviewMediaItem {
        val primary = formats.first()
        val previewFormat = formats.firstOrNull { !it.isAudioOnly } ?: primary
        val title = json.optString("title").ifBlank { fallbackTitle }?.takeIf { it.isNotBlank() }
            ?: primary.label
        val description = json.optString("description").ifBlank { fallbackDescription }
            ?: fallbackDescription
        val durationMs = json.opt("duration_ms").let { value ->
            when (value) {
                is Number -> value.toLong().takeIf { it > 0L }
                is String -> value.toLongOrNull()?.takeIf { it > 0L }
                else -> null
            }
        }
        val resolution = primary.width?.let { width ->
            primary.height?.let { height -> "${width}x$height" }
        } ?: primary.height?.let { "${it}p" }
        val sanitizedTitle = sanitizedPageTitle(title) ?: title
        val fileName = buildSafeFileName(
            title = sanitizedTitle,
            ext = previewFormat.ext,
            fallbackUrl = previewFormat.mediaUrl,
            mimeType = previewFormat.mimeType,
        )
        val thumbnail = json.optString("thumbnail").takeIf { it.isNotBlank() }
            ?: extractYouTubeThumbnailUrl(previewFormat.mediaUrl)
        val subtitleObj = json.optJSONObject("subtitle")
        val subtitleUrl = subtitleObj?.optString("url")?.takeIf { it.isNotBlank() }
        val subtitleExt = subtitleObj?.optString("ext")?.takeIf { it.isNotBlank() }
        return PreviewMediaItem(
            resolvedUrl = previewFormat.mediaUrl,
            title = sanitizedTitle,
            description = description,
            mimeType = previewFormat.mimeType,
            kind = MediaKind.Video,
            fileSizeBytes = previewFormat.fileSizeBytes,
            durationMs = durationMs,
            resolution = resolution,
            fileName = fileName,
            formats = formats,
            thumbnailUrl = thumbnail,
            subtitleUrl = subtitleUrl,
            subtitleExt = subtitleExt,
        )
    }

    fun parseMediaFormats(array: JSONArray?): List<MediaFormat> = PythonFormatParser.parseFormats(array)

    private fun buildPlaylistBatchFromPayload(sourceUrl: String, payload: String): LinkBatch? =
        PythonPlaylistParser.parse(sourceUrl, payload)

    fun platformLabelFromResolver(raw: String?): String? = when (raw?.lowercase(Locale.ROOT)) {
        "youtube" -> "YouTube"
        "instagram" -> "Instagram"
        else -> null
    }

    fun platformLabel(host: String): String = when {
        isYouTubeUrl("https://$host") -> "YouTube"
        isInstagramUrl("https://$host") -> "Instagram"
        else -> host.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
    }

    fun normalizedHost(rawUrl: String): String =
        runCatching { URI(rawUrl).host.orEmpty().lowercase(Locale.ROOT) }.getOrDefault("")

    private fun normalizeCandidateUrl(pageUrl: String, rawCandidate: String): String {
        if (rawCandidate.isBlank()) return ""
        return runCatching {
            val base = URI(pageUrl)
            base.resolve(rawCandidate.trim()).toString()
        }.getOrDefault(rawCandidate.trim())
    }

    private fun formatExtension(url: String, mimeType: String?, kind: MediaKind): String {
        val extension = runCatching {
            val path = URI(url).path ?: ""
            val dot = path.lastIndexOf('.')
            if (dot != -1) path.substring(dot + 1).lowercase(Locale.ROOT) else ""
        }.getOrDefault("")
        if (extension.isNotBlank() && extension.length in 2..5) return extension
        return when (kind) {
            MediaKind.Video -> if (mimeType?.contains("webm") == true) "webm" else "mp4"
            MediaKind.Audio -> if (mimeType?.contains("mpeg") == true) "mp3" else "m4a"
            MediaKind.Image -> if (mimeType?.contains("png") == true) "png" else "jpg"
            MediaKind.Unknown -> "bin"
        }
    }

    private fun fallbackMimeType(url: String, kind: MediaKind): String = when (kind) {
        MediaKind.Video -> if (url.contains(".webm", ignoreCase = true)) "video/webm" else "video/mp4"
        MediaKind.Audio -> if (url.contains(".mp3", ignoreCase = true)) "audio/mpeg" else "audio/mp4"
        MediaKind.Image -> if (url.contains(".png", ignoreCase = true)) "image/png" else "image/jpeg"
        MediaKind.Unknown -> "application/octet-stream"
    }

    private fun sanitizedPageTitle(rawTitle: String?): String? {
        if (rawTitle.isNullOrBlank()) return null
        return rawTitle
            .replace(Regex("""\s*[-|•]\s*(YouTube|Instagram|Reels?)\s*$""", RegexOption.IGNORE_CASE), "")
            .trim()
            .takeIf { it.isNotBlank() }
    }
}
