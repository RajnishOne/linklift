package com.rjnsdev.linklift.app.data

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import com.rjnsdev.linklift.app.linkLiftUserAgent
import com.rjnsdev.linklift.app.util.LinkLiftCookieSource
import com.rjnsdev.linklift.engine.instagram.InstagramExtractor
import com.rjnsdev.linklift.engine.model.*
import com.rjnsdev.linklift.engine.python.PythonInstagramResolver
import com.rjnsdev.linklift.engine.python.PythonMediaResolver
import com.rjnsdev.linklift.engine.python.YouTubeExtractor
import com.rjnsdev.linklift.engine.util.*
import okhttp3.Request
import org.jsoup.Jsoup
import java.util.Locale

private const val INSTAGRAM_WEB_APP_ID = "936619743392459"

/**
 * Link analysis (#65): wraps the YouTube, Instagram and Python extractors plus the direct-link
 * and HTML-page inspection. Every resolution goes through an overall deadline (#80).
 */
class AnalysisRepository(context: Context) {
    private val appContext = context.applicationContext
    private val okHttpClient = HttpClients.shared
    private val cookieSource = LinkLiftCookieSource(appContext)
    private val pythonMediaResolver = PythonMediaResolver(appContext, cookieSource)
    private val youTubeExtractor = YouTubeExtractor(pythonMediaResolver, cookieSource)
    private val instagramExtractor = InstagramExtractor(okHttpClient, PythonInstagramResolver(pythonMediaResolver))

    /** Starts the Python/yt-dlp runtime; returns how long it took in ms (#57). */
    fun warmUp(): Long = pythonMediaResolver.warmUp()

    /** Resolves a single media link: Instagram first-party extraction, otherwise yt-dlp or direct inspection. */
    suspend fun resolve(url: String): MediaPreview =
        if (isInstagramHost(url)) inspectInstagramLink(url) else resolveWithPythonOrFallback(url)

    suspend fun resolvePlaylist(rawUrl: String, limit: Int): LinkBatch? {
        return withResolutionDeadline(RESOLUTION_TIMEOUT_MS) { youTubeExtractor.resolvePlaylist(rawUrl, limit) }
    }

    private suspend fun inspectMediaUrl(url: String): MediaPreview {
        require(URLUtil.isNetworkUrl(url)) {
            "Paste a valid link to continue."
        }

        val response = fetchHeaders(url)
        response.use { result ->
            val finalUrl = result.request.url.toString()
            val mimeType = result.header("Content-Type")?.substringBefore(";").orEmpty()
            val kind = MediaKind.fromMimeType(mimeType, finalUrl)

            if (kind != MediaKind.Unknown) {
                val sizeFromHeader = result.header("Content-Length")?.toLongOrNull()
                    ?.takeIf { it > 0L }
                return buildMediaPreview(
                    sourceUrl = url,
                    resolvedUrl = finalUrl,
                    mimeType = mimeType,
                    fileSizeBytes = sizeFromHeader,
                    explicitKind = kind,
                    hostLabel = normalizedHost(finalUrl).ifBlank { "Direct source" },
                    isDirectLink = true,
                )
            }

            if (isLikelyHtml(mimeType, finalUrl)) {
                return inspectHtmlPage(sourceUrl = url, pageUrl = finalUrl)
            }

            throw IllegalArgumentException(
                "This link isn't supported yet. Try a direct file link or a public post link."
            )
        }
    }

    // All link resolution goes through an overall deadline (#80): its blocking parts (yt-dlp,
    // DNS) can't be interrupted, so without one an analysis could spin for minutes.
    suspend fun inspectInstagramLink(url: String): MediaPreview =
        withResolutionDeadline(RESOLUTION_TIMEOUT_MS) {
            instagramExtractor.inspectInstagramLink(url) { inspectMediaUrl(it) }
        }

    suspend fun resolveWithPythonOrFallback(url: String): MediaPreview =
        withResolutionDeadline(RESOLUTION_TIMEOUT_MS) {
            if (shouldTryPythonResolver(url)) youTubeExtractor.resolveWithPython(url) else inspectMediaUrl(url)
        }

    private suspend fun inspectHtmlPage(
        sourceUrl: String,
        pageUrl: String,
    ): MediaPreview {
        val pageResponse = fetchPage(pageUrl)
        pageResponse.use { response ->
            require(response.isSuccessful) {
                "Couldn't open this page."
            }

            val finalPageUrl = response.request.url.toString()
            val html = response.body?.string().orEmpty()
            require(html.isNotBlank()) {
                "This page returned empty content."
            }

            // Parse the page once and reuse it for the title and every extraction step (#59).
            val document = Jsoup.parse(html, finalPageUrl)
            val pageTitle = instagramExtractor.pageTitle(document)
            val initialExtracted = if (instagramExtractor.isInstagramHost(finalPageUrl)) {
                instagramExtractor.extractInstagramMedia(finalPageUrl, html, document, pageTitle)
            } else {
                null
            }
            val extracted = if (instagramExtractor.isInstagramReelUrl(finalPageUrl) && initialExtracted?.kind != MediaKind.Video) {
                // Reels: only a video counts. A thumbnail-only page errors out below (#78).
                instagramExtractor.extractInstagramReelWithFallbacks(finalPageUrl, pageTitle)
            } else {
                initialExtracted
            }
                ?: throw IllegalArgumentException(
                    "This link isn't supported yet. Try a direct file link or a public post link from a supported app."
                )

            val mediaResponse = fetchHeaders(extracted.mediaUrl)
            mediaResponse.use { mediaResult ->
                val finalMediaUrl = mediaResult.request.url.toString()
                val mediaMimeType = mediaResult.header("Content-Type")?.substringBefore(";")
                    .orEmpty()
                    .ifBlank { extracted.mimeType.orEmpty() }
                val sizeFromHeader = mediaResult.header("Content-Length")?.toLongOrNull()
                    ?.takeIf { it > 0L }

                return buildMediaPreview(
                    sourceUrl = sourceUrl,
                    resolvedUrl = finalMediaUrl,
                    mimeType = mediaMimeType,
                    fileSizeBytes = sizeFromHeader,
                    explicitKind = extracted.kind,
                    titleHint = extracted.title,
                    descriptionHint = extracted.description,
                    hostLabel = extracted.platformLabel.orEmpty(),
                    isDirectLink = false,
                )
            }
        }
    }

    private fun buildMediaPreviewFromItems(
        sourceUrl: String,
        hostLabel: String,
        isDirectLink: Boolean,
        items: List<PreviewMediaItem>,
        titleHint: String? = null,
        descriptionHint: String? = null,
    ): MediaPreview {
        require(items.isNotEmpty()) { "At least one media item is required." }
        val primaryItem = items.first()
        val previewTitle = sanitizedPageTitle(firstNonBlank(titleHint, primaryItem.title)) ?: primaryItem.title
        val previewDescription = descriptionHint
            ?: if (items.size > 1) {
                "${primaryItem.description} • ${items.size} items found"
            } else {
                primaryItem.description
            }

        return MediaPreview(
            sourceUrl = sourceUrl,
            resolvedUrl = primaryItem.resolvedUrl,
            title = previewTitle,
            description = previewDescription,
            mimeType = primaryItem.mimeType,
            kind = primaryItem.kind,
            host = hostLabel,
            fileSizeBytes = primaryItem.fileSizeBytes,
            durationMs = primaryItem.durationMs,
            resolution = primaryItem.resolution,
            fileName = primaryItem.fileName,
            isDirectLink = isDirectLink,
            items = items,
            thumbnailUrl = primaryItem.thumbnailUrl,
        )
    }

    private fun buildMediaPreview(
        sourceUrl: String,
        resolvedUrl: String,
        mimeType: String,
        fileSizeBytes: Long?,
        explicitKind: MediaKind,
        hostLabel: String,
        isDirectLink: Boolean,
        titleHint: String? = null,
        descriptionHint: String? = null,
    ): MediaPreview {
        val kind = explicitKind.takeIf { it != MediaKind.Unknown }
            ?: MediaKind.fromMimeType(mimeType, resolvedUrl)
        require(kind != MediaKind.Unknown) {
            "Unable to determine the media type for this source."
        }

        val safeMimeType = mimeType.ifBlank { fallbackMimeType(resolvedUrl, kind) }
        val sourceLabel = hostLabel.ifBlank { normalizedHost(sourceUrl).ifBlank { "Web source" } }
        val item = createPreviewMediaItem(
            resolvedUrl = resolvedUrl,
            mimeType = safeMimeType,
            explicitKind = kind,
            fileSizeBytes = fileSizeBytes,
            titleHint = titleHint,
            descriptionHint = descriptionHint,
            sourceLabel = sourceLabel,
            isDirectLink = isDirectLink,
            thumbnailUrlHint = extractYouTubeThumbnailUrl(sourceUrl),
        )

        return buildMediaPreviewFromItems(
            sourceUrl = sourceUrl,
            hostLabel = sourceLabel,
            isDirectLink = isDirectLink,
            items = listOf(item),
            titleHint = item.title,
            descriptionHint = item.description,
        )
    }

    private fun createPreviewMediaItem(
        resolvedUrl: String,
        mimeType: String,
        explicitKind: MediaKind,
        fileSizeBytes: Long?,
        titleHint: String?,
        descriptionHint: String?,
        sourceLabel: String,
        isDirectLink: Boolean,
        thumbnailUrlHint: String? = null,
    ): PreviewMediaItem {
        val kind = explicitKind.takeIf { it != MediaKind.Unknown }
            ?: MediaKind.fromMimeType(mimeType, resolvedUrl)
        val metadata = extractRemoteMetadata(resolvedUrl, kind)
        val candidateTitle = firstNonBlank(titleHint, metadata.title)
        val finalTitle = sanitizedPageTitle(candidateTitle) ?: candidateTitle ?: "Media download"
        val ext = when (kind) {
            MediaKind.Video -> "mp4"
            MediaKind.Audio -> "m4a"
            MediaKind.Image -> "jpg"
            else -> "mp4"
        }
        val fileName = buildSafeFileName(
            title = finalTitle,
            ext = ext,
            fallbackUrl = resolvedUrl,
            mimeType = mimeType,
        )
        val description = descriptionHint ?: when (kind) {
            MediaKind.Video -> if (isDirectLink) {
                "Ready to download this direct video file"
            } else {
                "Ready to download from $sourceLabel"
            }
            MediaKind.Audio -> if (isDirectLink) {
                "Ready to download this direct audio file"
            } else {
                "Ready to download from $sourceLabel"
            }
            MediaKind.Image -> if (isDirectLink) {
                "Ready to download this direct image file"
            } else {
                "Ready to download from $sourceLabel"
            }
            MediaKind.Unknown -> "Ready to download"
        }

        return PreviewMediaItem(
            resolvedUrl = resolvedUrl,
            title = finalTitle,
            description = description,
            mimeType = mimeType,
            kind = kind,
            fileSizeBytes = metadata.fileSizeBytes ?: fileSizeBytes,
            durationMs = metadata.durationMs,
            resolution = metadata.resolution,
            fileName = fileName,
            thumbnailUrl = thumbnailUrlHint ?: extractYouTubeThumbnailUrl(resolvedUrl),
        )
    }

    private fun requestBuilder(url: String): Request.Builder {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", linkLiftUserAgent)
            .header("Accept-Language", "en-US,en;q=0.9")
        if (isInstagramHost(url)) {
            builder
                .header("X-IG-App-ID", INSTAGRAM_WEB_APP_ID)
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Accept", "*/*")
        }
        return builder
    }

    private fun fetchHeaders(url: String): okhttp3.Response {
        val headRequest = requestBuilder(url).head().build()
        val headResponse = okHttpClient.newCall(headRequest).execute()
        val headMime = headResponse.header("Content-Type").orEmpty()
        if (headResponse.isSuccessful && !headMime.contains("text/html", ignoreCase = true)) {
            return headResponse
        }

        headResponse.close()
        val getRequest = requestBuilder(url)
            .get()
            .header("Range", "bytes=0-1")
            .build()
        return okHttpClient.newCall(getRequest).execute()
    }

    private fun fetchPage(
        url: String,
        referer: String? = null,
    ): okhttp3.Response {
        val requestBuilder = requestBuilder(url)
        referer?.takeIf { it.isNotBlank() }?.let { requestBuilder.header("Referer", it) }
        val request = requestBuilder.get().build()
        return okHttpClient.newCall(request).execute()
    }

    private fun fallbackMimeType(url: String, kind: MediaKind): String {
        val extension = MimeTypeMap.getFileExtensionFromUrl(url).lowercase(Locale.ROOT)
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: when (kind) {
                MediaKind.Video -> "video/*"
                MediaKind.Audio -> "audio/*"
                MediaKind.Image -> "image/*"
                MediaKind.Unknown -> "application/octet-stream"
            }
    }

    private fun firstNonBlank(vararg values: String?): String? {
        return values.firstOrNull { !it.isNullOrBlank() }?.trim()
    }

    private fun sanitizedPageTitle(title: String?): String? {
        val cleaned = title
            ?.trim()
            ?.replace(Regex("""\s+[|\-–]\s+(Instagram|Reddit|Pinterest)$""", RegexOption.IGNORE_CASE), "")
            ?.replace(Regex("""\s+[|\-–]\s+Watch on Pinterest$""", RegexOption.IGNORE_CASE), "")
        return cleaned?.takeIf { it.isNotBlank() }
    }

    fun isInstagramHost(url: String): Boolean = instagramExtractor.isInstagramHost(url)

    private fun shouldTryPythonResolver(url: String): Boolean = isYtDlpSupportedHost(url)

    private fun isLikelyHtml(
        mimeType: String,
        url: String,
    ): Boolean {
        return mimeType.isBlank() ||
            mimeType.contains("text/html", ignoreCase = true) ||
            (mimeType.contains("application/xhtml+xml", ignoreCase = true) && !url.endsWith(".xhtml"))
    }

    private fun extractRemoteMetadata(url: String, kind: MediaKind): RemoteMetadata {
        return when (kind) {
            MediaKind.Image -> RemoteMetadata()
            MediaKind.Audio,
            MediaKind.Video,
            -> runCatching {
                val retriever = android.media.MediaMetadataRetriever()
                try {
                    retriever.setDataSource(url, emptyMap())
                    val title = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE)
                    val durationMs = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull()
                    val width = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        ?.toIntOrNull()
                    val height = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        ?.toIntOrNull()
                    RemoteMetadata(
                        title = title,
                        durationMs = durationMs,
                        resolution = if (width != null && height != null) "${width}x$height" else null,
                    )
                } finally {
                    // Always free the native retriever, even when setDataSource/extract throws.
                    runCatching { retriever.release() }
                }
            }.getOrDefault(RemoteMetadata())
            MediaKind.Unknown -> RemoteMetadata()
        }
    }
}

/** Display label for a link's host; YouTube hosts read as "Video Link". */
internal fun normalizedHost(url: String): String {
    val host = Uri.parse(url).host.orEmpty().lowercase(Locale.ROOT).removePrefix("www.")
    return if (host.contains("youtube") || host == "youtu.be") "Video Link" else host
}

private data class RemoteMetadata(
    val title: String? = null,
    val fileSizeBytes: Long? = null,
    val durationMs: Long? = null,
    val resolution: String? = null,
)
