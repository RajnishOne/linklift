package com.rjnsdev.linklift.engine.util

import com.rjnsdev.linklift.engine.model.*

import com.rjnsdev.linklift.engine.model.AudioFormatPreference
import com.rjnsdev.linklift.engine.model.MediaFormat
import com.rjnsdev.linklift.engine.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #64: the shared output-planning and header rules that replaced four duplicated copies. */
class DownloadPlanningTest {

    private fun format(ext: String, audioOnly: Boolean, mime: String = if (audioOnly) "audio/$ext" else "video/$ext") =
        MediaFormat(
            formatId = "f", label = "f", mediaUrl = "https://cdn/x", mimeType = mime,
            kind = if (audioOnly) MediaKind.Audio else MediaKind.Video, ext = ext,
            height = null, width = null, fps = null, abr = null, tbr = null,
            fileSizeBytes = null, fileSizeApprox = false,
            isAudioOnly = audioOnly, isProgressive = false, isVideoOnly = !audioOnly,
        )

    @Test
    fun videoFormatsMapToMp4OrWebm() {
        assertEquals(PlannedOutput("mp4", "video/mp4", false), planMergeOutput(format("mp4", false), AudioFormatPreference.Any))
        assertEquals(PlannedOutput("webm", "video/webm", false), planMergeOutput(format("WEBM", false), AudioFormatPreference.Any))
        // Audio preference never affects video output.
        assertEquals(PlannedOutput("mp4", "video/mp4", false), planMergeOutput(format("mp4", false), AudioFormatPreference.Mp3))
    }

    @Test
    fun audioKeepsSourceContainerUnlessMp3() {
        assertEquals(PlannedOutput("m4a", "audio/mp4", false), planMergeOutput(format("m4a", true, "audio/mp4"), AudioFormatPreference.Any))
        assertEquals(PlannedOutput("mp3", "audio/mpeg", true), planMergeOutput(format("m4a", true), AudioFormatPreference.Mp3))
        assertEquals(PlannedOutput("mp3", "audio/mpeg", true), planMergeOutput(format("mp3", true), AudioFormatPreference.Any))
    }

    @Test
    fun googleVideoStripsFingerprintHeadersButKeepsTheRest() {
        val headers = mapOf(
            "User-Agent" to "yt-ua", "Accept" to "*/*", "Accept-Language" to "en",
            "Sec-Fetch-Mode" to "navigate", "Sec-Fetch-Dest" to "document", "Range" to "bytes=0-",
            "Referer" to "https://www.youtube.com/", "Origin" to "https://www.youtube.com",
        )
        val forwarded = MediaRequestHeaders.forwardable("https://rr1---sn.googlevideo.com/videoplayback?x=1", headers)
        assertEquals(
            mapOf("Accept-Language" to "en", "Referer" to "https://www.youtube.com/", "Origin" to "https://www.youtube.com"),
            forwarded,
        )
    }

    @Test
    fun otherHostsKeepFingerprintHeadersButNeverUserAgentOrRange() {
        val headers = mapOf("user-agent" to "ua", "ACCEPT" to "*/*", "range" to "bytes=0-", "Referer" to "r")
        val forwarded = MediaRequestHeaders.forwardable("https://scontent.cdninstagram.com/v.mp4", headers)
        assertEquals(mapOf("ACCEPT" to "*/*", "Referer" to "r"), forwarded)
        assertFalse(forwarded.keys.any { it.equals("User-Agent", ignoreCase = true) })
    }

    @Test
    fun userAgentPrefersExtractorValueCaseInsensitively() {
        assertEquals("yt-ua", MediaRequestHeaders.userAgent(mapOf("user-agent" to "yt-ua")))
        assertEquals(DEFAULT_USER_AGENT, MediaRequestHeaders.userAgent(emptyMap()))
        assertTrue(MediaRequestHeaders.isGoogleVideo("https://rr3---sn-x.googlevideo.com/videoplayback"))
        assertFalse(MediaRequestHeaders.isGoogleVideo(null))
    }
}
