package com.rjnsdev.linklift.app

import com.rjnsdev.linklift.app.util.applyPlaylistNumberPrefix
import com.rjnsdev.linklift.app.util.buildEffectiveBatchSubfolder
import com.rjnsdev.linklift.app.util.buildPlaylistItemFileTitle
import com.rjnsdev.linklift.app.util.extractPlaylistNumberPrefix
import com.rjnsdev.linklift.app.util.formatPlaylistEntryNumberPrefix
import com.rjnsdev.linklift.app.util.sanitizePlaylistFolderSegment
import com.rjnsdev.linklift.engine.model.MediaKind
import com.rjnsdev.linklift.engine.model.PreviewMediaItem
import com.rjnsdev.linklift.engine.util.PlannedOutput
import com.rjnsdev.linklift.engine.util.mergeOutputFileName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistNumberingAndSubfolderTest {

    @Test
    fun formatPlaylistEntryNumberPrefix_minimumThreeDigits() {
        assertEquals("001", formatPlaylistEntryNumberPrefix(zeroBasedIndex = 0, totalEntries = 10))
        assertEquals("009", formatPlaylistEntryNumberPrefix(zeroBasedIndex = 8, totalEntries = 15))
        assertEquals("099", formatPlaylistEntryNumberPrefix(zeroBasedIndex = 98, totalEntries = 99))
        assertEquals("100", formatPlaylistEntryNumberPrefix(zeroBasedIndex = 99, totalEntries = 100))
    }

    @Test
    fun formatPlaylistEntryNumberPrefix_widthStableAcrossItemLimits() {
        // Changing the item limit (10 vs 50 vs 999 loaded entries) must not change the name.
        val widths = listOf(10, 50, 100, 999).map { formatPlaylistEntryNumberPrefix(2, it) }
        assertEquals(setOf("003"), widths.toSet())
        assertEquals("0001", formatPlaylistEntryNumberPrefix(0, 1000))
    }

    @Test
    fun buildPlaylistItemFileTitle_indexAtOrAbove100() {
        assertEquals(
            "100 - Lecture",
            buildPlaylistItemFileTitle("Lecture", zeroBasedIndex = 99, totalEntries = 150, includeNumberPrefix = true),
        )
        assertEquals(
            "150 - Lecture",
            buildPlaylistItemFileTitle("Lecture", zeroBasedIndex = 149, totalEntries = 150, includeNumberPrefix = true),
        )
        assertEquals(
            "1000 - Lecture",
            buildPlaylistItemFileTitle("Lecture", zeroBasedIndex = 999, totalEntries = 1200, includeNumberPrefix = true),
        )
    }

    @Test
    fun skipPreCheckName_matchesActualOutputFileName() {
        val numbered = buildPlaylistItemFileTitle("Intro: Part 1", 4, 20, includeNumberPrefix = true)
        val item = PreviewMediaItem(
            resolvedUrl = "https://example.com/v",
            title = "Intro: Part 1",
            description = "",
            mimeType = "video/mp4",
            kind = MediaKind.Video,
            fileSizeBytes = null,
            durationMs = null,
            resolution = null,
            fileName = "Intro.mp4",
        )
        val planned = PlannedOutput("mp4", "video/mp4", false)
        val actual = mergeOutputFileName(item.copy(title = numbered), planned)
        assertEquals("005 - Intro_ Part 1.mp4", actual)
        // Un-numbered batches keep the plain name.
        val plain = buildPlaylistItemFileTitle("Intro: Part 1", 4, 20, includeNumberPrefix = false)
        assertEquals("Intro_ Part 1.mp4", mergeOutputFileName(item.copy(title = plain), planned))
    }

    @Test
    fun skipPreCheckName_blankTitleFallsBackToNumberOnly() {
        assertEquals("007", buildPlaylistItemFileTitle("", 6, 20, includeNumberPrefix = true))
    }

    @Test
    fun buildPlaylistItemFileTitle_prefixesOnlyWhenEnabled() {
        assertEquals(
            "001 - Integrals Part 1",
            buildPlaylistItemFileTitle(
                title = "  Integrals Part 1  ",
                zeroBasedIndex = 0,
                totalEntries = 20,
                includeNumberPrefix = true,
            ),
        )
        assertEquals(
            "Integrals Part 1",
            buildPlaylistItemFileTitle(
                title = "  Integrals Part 1  ",
                zeroBasedIndex = 0,
                totalEntries = 20,
                includeNumberPrefix = false,
            ),
        )
        assertEquals(
            "005",
            buildPlaylistItemFileTitle(
                title = "   ",
                zeroBasedIndex = 4,
                totalEntries = 20,
                includeNumberPrefix = true,
            ),
        )
    }

    @Test
    fun buildEffectiveBatchSubfolder_nestsPlaylistInsideSelectedFolder() {
        assertEquals(
            "calculus/integrals and derivatives",
            buildEffectiveBatchSubfolder(
                baseSubfolder = "calculus",
                playlistTitle = "integrals and derivatives",
                usePlaylistSubfolder = true,
            ),
        )
        assertEquals(
            "integrals and derivatives",
            buildEffectiveBatchSubfolder(
                baseSubfolder = "",
                playlistTitle = "integrals and derivatives",
                usePlaylistSubfolder = true,
            ),
        )
        assertEquals(
            "calculus",
            buildEffectiveBatchSubfolder(
                baseSubfolder = "calculus",
                playlistTitle = "integrals and derivatives",
                usePlaylistSubfolder = false,
            ),
        )
    }

    @Test
    fun sanitizePlaylistFolderSegment_keepsPlaylistAsSingleSegment() {
        assertEquals(
            "Math 101 _ Calculus",
            sanitizePlaylistFolderSegment("Math 101 / Calculus"),
        )
        assertEquals(
            "calculus/Math 101 _ Calculus",
            buildEffectiveBatchSubfolder(
                baseSubfolder = "calculus",
                playlistTitle = "Math 101 / Calculus",
                usePlaylistSubfolder = true,
            ),
        )
    }

    @Test
    fun buildEffectiveBatchSubfolder_handlesLongCombinedNamesCleanly() {
        val result = buildEffectiveBatchSubfolder(
            baseSubfolder = "university_mathematics_lectures",
            playlistTitle = "complete_differential_and_integral_calculus_series_2026_full_course",
            usePlaylistSubfolder = true,
        )
        assertTrue(result.startsWith("university_mathematics_lectures/"))
        assertTrue(result.length <= 80)
        assertFalse(result.endsWith("/"))
        assertFalse(result.endsWith("."))
    }

    @Test
    fun buildEffectiveBatchSubfolder_longBaseKeepsTotalWithin80AndNoTrailingJunk() {
        val base = "a".repeat(70)
        val result = buildEffectiveBatchSubfolder(
            baseSubfolder = base,
            playlistTitle = "Season one. episodes _ extras",
            usePlaylistSubfolder = true,
        )
        assertTrue(result.length <= 80)
        assertTrue(result.startsWith("$base/"))
        assertFalse(result.endsWith(".") || result.endsWith("_") || result.endsWith(" "))
    }

    @Test
    fun buildEffectiveBatchSubfolder_baseLeavesNoRoomReturnsBase() {
        val base = "b".repeat(79)
        assertEquals(base, buildEffectiveBatchSubfolder(base, "Playlist", true))
        val base80 = "c".repeat(80)
        assertEquals(base80, buildEffectiveBatchSubfolder(base80, "Playlist", true))
    }

    @Test
    fun userPreferences_playlistOptionDefaults() {
        val defaults = UserPreferences()
        assertFalse(defaults.numberPlaylistItems)
        assertTrue(defaults.usePlaylistSubfolder)
    }

    @Test
    fun extractPlaylistNumberPrefix_detectsNumberedTitlesAndFilenames() {
        assertEquals("001", extractPlaylistNumberPrefix("001 - Lecture"))
        assertEquals("012", extractPlaylistNumberPrefix("012 - Lecture.mp4"))
        assertEquals("007", extractPlaylistNumberPrefix("007"))
        assertEquals(null, extractPlaylistNumberPrefix("Regular Video Title"))
        assertEquals("1000", extractPlaylistNumberPrefix("1000 - Lecture"))
        assertEquals(null, extractPlaylistNumberPrefix("7 - Single Digit"))
        assertEquals(null, extractPlaylistNumberPrefix("10-minute workout"))
        assertEquals(null, extractPlaylistNumberPrefix("365-day challenge"))
        assertEquals(null, extractPlaylistNumberPrefix(null))
    }

    @Test
    fun applyPlaylistNumberPrefix_preservesPrefixOnRetryWithoutDuplicating() {
        assertEquals("001 - Lecture", applyPlaylistNumberPrefix("Lecture", "001 - Lecture"))
        assertEquals(
            "001 - 2024 - Year in Review",
            applyPlaylistNumberPrefix("2024 - Year in Review", "001 - 2024 - Year in Review"),
        )
        assertEquals("001 - New title", applyPlaylistNumberPrefix("New title", "001 - Old title"))
        assertEquals(null, applyPlaylistNumberPrefix("Lecture", "Lecture"))
        assertEquals(null, applyPlaylistNumberPrefix("Lecture", null))
    }

    @Test
    fun applyPlaylistNumberPrefix_numberInVideoTitle() {
        // Not a numbered playlist item: the number is part of the video's own title.
        assertEquals("2024 - Year in Review", applyPlaylistNumberPrefix("2024 - Year in Review", "2024 - Year in Review"))
        // Playlist item 1 whose own title also starts with "001 - ".
        assertEquals("001 - 001 - Intro", applyPlaylistNumberPrefix("001 - Intro", "001 - 001 - Intro"))
    }

    @Test
    fun applyPlaylistNumberPrefix_blankTitleKeepsPreviousName() {
        assertEquals("007 - Lecture", applyPlaylistNumberPrefix("   ", "007 - Lecture"))
        assertEquals("007", applyPlaylistNumberPrefix("", "007"))
    }
}
