package com.rjnsdev.linklift.app.util

import com.rjnsdev.linklift.app.*

import android.net.Uri
import android.util.Patterns
import android.webkit.URLUtil
import java.net.URI
import java.util.Locale
import java.util.regex.Pattern

private val YT_DLP_EXACT_HOSTS = setOf(
    "youtu.be",
    "instagr.am",
)

private val YT_DLP_HOST_MARKERS = listOf(
    "youtube.com",
    "youtube-nocookie.com",
    "instagram.com",
)

private val FALLBACK_URL_PATTERN = Pattern.compile(
    """https?://[^\s<>"']+|www\.[^\s<>"']+""",
    Pattern.CASE_INSENSITIVE
)

private fun getUriHost(url: String): String {
    val jvmHost = runCatching { URI(url).host }.getOrNull()
    if (!jvmHost.isNullOrBlank()) return jvmHost
    return runCatching { Uri.parse(url).host }.getOrNull().orEmpty()
}

private fun getUriPath(url: String): String {
    val jvmPath = runCatching { URI(url).path }.getOrNull()
    if (!jvmPath.isNullOrBlank()) return jvmPath
    return runCatching { Uri.parse(url).path }.getOrNull().orEmpty()
}

private fun getUriQueryParam(url: String, key: String): String? {
    val jvmParam = runCatching {
        val query = URI(url).rawQuery.orEmpty()
        query.split("&")
            .map { it.split("=", limit = 2) }
            .firstOrNull { it.size == 2 && it[0] == key }
            ?.get(1)
    }.getOrNull()
    if (!jvmParam.isNullOrBlank()) return jvmParam
    return runCatching { Uri.parse(url).getQueryParameter(key) }.getOrNull()
}

private fun isHttpOrHttps(url: String): Boolean {
    val runAndroid = runCatching { URLUtil.isNetworkUrl(url) }.getOrNull()
    if (runAndroid != null) return runAndroid
    val lowered = url.lowercase(Locale.ROOT)
    return lowered.startsWith("http://") || lowered.startsWith("https://")
}

/** Hosts routed through yt-dlp (`generic_media_resolver`) instead of HTML scraping. */
internal fun isYtDlpSupportedHost(url: String): Boolean {
    val host = getUriHost(url).lowercase(Locale.ROOT).removePrefix("www.")
    if (host.isBlank()) return false
    if (host in YT_DLP_EXACT_HOSTS) return true
    return YT_DLP_HOST_MARKERS.any { marker ->
        host == marker || host.endsWith(".$marker") || host.contains(marker)
    }
}

internal fun extractFirstUrl(text: String): String? = extractAllUrls(text).firstOrNull()

internal fun extractAllUrls(text: String): List<String> {
    if (text.isBlank()) return emptyList()
    val pattern = runCatching { Patterns.WEB_URL }.getOrNull() ?: FALLBACK_URL_PATTERN
    val matcher = pattern.matcher(text)
    val seen = LinkedHashSet<String>()
    while (matcher.find()) {
        val candidate = matcher.group()
            ?.trim()
            ?.trimEnd('.', ',', ';', ':', ')', ']', '}', '!', '?', '"', '\'')
            ?: continue
        val normalized = if (isHttpOrHttps(candidate)) {
            candidate
        } else if (candidate.startsWith("//")) {
            "https:$candidate"
        } else if (candidate.contains(".") && !candidate.startsWith("http")) {
            "https://$candidate".takeIf { isHttpOrHttps(it) }
        } else {
            null
        } ?: continue
        seen += normalized
    }
    return seen.toList()
}

internal fun looksLikePlaylistUrl(rawUrl: String): Boolean {
    val host = getUriHost(rawUrl).lowercase(Locale.ROOT).removePrefix("www.")
    val path = getUriPath(rawUrl).lowercase(Locale.ROOT)
    val listParam = getUriQueryParam(rawUrl, "list")

    return when {
        host.endsWith("youtube.com") || host == "music.youtube.com" -> {
            path.startsWith("/playlist") ||
                path.startsWith("/channel/") ||
                path.startsWith("/c/") ||
                path.startsWith("/user/") ||
                path.startsWith("/@") ||
                (!listParam.isNullOrBlank() && (path.startsWith("/playlist") || path.startsWith("/watch")))
        }
        host == "youtu.be" -> !listParam.isNullOrBlank()
        else -> false
    }
}

internal fun isExplicitPlaylistUrl(rawUrl: String): Boolean {
    val host = getUriHost(rawUrl).lowercase(Locale.ROOT).removePrefix("www.")
    val path = getUriPath(rawUrl).lowercase(Locale.ROOT)
    return (host.endsWith("youtube.com") || host == "youtu.be") && path.startsWith("/playlist")
}

internal fun stripPlaylistQuery(rawUrl: String): String {
    return rawUrl
        .replace(Regex("""([?&])list=[^&]*&?""")) { mr -> if (mr.value.startsWith("?")) "?" else "&" }
        .replace(Regex("""([?&])index=[^&]*&?""")) { mr -> if (mr.value.startsWith("?")) "?" else "&" }
        .trimEnd('?', '&')
}

internal fun normalizeBatchEntryUrl(rawUrl: String): String {
    val trimmed = rawUrl.trim()
    if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
        return trimmed
    }
    if (trimmed.startsWith("/watch") || trimmed.startsWith("watch?")) {
        val rel = trimmed.removePrefix("/")
        return "https://www.youtube.com/$rel"
    }
    if (trimmed.startsWith("/live/") || trimmed.startsWith("live/")) {
        val rel = trimmed.removePrefix("/")
        return "https://www.youtube.com/$rel"
    }
    return "https://www.youtube.com/watch?v=$trimmed"
}

internal fun shouldRefreshUrlBeforeDownload(url: String): Boolean {
    return isInstagramUrl(url)
}

internal fun shouldDownloadWithMergeService(
    format: MediaFormat,
    sourceUrl: String,
    audioPref: AudioFormatPreference = AudioFormatPreference.Any,
): Boolean {
    if (format.requiresMerge) return true
    if (format.isAudioOnly && audioPref == AudioFormatPreference.Mp3 && !format.ext.equals("mp3", ignoreCase = true)) return true
    if (isYouTubeUrl(sourceUrl) || format.mediaUrl.contains("googlevideo.com")) return true
    val host = getUriHost(sourceUrl).lowercase(Locale.ROOT)
    return host.contains("youtube.com") || host == "youtu.be" || host.contains("youtu.be")
}

internal fun isYouTubeUrl(url: String): Boolean {
    val host = getUriHost(url).lowercase(Locale.ROOT).removePrefix("www.")
    return host == "youtube.com" || host.endsWith(".youtube.com") ||
           host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com") ||
           host == "youtu.be" || host.endsWith(".youtu.be")
}

internal fun isInstagramUrl(url: String): Boolean {
    val host = getUriHost(url).lowercase(Locale.ROOT).removePrefix("www.")
    return host == "instagram.com" || host.endsWith(".instagram.com") ||
           host == "instagr.am" || host.endsWith(".instagr.am")
}

internal fun isSupportedMediaUrl(url: String): Boolean {
    return isYouTubeUrl(url) || isInstagramUrl(url)
}

internal fun extractYouTubeVideoId(url: String): String? {
    val host = getUriHost(url).lowercase(Locale.ROOT).removePrefix("www.")
    if (host == "youtu.be" || host.endsWith(".youtu.be")) {
        return getUriPath(url).trimStart('/').takeIf { it.isNotBlank() }
    }
    if (host.contains("youtube.com")) {
        val vParam = getUriQueryParam(url, "v")
        if (!vParam.isNullOrBlank()) return vParam
        val path = getUriPath(url)
        if (path.startsWith("/shorts/")) {
            return path.removePrefix("/shorts/").substringBefore('/').substringBefore('?')
        }
        if (path.startsWith("/embed/")) {
            return path.removePrefix("/embed/").substringBefore('/').substringBefore('?')
        }
        if (path.startsWith("/live/")) {
            return path.removePrefix("/live/").substringBefore('/').substringBefore('?')
        }
    }
    return null
}

internal fun extractYouTubeThumbnailUrl(url: String): String? {
    val id = extractYouTubeVideoId(url) ?: return null
    return "https://i.ytimg.com/vi/$id/hqdefault.jpg"
}

internal fun buildGoogleVideoChunkUrl(url: String, rangeStart: Long, rangeEnd: Long, requestNumber: Int): String {
    val cleanBase = url
        .replace(Regex("""([?&])range=[^&]*&?""")) { mr -> if (mr.value.startsWith("?")) "?" else "&" }
        .replace(Regex("""([?&])rn=[^&]*&?""")) { mr -> if (mr.value.startsWith("?")) "?" else "&" }
        .trimEnd('?', '&')
    val delimiter = if (cleanBase.contains("?")) "&" else "?"
    return "$cleanBase${delimiter}range=$rangeStart-$rangeEnd&rn=$requestNumber"
}

internal fun isYouTubeAuthRequired(isYt: Boolean, hasCookies: Boolean, errMsg: String): Boolean {
    if (!isYt) return false
    if (!hasCookies) {
        return errMsg.contains("bot", ignoreCase = true) ||
            errMsg.contains("Sign in", ignoreCase = true) ||
            errMsg.contains("403") ||
            errMsg.contains("cookies", ignoreCase = true) ||
            errMsg.contains("reloaded", ignoreCase = true) ||
            errMsg.contains("Private", ignoreCase = true)
    }
    // If cookies are already present, only prompt if YouTube explicitly indicates sign-in/account failure
    return errMsg.contains("Sign in to confirm", ignoreCase = true) ||
        errMsg.contains("Sign in with", ignoreCase = true) ||
        (errMsg.contains("cookie", ignoreCase = true) && errMsg.contains("expired", ignoreCase = true))
}

internal fun fallbackMimeType(url: String, kind: MediaKind): String {
    val extension = android.webkit.MimeTypeMap.getFileExtensionFromUrl(url)
        ?.lowercase(Locale.ROOT)
        .orEmpty()
    val mappedMime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
    if (!mappedMime.isNullOrBlank()) {
        return mappedMime
    }

    return when (kind) {
        MediaKind.Video -> "video/mp4"
        MediaKind.Image -> "image/jpeg"
        MediaKind.Audio -> "audio/mpeg"
        MediaKind.Unknown -> "application/octet-stream"
    }
}

internal const val INSTAGRAM_WEB_APP_ID = "936619743392459"

internal fun shortenUrlForDisplay(url: String): String {
    val cleaned = url.removePrefix("https://").removePrefix("http://").removePrefix("www.")
    return if (cleaned.length > 80) cleaned.take(77) + "..." else cleaned
}

internal fun normalizedHost(url: String): String {
    val host = Uri.parse(url).host.orEmpty().lowercase(Locale.ROOT).removePrefix("www.")
    return if (host.contains("youtube") || host == "youtu.be") "Video Link" else host
}

internal fun platformLabel(host: String): String {
    return when {
        host.contains("youtube") || host == "youtu.be" || host == "Video Link" -> "Video Link"
        host.contains("instagram") || host == "instagr.am" -> "Instagram"
        host.contains("reddit") || host == "redd.it" -> "Reddit"
        host.contains("pinterest") || host.contains("pinimg") || host == "pin.it" -> "Pinterest"
        host.contains("twitch") -> "Twitch"
        host.contains("streamable") -> "Streamable"
        host.contains("imgur") -> "Imgur"
        host.contains("soundcloud") -> "SoundCloud"
        host.contains("dailymotion") || host == "dai.ly" -> "Dailymotion"
        host.contains("rumble") -> "Rumble"
        host.contains("drive.google") -> "Google Drive"
        host.isBlank() -> "Web page"
        else -> host.substringBefore(".").replaceFirstChar { char ->
            if (char.isLowerCase()) char.titlecase(Locale.ROOT) else char.toString()
        }
    }
}

internal fun platformLabelFromResolver(platform: String?): String {
    val normalized = platform.orEmpty().trim()
    if (normalized.isBlank()) return "Link"
    return when {
        normalized.contains("youtube", ignoreCase = true) -> "YouTube"
        normalized.contains("instagram", ignoreCase = true) -> "Instagram"
        else -> normalized.replaceFirstChar { char ->
            if (char.isLowerCase()) char.titlecase(Locale.ROOT) else char.toString()
        }
    }
}

internal fun sanitizedPageTitle(title: String?): String? {
    val cleaned = title
        ?.trim()
        ?.replace(Regex("""\s+[|\-–]\s+(Instagram|Reddit|Pinterest)$""", RegexOption.IGNORE_CASE), "")
        ?.replace(Regex("""\s+[|\-–]\s+Watch on Pinterest$""", RegexOption.IGNORE_CASE), "")
    return cleaned?.takeIf { it.isNotBlank() }
}

internal fun normalizeCandidateUrl(pageUrl: String, rawMediaUrl: String): String {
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


