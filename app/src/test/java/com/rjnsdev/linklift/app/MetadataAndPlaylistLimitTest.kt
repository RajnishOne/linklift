package com.rjnsdev.linklift.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataAndPlaylistLimitTest {

    @Test
    fun testPlaylistItemLimitFromStorageKey() {
        assertEquals(PlaylistItemLimit.Limit10, PlaylistItemLimit.fromStorageKey("10"))
        assertEquals(PlaylistItemLimit.Limit25, PlaylistItemLimit.fromStorageKey("25"))
        assertEquals(PlaylistItemLimit.Limit50, PlaylistItemLimit.fromStorageKey("50"))
        assertEquals(PlaylistItemLimit.Limit100, PlaylistItemLimit.fromStorageKey("100"))
        assertEquals(PlaylistItemLimit.Unlimited, PlaylistItemLimit.fromStorageKey("unlimited"))
        assertEquals(PlaylistItemLimit.Unlimited, PlaylistItemLimit.fromStorageKey("invalid_key"))
        assertEquals(PlaylistItemLimit.Unlimited, PlaylistItemLimit.fromStorageKey(null))
    }

    @Test
    fun testUserPreferencesMetadataDefaults() {
        val defaultPrefs = UserPreferences()
        assertFalse("downloadSubtitles must default to false", defaultPrefs.downloadSubtitles)
        assertFalse("downloadThumbnails must default to false", defaultPrefs.downloadThumbnails)
        assertFalse("downloadDescriptions must default to false", defaultPrefs.downloadDescriptions)
        assertEquals("playlistItemLimit must default to Unlimited", PlaylistItemLimit.Unlimited, defaultPrefs.playlistItemLimit)
    }

    @Test
    fun testUserPreferencesMetadataCustom() {
        val customPrefs = UserPreferences(
            downloadSubtitles = true,
            downloadThumbnails = true,
            downloadDescriptions = true,
            playlistItemLimit = PlaylistItemLimit.Limit25,
        )
        assertTrue(customPrefs.downloadSubtitles)
        assertTrue(customPrefs.downloadThumbnails)
        assertTrue(customPrefs.downloadDescriptions)
        assertEquals(PlaylistItemLimit.Limit25, customPrefs.playlistItemLimit)
    }
}
