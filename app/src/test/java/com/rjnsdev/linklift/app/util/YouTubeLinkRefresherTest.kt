package com.rjnsdev.linklift.app.util

import com.rjnsdev.linklift.app.MergeDownloadRequest
import com.rjnsdev.linklift.engine.model.MediaFormat
import com.rjnsdev.linklift.engine.model.MediaKind
import com.rjnsdev.linklift.engine.model.MediaPreview
import com.rjnsdev.linklift.engine.model.PreviewMediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class YouTubeLinkRefresherTest {

    private var analyses = 0

    private fun format(id: String, ext: String, url: String, height: Int? = null, audio: MediaFormat? = null) = MediaFormat(
        formatId = id, label = id, mediaUrl = url, mimeType = "video/$ext",
        kind = if (height == null) MediaKind.Audio else MediaKind.Video, ext = ext, height = height, width = null,
        fps = null, abr = null, tbr = null, fileSizeBytes = 100L, fileSizeApprox = false,
        isAudioOnly = height == null, isProgressive = false, isVideoOnly = height != null, mergeAudio = audio,
    )

    /** What YouTube returns on the n-th analysis: links end in n. */
    private fun formats(n: Int): List<MediaFormat> {
        val opus = format("251", "webm", "https://cdn/251/$n")
        return listOf(
            format("337", "webm", "https://cdn/337/$n", 2024, opus),
            format("313", "webm", "https://cdn/313/$n", 2024, opus),
            opus,
        )
    }

    private fun preview(formats: List<MediaFormat>): MediaPreview {
        val item = PreviewMediaItem("u", "t", "", "video/webm", MediaKind.Video, null, null, null, "f", formats)
        return MediaPreview("s", "u", "t", "", "video/webm", MediaKind.Video, "YouTube", null, null, null, "f", items = listOf(item))
    }

    private fun refresher(
        formatId: String? = "313",
        videoUrl: String = "https://cdn/313/0",
        videoHeight: Int? = 2024,
        videoExt: String = "webm",
        sourceUrl: String = "https://www.youtube.com/watch?v=WCtJ_EZQQBM",
        resolve: suspend (String) -> MediaPreview = { analyses++; delay(20); preview(formats(analyses)) },
    ) = YouTubeLinkRefresher(
        MergeDownloadRequest(
            jobId = "j", sourceUrl = sourceUrl, title = "t", description = "", outputFileName = "f.webm",
            mimeType = "video/webm", videoUrl = videoUrl, videoExt = videoExt, audioUrl = "https://cdn/251/0",
            audioExt = "webm", formatId = formatId, videoHeight = videoHeight,
        ),
        resolve = resolve,
    )

    @Test
    fun bothTracksShareOneAnalysis() = runBlocking {
        val refresher = refresher()
        val urls = listOf(
            async { refresher.videoSource("https://cdn/313/0")?.url },
            async { refresher.audioSource("https://cdn/251/0")?.url },
        ).awaitAll()
        assertEquals(listOf("https://cdn/313/1", "https://cdn/251/1"), urls)
        assertEquals(1, analyses)
    }

    @Test
    fun rejectedReplacementIsAnalyzedAgain() = runBlocking {
        val refresher = refresher()
        refresher.videoSource("https://cdn/313/0")
        assertEquals("https://cdn/313/2", refresher.videoSource("https://cdn/313/1")?.url)
    }

    @Test
    fun audioOnlyJobGetsTheAudioFormat() = runBlocking {
        val refresher = refresher(formatId = "251", videoUrl = "", videoHeight = null)
        assertEquals("https://cdn/251/1", refresher.audioSource("https://cdn/251/0")?.url)
    }

    @Test
    fun neverSwitchesQualityContainerOrSite() = runBlocking {
        assertNull(refresher(formatId = "401").videoSource("x"))
        assertNull(refresher(videoHeight = 1080).videoSource("x"))
        assertNull(refresher(videoExt = "mp4").videoSource("x"))
        analyses = 0
        assertNull(refresher(formatId = null).videoSource("x"))
        assertNull(refresher(sourceUrl = "https://www.instagram.com/p/abc/").videoSource("x"))
        assertEquals(0, analyses)
    }

    @Test
    fun failedAnalysisGivesUpButCancellationPropagates() {
        runBlocking { assertNull(refresher { throw IllegalArgumentException("blocked") }.videoSource("x")) }
        assertThrows(CancellationException::class.java) {
            runBlocking { refresher { throw CancellationException("cancelled") }.videoSource("x") }
        }
    }
}
