package com.rjnsdev.linklift.app.extractor

import android.content.Context
import android.webkit.URLUtil
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.rjnsdev.linklift.app.*
import com.rjnsdev.linklift.app.util.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class YouTubeExtractor(
    private val context: Context,
) {
    fun ensurePythonStarted() {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(context))
        }
    }

    fun resolveWithPythonOrFallback(url: String, onFallback: suspend (String) -> MediaPreview): MediaPreview {
        val pythonHandled = isYtDlpSupportedHost(url)
        if (!pythonHandled) {
            // Caller fallback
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
            kind = previewFormat.kind,
            fileSizeBytes = primary.fileSizeBytes,
            durationMs = durationMs,
            resolution = resolution,
            fileName = fileName,
            formats = formats,
            thumbnailUrl = thumbnail,
            subtitleUrl = subtitleUrl,
            subtitleExt = subtitleExt,
        )
    }

    private fun parseMediaFormats(array: JSONArray?): List<MediaFormat> {
        if (array == null || array.length() == 0) return emptyList()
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
        val mimeType = json.optString("mime_type").ifBlank {
            if (json.optBoolean("is_audio_only", false)) "audio/mp4" else "video/mp4"
        }
        val isAudioOnly = json.optBoolean("is_audio_only", false)
        val isVideoOnly = json.optBoolean("is_video_only", false)
        val isProgressive = json.optBoolean("is_progressive", !isVideoOnly && !isAudioOnly)
        val kind = if (isAudioOnly) MediaKind.Audio else MediaKind.Video
        val ext = json.optString("ext").ifBlank { if (isAudioOnly) "m4a" else "mp4" }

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

    private fun buildPlaylistBatchFromPayload(rawUrl: String, payload: String): LinkBatch? {
        val json = JSONObject(payload)
        if (!json.optBoolean("is_playlist", false)) return null

        val rawEntries = json.optJSONArray("entries") ?: return null
        if (rawEntries.length() == 0) return null

        val entries = buildList {
            for (i in 0 until rawEntries.length()) {
                val obj = rawEntries.optJSONObject(i) ?: continue
                val rawEntryUrl = obj.optString("source_url").takeIf { it.isNotBlank() } ?: continue
                val entryUrl = normalizeBatchEntryUrl(rawEntryUrl)
                val title = obj.optString("title").takeIf { it.isNotBlank() } ?: shortenUrlForDisplay(entryUrl)
                val durationMs = obj.opt("duration_ms").let { value ->
                    when (value) {
                        is Number -> value.toLong().takeIf { it > 0L }
                        is String -> value.toLongOrNull()?.takeIf { it > 0L }
                        else -> null
                    }
                }
                val uploader = obj.optString("uploader").orEmpty()
                add(
                    LinkBatchEntry(
                        sourceUrl = entryUrl,
                        title = title,
                        uploader = uploader,
                        host = normalizedHost(entryUrl),
                        durationMs = durationMs,
                    )
                )
            }
        }
        if (entries.isEmpty()) return null

        val platformLabel = platformLabelFromResolver(json.optString("platform"))
        val totalCount = json.optInt("total_count", entries.size).coerceAtLeast(entries.size)
        val returnedCount = entries.size
        val truncated = json.optBoolean("truncated", totalCount > returnedCount)

        return LinkBatch(
            source = BatchSource.Playlist,
            sourceUrl = rawUrl,
            label = if (platformLabel.isBlank()) "Playlist" else "$platformLabel playlist",
            title = json.optString("title").ifBlank { "Playlist" },
            uploader = json.optString("uploader").orEmpty(),
            entries = entries,
            totalCount = totalCount,
            returnedCount = returnedCount,
            isTruncated = truncated,
        )
    }

    fun extractRemoteMetadata(url: String, kind: MediaKind): Pair<String?, Long?> {
        val formats = runCatching {
            ensurePythonStarted()
            val python = Python.getInstance()
            val module = python.getModule("generic_media_resolver")
            val cookiePath = CookieHelper.getCookieFilePath(context)
            val payload = module.callAttr("resolve_url", url, cookiePath).toString()
            val json = JSONObject(payload)
            val items = extractPreviewItemsFromPythonJson(url, json, "")
            items.firstOrNull()?.formats.orEmpty()
        }.getOrNull().orEmpty()

        val matching = formats.firstOrNull { it.mediaUrl == url }
            ?: formats.firstOrNull { it.isAudioOnly == (kind == MediaKind.Audio) }
            ?: formats.firstOrNull()

        return Pair(matching?.label, matching?.fileSizeBytes)
    }

    private fun formatExtension(url: String, mimeType: String, kind: MediaKind): String {
        val extFromUrl = url.substringBefore('?').substringAfterLast('.', "")
        if (extFromUrl.isNotBlank() && extFromUrl.length in 2..5) return extFromUrl
        return when (kind) {
            MediaKind.Video -> "mp4"
            MediaKind.Audio -> "m4a"
            MediaKind.Image -> "jpg"
            MediaKind.Unknown -> "bin"
        }
    }
}
