package com.rjnsdev.linklift.app

import android.content.Intent
import androidx.datastore.preferences.core.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MetadataAndPlaylistLimitInstrumentedTest {

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(context))
        }
    }

    @Test
    fun testDataStoreMetadataAndPlaylistLimitPersistence() {
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext

            // 1. Write preferences
            context.linkLiftDataStore.edit { prefs ->
                prefs[PreferenceKeys.downloadThumbnails] = true
                prefs[PreferenceKeys.downloadDescriptions] = true
                prefs[PreferenceKeys.playlistItemLimit] = PlaylistItemLimit.Limit50.storageKey
            }

            // 2. Read preferences back
            val prefs = context.linkLiftDataStore.data.first()
            val downloadThumbnails = prefs[PreferenceKeys.downloadThumbnails] ?: false
            val downloadDescriptions = prefs[PreferenceKeys.downloadDescriptions] ?: false
            val playlistLimit = PlaylistItemLimit.fromStorageKey(prefs[PreferenceKeys.playlistItemLimit])

            assertTrue("downloadThumbnails must be true", downloadThumbnails)
            assertTrue("downloadDescriptions must be true", downloadDescriptions)
            assertEquals("playlistLimit must be Limit50", PlaylistItemLimit.Limit50, playlistLimit)

            // 3. Reset to defaults
            context.linkLiftDataStore.edit { p ->
                p[PreferenceKeys.downloadThumbnails] = false
                p[PreferenceKeys.downloadDescriptions] = false
                p[PreferenceKeys.playlistItemLimit] = PlaylistItemLimit.Unlimited.storageKey
            }

            val resetPrefs = context.linkLiftDataStore.data.first()
            assertEquals(false, resetPrefs[PreferenceKeys.downloadThumbnails])
            assertEquals(false, resetPrefs[PreferenceKeys.downloadDescriptions])
            assertEquals(PlaylistItemLimit.Unlimited, PlaylistItemLimit.fromStorageKey(resetPrefs[PreferenceKeys.playlistItemLimit]))
        }
    }

    @Test
    fun testChaquopyPythonResolvePlaylistWithLimitParameter() {
        val python = Python.getInstance()
        assertNotNull("Python instance must be active", python)

        val resolverModule = python.getModule("generic_media_resolver")
        assertNotNull("generic_media_resolver module must be loaded", resolverModule)

        // Verify resolve_playlist executes with max_items without runtime TypeError or Python exception
        val testUrl = "https://www.youtube.com/playlist?list=PLPs-gzgoaa4c"
        val payloadStr = resolverModule.callAttr("resolve_playlist", testUrl, null, 10).toString()
        assertNotNull("Payload string must not be null", payloadStr)
        assertTrue("Payload should be valid JSON containing is_playlist", payloadStr.contains("\"is_playlist\""))
    }

    @Test
    fun testMergeDownloadServiceEnqueueCapturesCompanionExtras() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var capturedIntent: Intent? = null

        val originalInvoker = MergeDownloadService.startForegroundServiceInvoker
        try {
            MergeDownloadService.startForegroundServiceInvoker = { _, intent ->
                capturedIntent = intent
            }

            MergeDownloadService.enqueue(
                context = context,
                jobId = "test-job-metadata-real-context",
                sourceUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                title = "Rick Astley - Never Gonna Give You Up",
                description = "1080p MP4",
                outputFileName = "Rick_Astley.mp4",
                mimeType = "video/mp4",
                videoUrl = "https://rr.googlevideo.com/videoplayback?itag=137",
                videoExt = "mp4",
                videoHeaders = emptyMap(),
                videoSize = 50_000_000L,
                audioUrl = "https://rr.googlevideo.com/videoplayback?itag=140",
                audioExt = "m4a",
                audioHeaders = emptyMap(),
                audioSize = 5_000_000L,
                subfolder = "Music",
                isPriority = true,
                conflictBehavior = "skip",
                subtitleUrl = "https://example.com/subtitles.srt",
                subtitleExt = "srt",
                downloadSubtitles = true,
                thumbnailUrl = "https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg",
                downloadThumbnails = true,
                videoDescription = "Official music video for Never Gonna Give You Up.",
                downloadDescriptions = true,
            )

            val intent = capturedIntent
            assertNotNull("Intent must be captured", intent)
            assertEquals("test-job-metadata-real-context", intent?.getStringExtra(MergeDownloadService.EXTRA_JOB_ID))
            assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg", intent?.getStringExtra(MergeDownloadService.EXTRA_THUMBNAIL_URL))
            assertTrue(intent?.getBooleanExtra(MergeDownloadService.EXTRA_DOWNLOAD_THUMBNAILS, false) == true)
            assertEquals("Official music video for Never Gonna Give You Up.", intent?.getStringExtra(MergeDownloadService.EXTRA_VIDEO_DESCRIPTION))
            assertTrue(intent?.getBooleanExtra(MergeDownloadService.EXTRA_DOWNLOAD_DESCRIPTIONS, false) == true)
            assertTrue(intent?.getBooleanExtra(MergeDownloadService.EXTRA_DOWNLOAD_SUBTITLES, false) == true)
            assertEquals("https://example.com/subtitles.srt", intent?.getStringExtra(MergeDownloadService.EXTRA_SUBTITLE_URL))
        } finally {
            MergeDownloadService.startForegroundServiceInvoker = originalInvoker
        }
    }
}
