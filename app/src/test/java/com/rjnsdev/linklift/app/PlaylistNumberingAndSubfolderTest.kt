package com.rjnsdev.linklift.app

import com.rjnsdev.linklift.app.util.buildEffectiveBatchSubfolder
import com.rjnsdev.linklift.app.util.buildPlaylistItemFileTitle
import com.rjnsdev.linklift.app.util.formatPlaylistEntryNumberPrefix
import com.rjnsdev.linklift.app.util.sanitizePlaylistFolderSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistNumberingAndSubfolderTest {

    @Test
    fun formatPlaylistEntryNumberPrefix_twoDigitsUnder100() {
        assertEquals("01", formatPlaylistEntryNumberPrefix(zeroBasedIndex = 0, totalEntries = 10))
        assertEquals("09", formatPlaylistEntryNumberPrefix(zeroBasedIndex = 8, totalEntries = 15))
        assertEquals("10", formatPlaylistEntryNumberPrefix(zeroBasedIndex = 9, totalEntries = 15))
        assertEquals("99", formatPlaylistEntryNumberPrefix(zeroBasedIndex = 98, totalEntries = 99))
    }

    @Test
    fun formatPlaylistEntryNumberPrefix_threeDigitsAt100OrMore() {
        assertEquals("001", formatPlaylistEntryNumberPrefix(zeroBasedIndex = 0, totalEntries = 100))
        assertEquals("012", formatPlaylistEntryNumberPrefix(zeroBasedIndex = 11, totalEntries = 150))
        assertEquals("100", formatPlaylistEntryNumberPrefix(zeroBasedIndex = 99, totalEntries = 100))
    }

    @Test
    fun buildPlaylistItemFileTitle_prefixesOnlyWhenEnabled() {
        assertEquals(
            "01 - Integrals Part 1",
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
            "05",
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
    fun userPreferences_playlistOptionDefaults() {
        val defaults = UserPreferences()
        assertFalse(defaults.numberPlaylistItems)
        assertTrue(defaults.usePlaylistSubfolder)
    }
}
