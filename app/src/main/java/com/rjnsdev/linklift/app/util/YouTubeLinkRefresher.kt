package com.rjnsdev.linklift.app.util

import com.rjnsdev.linklift.app.MergeDownloadRequest
import com.rjnsdev.linklift.engine.download.MediaSource
import com.rjnsdev.linklift.engine.model.MediaFormat
import com.rjnsdev.linklift.engine.model.MediaPreview
import com.rjnsdev.linklift.engine.util.isYouTubeUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * New download links for one job after YouTube rejected the current ones (HTTP 403). Analyzes the
 * video again and takes the same format, never another quality. The video and audio tracks
 * download at the same time and usually fail together, so they share one analysis.
 */
internal class YouTubeLinkRefresher(
    private val request: MergeDownloadRequest,
    private val onAnalysisFailed: (Exception) -> Unit = {},
    private val resolve: suspend (String) -> MediaPreview,
) {
    private val mutex = Mutex()
    private var latest: MediaFormat? = null

    suspend fun videoSource(rejectedUrl: String): MediaSource? =
        refresh(rejectedUrl, request.videoExt) { it.takeIf { request.videoUrl.isNotBlank() } }

    suspend fun audioSource(rejectedUrl: String): MediaSource? =
        refresh(rejectedUrl, request.audioExt) { format ->
            // An audio-only job downloads the format itself, unless it is a video with a separate track.
            format.mergeAudio ?: format.takeIf { request.videoUrl.isBlank() }
        }

    private suspend fun refresh(
        rejectedUrl: String,
        ext: String,
        track: (MediaFormat) -> MediaFormat?,
    ): MediaSource? {
        if (request.formatId == null || !isYouTubeUrl(request.sourceUrl)) return null
        val format = mutex.withLock {
            // The other track may already have fetched links that this one hasn't tried.
            latest?.takeIf { known -> track(known)?.let { it.mediaUrl != rejectedUrl } == true }
                ?: resolveFormat()?.also { latest = it }
        } ?: return null
        return track(format)
            // The files are named and muxed for the original container.
            ?.takeIf { it.mediaUrl.isNotBlank() && it.ext.equals(ext, ignoreCase = true) }
            // The size comes from the link (`clen`) or the server: a video format's own size
            // includes its audio.
            ?.let { MediaSource(url = it.mediaUrl, headers = it.httpHeaders) }
    }

    private suspend fun resolveFormat(): MediaFormat? = try {
        resolve(request.sourceUrl).items.flatMap { it.formats }.firstOrNull {
            it.formatId == request.formatId && (request.videoHeight == null || it.height == request.videoHeight)
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        // The caller reports the original download error.
        onAnalysisFailed(error)
        null
    }
}
