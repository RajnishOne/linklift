package com.rjnsdev.linklift.app.extractor

import com.rjnsdev.linklift.engine.model.*
import com.rjnsdev.linklift.engine.util.*

import com.rjnsdev.linklift.engine.model.BatchSource
import com.rjnsdev.linklift.engine.model.LinkBatch
import com.rjnsdev.linklift.engine.model.LinkBatchEntry
import com.rjnsdev.linklift.engine.util.normalizeBatchEntryUrl
import com.rjnsdev.linklift.engine.util.shortenUrlForDisplay
import org.json.JSONObject
import java.net.URI
import java.util.Locale

/**
 * Parses the JSON emitted by `generic_media_resolver.resolve_playlist` (Python).
 *
 * Contract with the Python side (`_flat_entry_payload`): each entry carries its link in
 * `source_url`, plus `title`, `uploader` and `duration_ms`. The top level has `is_playlist`,
 * `title`, `uploader`, `platform`, `total_count` and `truncated`.
 * Returning null means "not a playlist" — callers then fall back to single-video analysis
 * (see #18), so only return null when there is genuinely nothing to list.
 */
internal object PythonPlaylistParser {

    fun parse(sourceUrl: String, payload: String): LinkBatch? {
        val json = JSONObject(payload)
        if (!json.optBoolean("is_playlist", false)) return null
        val rawEntries = json.optJSONArray("entries") ?: return null

        val entries = buildList {
            for (i in 0 until rawEntries.length()) {
                val obj = rawEntries.optJSONObject(i) ?: continue
                // `source_url` is what Python emits; `url` is accepted as a fallback.
                val rawEntryUrl = obj.optStringOrNull("source_url") ?: obj.optStringOrNull("url") ?: continue
                val entryUrl = normalizeBatchEntryUrl(rawEntryUrl)
                add(
                    LinkBatchEntry(
                        sourceUrl = entryUrl,
                        title = obj.optStringOrNull("title") ?: shortenUrlForDisplay(entryUrl),
                        uploader = obj.optStringOrNull("uploader").orEmpty(),
                        host = displayHost(entryUrl),
                        durationMs = positiveLong(obj.opt("duration_ms")),
                    )
                )
            }
        }
        if (entries.isEmpty()) return null

        val platform = platformLabel(json.optStringOrNull("platform"))
        val totalCount = json.optInt("total_count", entries.size).coerceAtLeast(entries.size)
        val returnedCount = entries.size

        return LinkBatch(
            source = BatchSource.Playlist,
            sourceUrl = sourceUrl,
            label = if (platform.isBlank()) "Playlist" else "$platform playlist",
            title = json.optStringOrNull("title") ?: "Playlist",
            uploader = json.optStringOrNull("uploader").orEmpty(),
            entries = entries,
            totalCount = totalCount,
            returnedCount = returnedCount,
            isTruncated = json.optBoolean("truncated", totalCount > returnedCount),
        )
    }

    /** Mirrors v2.27: YouTube hosts are shown with the neutral "Video Link" badge. */
    private fun displayHost(url: String): String {
        val host = runCatching { URI(url).host }.getOrNull().orEmpty()
            .lowercase(Locale.ROOT).removePrefix("www.")
        return if (host.contains("youtube") || host == "youtu.be") "Video Link" else host
    }

    /** yt-dlp reports playlist extractors as e.g. "YoutubeTab", so match by substring. */
    private fun platformLabel(raw: String?): String {
        val normalized = raw.orEmpty().trim()
        return when {
            normalized.isBlank() -> ""
            normalized.contains("youtube", ignoreCase = true) -> "YouTube"
            normalized.contains("instagram", ignoreCase = true) -> "Instagram"
            else -> normalized.replaceFirstChar { it.titlecase(Locale.ROOT) }
        }
    }

    private fun positiveLong(value: Any?): Long? = when (value) {
        is Number -> value.toLong().takeIf { it > 0L }
        is String -> value.toLongOrNull()?.takeIf { it > 0L }
        else -> null
    }

    private fun JSONObject.optStringOrNull(name: String): String? {
        if (!has(name) || isNull(name)) return null
        return optString(name).takeIf { it.isNotBlank() }
    }
}
