package com.rjnsdev.linklift.engine.python

import com.rjnsdev.linklift.engine.model.*

import com.rjnsdev.linklift.engine.model.MediaKind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the Kotlin <-> Python payload contract. The fixture is real `resolve_url` output
 * (yt-dlp 2026.11.23, Sintel trailer) with stream URLs replaced by placeholders.
 */
class PythonFormatParserTest {

    private fun fixtureItem(): JSONObject {
        val text = javaClass.classLoader!!
            .getResourceAsStream("fixtures/ytdlp_payload_sintel_trailer.json")!!
            .bufferedReader().use { it.readText() }
        return JSONObject(text).getJSONArray("items").getJSONObject(0)
    }

    @Test
    fun parsesEveryFormatFromRealResolverPayload() {
        val formats = PythonFormatParser.parseFormats(fixtureItem().getJSONArray("formats"))

        // Regression: the parser read `url` while Python emits `media_url`, dropping all
        // formats so the preview fell back to the single 360p progressive stream.
        assertEquals(listOf("137", "136", "18", "243", "160", "140", "251"), formats.map { it.formatId })
        assertTrue(formats.all { it.mediaUrl.startsWith("https://") })
    }

    @Test
    fun mapsVideoMergeFormatWithPairedAudio() {
        val formats = PythonFormatParser.parseFormats(fixtureItem().getJSONArray("formats"))
        val hd = formats.first { it.formatId == "137" }

        assertEquals("818p MP4", hd.label)
        assertEquals(MediaKind.Video, hd.kind)
        assertFalse(hd.isAudioOnly)
        assertTrue(hd.isVideoOnly)
        assertEquals(1920, hd.width) // 1080p stream, letterboxed to 1920x818
        assertEquals(818, hd.height)
        val audio = assertNotNullAndGet(hd.mergeAudio)
        assertTrue(audio.isAudioOnly)
        assertEquals(MediaKind.Audio, audio.kind)
        assertTrue(audio.mediaUrl.contains("itag=140"))
        assertTrue(hd.requiresMerge)
        assertTrue(hd.httpHeaders.isNotEmpty())
    }

    @Test
    fun mapsAudioOnlyAndProgressiveFormats() {
        val formats = PythonFormatParser.parseFormats(fixtureItem().getJSONArray("formats"))

        val m4a = formats.first { it.formatId == "140" }
        assertTrue(m4a.isAudioOnly)
        assertEquals(MediaKind.Audio, m4a.kind)
        assertEquals("Audio 130 kbps M4A", m4a.label)

        val progressive = formats.first { it.formatId == "18" }
        assertTrue(progressive.isProgressive)
        assertNull(progressive.mergeAudio)
    }

    @Test
    fun acceptsLegacyUrlKeyAndTreatsJsonNullAsMissing() {
        val json = JSONObject(
            """{"url":"https://cdn.example/a.mp4","format_id":"x","label":null,"format_note":null,
               "ext":"mp4","filesize":null,"filesize_approx":2048}"""
        )
        val format = assertNotNullAndGet(PythonFormatParser.parseFormat(json))

        assertEquals("https://cdn.example/a.mp4", format.mediaUrl)
        assertEquals("Video", format.label) // not the literal string "null"
        assertEquals(2048L, format.fileSizeBytes)
        assertTrue(format.fileSizeApprox)
    }

    @Test
    fun skipsFormatsWithoutAnyUrl() {
        assertNull(PythonFormatParser.parseFormat(JSONObject("""{"format_id":"1","media_url":null}""")))
    }

    private fun <T> assertNotNullAndGet(value: T?): T {
        assertNotNull(value)
        return value!!
    }
}
