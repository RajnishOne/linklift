package com.rjnsdev.linklift.app.extractor

import android.content.Context
import android.net.Uri
import android.webkit.URLUtil
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.rjnsdev.linklift.app.*
import com.rjnsdev.linklift.app.util.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale

class PythonMediaResolver(private val context: Context) {

    fun ensurePythonStarted() {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(context.applicationContext))
        }
    }

    fun invokePythonResolver(url: String): MediaPreview? {
        ensurePythonStarted()
        val python = Python.getInstance()
        val module = python.getModule("generic_media_resolver")
        val cookiePath = CookieHelper.getCookieFilePath(context)
        val payload = module.callAttr("resolve_url", url, cookiePath).toString()
        return buildPreviewFromPythonPayload(
            sourceUrl = url,
            payload = payload,
            defaultDescription = "Resolved with yt-dlp from a public media link",
        )
    }

    fun resolvePlaylist(rawUrl: String, limit: Int): LinkBatch? {
        if (!URLUtil.isNetworkUrl(rawUrl)) return null
        return runCatching {
            ensurePythonStarted()
            val python = Python.getInstance()
            val module = python.getModule("generic_media_resolver")
            val cookiePath = CookieHelper.getCookieFilePath(context)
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

    fun parseMediaFormats(array: JSONArray?): List<MediaFormat> {
        if (array == null) return emptyList()
        val formats = mutableListOf<MediaFormat>()
        for (i in 0 until array.length()) {
            val formatJson = array.optJSONObject(i) ?: continue
            val format = parseMediaFormatFromJson(formatJson) ?: continue
            formats += format
        }
        return formats
    }

    private fun parseMediaFormatFromJson(json: JSONObject): MediaFormat? {
        val mediaUrl = json.optString("url").takeIf { it.isNotBlank() } ?: return null
        val formatId = json.optString("format_id").ifBlank { "format_${System.currentTimeMillis()}" }
        val label = json.optString("format_note").ifBlank {
            json.optString("resolution").ifBlank { "Standard quality" }
        }
        val isAudioOnly = json.optBoolean("is_audio_only", false)
        val isVideoOnly = json.optBoolean("is_video_only", false)
        val isProgressive = json.optBoolean("is_progressive", !isVideoOnly && !isAudioOnly)
        val kind = if (isAudioOnly) MediaKind.Audio else MediaKind.Video
        val ext = json.optString("ext").ifBlank { if (isAudioOnly) "m4a" else "mp4" }
        val mimeType = json.optString("mime_type").ifBlank {
            if (isAudioOnly) "audio/$ext" else "video/$ext"
        }

        val mergeAudioObj = json.optJSONObject("merge_audio")
        val mergeAudio = mergeAudioObj?.let { parseMediaFormatFromJson(it) }

        val subtitleObj = json.optJSONObject("subtitle")
        val subtitleUrl = subtitleObj?.optString("url")?.takeIf { it.isNotBlank() }
        val subtitleExt = subtitleObj?.optString("ext")?.takeIf { it.isNotBlank() }

        return MediaFormat(
            formatId = formatId,
            label = label,
            mediaUrl = mediaUrl,
            mimeType = mimeType,
            kind = kind,
            ext = ext,
            height = json.optIntOrNull("height"),
            width = json.optIntOrNull("width"),
            fps = json.optIntOrNull("fps"),
            abr = json.optIntOrNull("abr"),
            tbr = json.optIntOrNull("tbr"),
            fileSizeBytes = json.optLongOrNull("filesize") ?: json.optLongOrNull("filesize_approx"),
            fileSizeApprox = json.has("filesize_approx") && !json.has("filesize"),
            isAudioOnly = isAudioOnly,
            isProgressive = isProgressive,
            isVideoOnly = isVideoOnly,
            vcodec = json.optString("vcodec").takeIf { it.isNotBlank() },
            acodec = json.optString("acodec").takeIf { it.isNotBlank() },
            httpHeaders = parseHttpHeaders(json.optJSONObject("http_headers")),
            mergeAudio = mergeAudio,
            subtitleUrl = subtitleUrl,
            subtitleExt = subtitleExt,
        )
    }

    private fun parseHttpHeaders(json: JSONObject?): Map<String, String> {
        if (json == null) return emptyMap()
        val headers = mutableMapOf<String, String>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = json.optString(key)
            if (value.isNotBlank()) {
                headers[key] = value
            }
        }
        return headers
    }

    private fun buildPlaylistBatchFromPayload(sourceUrl: String, payload: String): LinkBatch? {
        return runCatching {
            val json = JSONObject(payload)
            val entriesArray = json.optJSONArray("entries") ?: return null
            val entries = mutableListOf<LinkBatchEntry>()
            for (i in 0 until entriesArray.length()) {
                val item = entriesArray.optJSONObject(i) ?: continue
                val url = item.optString("url").takeIf { it.isNotBlank() } ?: continue
                val title = item.optString("title").ifBlank { "Item ${i + 1}" }
                val uploader = item.optString("uploader")
                val durationMs = item.optLongOrNull("duration_ms")
                entries += LinkBatchEntry(
                    sourceUrl = url,
                    title = title,
                    uploader = uploader,
                    host = normalizedHost(url),
                    durationMs = durationMs,
                )
            }
            if (entries.isEmpty()) return null

            val title = json.optString("title").ifBlank { "Playlist" }
            val uploader = json.optString("uploader")
            val totalCount = json.optInt("total_count", entries.size)
            val returnedCount = entries.size
            val isTruncated = returnedCount < totalCount

            LinkBatch(
                source = BatchSource.Playlist,
                sourceUrl = sourceUrl,
                label = "Playlist: $title",
                title = title,
                uploader = uploader,
                entries = entries,
                totalCount = totalCount,
                returnedCount = returnedCount,
                isTruncated = isTruncated,
            )
        }.getOrNull()
    }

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
