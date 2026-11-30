package com.rjnsdev.linklift.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataAndPlaylistLimitTest {

    @Test
    fun testPlaylistItemLimitValues() {
        assertEquals("10", PlaylistItemLimit.Limit10.storageKey)
        assertEquals("10", PlaylistItemLimit.Limit10.label)
        assertEquals(10, PlaylistItemLimit.Limit10.limit)

        assertEquals("25", PlaylistItemLimit.Limit25.storageKey)
        assertEquals("25", PlaylistItemLimit.Limit25.label)
        assertEquals(25, PlaylistItemLimit.Limit25.limit)

        assertEquals("50", PlaylistItemLimit.Limit50.storageKey)
        assertEquals("50", PlaylistItemLimit.Limit50.label)
        assertEquals(50, PlaylistItemLimit.Limit50.limit)

        assertEquals("100", PlaylistItemLimit.Limit100.storageKey)
        assertEquals("100", PlaylistItemLimit.Limit100.label)
        assertEquals(100, PlaylistItemLimit.Limit100.limit)

        assertEquals("unlimited", PlaylistItemLimit.Unlimited.storageKey)
        assertEquals("Unlimited", PlaylistItemLimit.Unlimited.label)
        assertEquals(0, PlaylistItemLimit.Unlimited.limit)
    }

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

    @Test
    fun testMergeDownloadServiceExtraConstants() {
        assertEquals("thumbnail_url", MergeDownloadService.EXTRA_THUMBNAIL_URL)
        assertEquals("download_thumbnails", MergeDownloadService.EXTRA_DOWNLOAD_THUMBNAILS)
        assertEquals("video_description", MergeDownloadService.EXTRA_VIDEO_DESCRIPTION)
        assertEquals("download_descriptions", MergeDownloadService.EXTRA_DOWNLOAD_DESCRIPTIONS)
    }
}
