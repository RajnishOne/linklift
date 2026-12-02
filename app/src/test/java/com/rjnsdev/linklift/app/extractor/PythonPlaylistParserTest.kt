package com.rjnsdev.linklift.app.extractor

import com.rjnsdev.linklift.engine.model.*

import com.rjnsdev.linklift.app.BATCH_AUTO_SELECT_LIMIT
import com.rjnsdev.linklift.engine.model.BatchSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the Kotlin <-> Python playlist contract. The fixture is real `resolve_playlist`
 * output (yt-dlp 2026.11.23, a public NASA playlist) trimmed to 60 entries.
 */
class PythonPlaylistParserTest {

    private val playlistUrl = "https://www.youtube.com/playlist?list=PL2aBZuCeDwlRF14ds9UR1uVpLRjDQy7d5"

    private fun fixture(): String = javaClass.classLoader!!
        .getResourceAsStream("fixtures/ytdlp_playlist_nasa.json")!!
        .bufferedReader().use { it.readText() }

    @Test
    fun parsesEntriesFromRealResolverPayload() {
        // Regression: entries were read from `url` while Python emits `source_url`, so every
        // playlist came back empty and showed "Unable to read that playlist".
        val batch = PythonPlaylistParser.parse(playlistUrl, fixture())
        assertNotNull(batch)
        batch!!

        assertEquals(BatchSource.Playlist, batch.source)
        assertEquals(60, batch.entries.size)
        assertTrue(batch.entries.size > BATCH_AUTO_SELECT_LIMIT)
        assertEquals(113, batch.totalCount)
        assertEquals(60, batch.returnedCount)
        assertTrue(batch.isTruncated)
        assertEquals("YouTube playlist", batch.label) // platform is "YoutubeTab"

        val first = batch.entries.first()
        assertEquals("https://www.youtube.com/watch?v=SAPaWLQbU_s", first.sourceUrl)
        assertEquals("Testing Mars Sample Return", first.title)
        assertEquals("NASA Jet Propulsion Laboratory", first.uploader)
        assertEquals(161_000L, first.durationMs)
        assertEquals("Video Link", first.host)
    }

    @Test
    fun notAPlaylistReturnsNullSoCallerFallsBackToSingleVideo() {
        // #18 relies on null here to strip `&list=` and analyze the single video instead.
        assertNull(PythonPlaylistParser.parse(playlistUrl, """{"is_playlist": false, "entries": []}"""))
        assertNull(PythonPlaylistParser.parse(playlistUrl, """{"is_playlist": true, "entries": []}"""))
    }

    @Test
    fun normalizesRelativeEntryUrlsAndAcceptsLegacyUrlKey() {
        val batch = PythonPlaylistParser.parse(
            playlistUrl,
            """{"is_playlist": true, "platform": "Youtube", "entries": [
                 {"source_url": "/watch?v=abc", "title": null, "duration_ms": "5000"},
                 {"url": "https://www.youtube.com/watch?v=def", "title": "Two"}
               ]}""",
        )!!

        assertEquals("https://www.youtube.com/watch?v=abc", batch.entries[0].sourceUrl)
        assertEquals("youtube.com/watch?v=abc", batch.entries[0].title) // not the literal "null"
        assertEquals(5_000L, batch.entries[0].durationMs)
        assertEquals("https://www.youtube.com/watch?v=def", batch.entries[1].sourceUrl)
        assertEquals(2, batch.totalCount)
    }
}
