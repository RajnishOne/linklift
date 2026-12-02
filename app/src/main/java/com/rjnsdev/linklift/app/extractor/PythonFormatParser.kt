package com.rjnsdev.linklift.app.extractor

import com.rjnsdev.linklift.engine.model.*
import com.rjnsdev.linklift.engine.util.*

import com.rjnsdev.linklift.engine.model.MediaFormat
import com.rjnsdev.linklift.engine.model.MediaKind
import com.rjnsdev.linklift.engine.util.optIntOrNull
import com.rjnsdev.linklift.engine.util.optLongOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Parses the `formats` array emitted by `generic_media_resolver._format_payload` (Python).
 *
 * Contract with the Python side: each format carries its stream address in `media_url`
 * (not yt-dlp's raw `url`), a display `label`, and a `kind` of "video" / "audio" / "image".
 * Keep this in sync with `_format_payload` — if the URL key doesn't match, every format is
 * dropped and the preview silently falls back to the single progressive stream.
 */
internal object PythonFormatParser {

    fun parseFormats(array: JSONArray?): List<MediaFormat> {
        if (array == null) return emptyList()
        val formats = mutableListOf<MediaFormat>()
        for (i in 0 until array.length()) {
            val formatJson = array.optJSONObject(i) ?: continue
            formats += parseFormat(formatJson, fallbackIndex = i) ?: continue
        }
        return formats
    }

    fun parseFormat(json: JSONObject, fallbackIndex: Int = -1): MediaFormat? {
        // `media_url` is what the Python resolver emits; `url` is accepted as a fallback.
        val mediaUrl = json.optStringOrNull("media_url") ?: json.optStringOrNull("url") ?: return null

        val isAudioOnlyFlag = json.optBoolean("is_audio_only", false)
        val kind = when (json.optStringOrNull("kind")?.lowercase(Locale.ROOT)) {
            "audio" -> MediaKind.Audio
            "image" -> MediaKind.Image
            "video" -> MediaKind.Video
            else -> if (isAudioOnlyFlag) MediaKind.Audio else MediaKind.Video
        }
        val isAudioOnly = json.optBoolean("is_audio_only", kind == MediaKind.Audio)
        val isVideoOnly = json.optBoolean("is_video_only", false)
        val isProgressive = json.optBoolean("is_progressive", !isVideoOnly && !isAudioOnly)
        val ext = json.optStringOrNull("ext") ?: if (isAudioOnly) "m4a" else "mp4"
        val mimeType = json.optStringOrNull("mime_type") ?: if (isAudioOnly) "audio/$ext" else "video/$ext"

        val formatId = json.optStringOrNull("format_id")
            ?: if (fallbackIndex >= 0) "fmt_$fallbackIndex" else "fmt_pair"
        val label = json.optStringOrNull("label")
            ?: json.optStringOrNull("format_note")
            ?: json.optStringOrNull("resolution")
            ?: if (isAudioOnly) "Audio ${ext.uppercase(Locale.ROOT)}" else "Video"

        val exactSize = json.optLongOrNull("filesize")
        val approxSize = json.optLongOrNull("filesize_approx")

        val subtitleObj = json.optJSONObject("subtitle")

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
            fileSizeBytes = exactSize ?: approxSize,
            fileSizeApprox = exactSize == null && approxSize != null,
            isAudioOnly = isAudioOnly,
            isProgressive = isProgressive,
            isVideoOnly = isVideoOnly,
            vcodec = json.optStringOrNull("vcodec"),
            acodec = json.optStringOrNull("acodec"),
            httpHeaders = parseHttpHeaders(json.optJSONObject("http_headers")),
            mergeAudio = json.optJSONObject("merge_audio")?.let { parseFormat(it) },
            subtitleUrl = subtitleObj?.optStringOrNull("url"),
            subtitleExt = subtitleObj?.optStringOrNull("ext"),
        )
    }

    private fun parseHttpHeaders(json: JSONObject?): Map<String, String> {
        if (json == null) return emptyMap()
        val headers = mutableMapOf<String, String>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            json.optStringOrNull(key)?.let { headers[key] = it }
        }
        return headers
    }

    /** Like [JSONObject.optString] but treats missing, JSON `null` and blank values as null. */
    private fun JSONObject.optStringOrNull(name: String): String? {
        if (!has(name) || isNull(name)) return null
        return optString(name).takeIf { it.isNotBlank() }
    }
}
