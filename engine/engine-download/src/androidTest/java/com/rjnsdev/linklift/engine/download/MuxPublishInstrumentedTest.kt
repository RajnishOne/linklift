package com.rjnsdev.linklift.engine.download


import android.content.ContentResolver
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CancellationException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * #53: muxing straight into MediaStore, with local fixtures (no network). Covers the commit,
 * abort (cancel / mux error) and safe-replace (#44) paths against the real MediaStore.
 *
 * Fixtures (app/src/androidTest/assets/mux): 2 s H.264 video-only MP4 with B-frames (#15),
 * 2 s AAC .m4a, and 2 s Opus .webm (invalid in MP4, #14).
 */
@RunWith(AndroidJUnit4::class)
class MuxPublishInstrumentedTest {

    // A dedicated root folder so the test never touches a real app's Download/<app> folder.
    private val folder = DownloadFolder("LinkLiftEngineTest")
    private val subfolder = "instrumented"
    private lateinit var appContext: Context
    private lateinit var resolver: ContentResolver
    private lateinit var publisher: DownloadPublisher
    private lateinit var video: File
    private lateinit var audio: File
    private lateinit var opus: File

    @Before
    fun setUp() {
        assumeTrue("MediaStore Downloads path needs Android 10+", Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        appContext = instrumentation.targetContext
        resolver = appContext.contentResolver
        publisher = DownloadPublisher(appContext, folder)
        video = copyAsset(instrumentation.context, "mux/video_only.mp4")
        audio = copyAsset(instrumentation.context, "mux/audio.m4a")
        opus = copyAsset(instrumentation.context, "mux/audio_opus.webm")
        deleteTestRows()
    }

    @After
    fun tearDown() {
        if (::resolver.isInitialized) deleteTestRows()
    }

    @Test
    fun muxesDirectlyIntoMediaStoreAndCommits() {
        val uri = publisher.publishMuxed(video, audio, "mux-ok.mp4", "video/mp4", "test", subfolder, null) { false }

        val rows = testRows()
        assertEquals(listOf("mux-ok.mp4" to 0), rows)
        val (tracks, videoSamples, keyFrames) = inspect(uri)
        assertEquals(setOf("video/avc", "audio/mp4a-latm"), tracks)
        assertEquals("all 60 video frames muxed", 60, videoSamples)
        assertTrue("key frames preserved", keyFrames in 1..videoSamples)
    }

    @Test
    fun audioWithEncoderPrimingIsNotDropped() {
        // The AAC fixture starts at about -23 ms (encoder priming). The muxer used to treat any
        // negative sampleTime as end-of-stream and silently produced a video-only file.
        val uri = publisher.publishMuxed(video, audio, "mux-priming.mp4", "video/mp4", "test", subfolder, null) { false }
        assertEquals(setOf("video/avc", "audio/mp4a-latm"), inspect(uri).first)
    }

    @Test
    fun cancellationDuringMuxLeavesNoRowBehind() {
        var thrown: Throwable? = null
        try {
            publisher.publishMuxed(video, audio, "mux-cancel.mp4", "video/mp4", "test", subfolder, null) { true }
        } catch (t: Throwable) {
            thrown = t
        }
        assertTrue("expected cancellation, got $thrown", thrown is CancellationException)
        assertEquals(emptyList<Pair<String, Int>>(), testRows())
    }

    @Test
    fun muxerErrorLeavesNoRowBehind() {
        // #14: Opus can't go into MP4; the pending entry must be discarded, not left half-written.
        val error = runCatching {
            publisher.publishMuxed(video, opus, "mux-opus.mp4", "video/mp4", "test", subfolder, null) { false }
        }.exceptionOrNull()
        assertTrue("expected IllegalArgumentException, got $error", error is IllegalArgumentException)
        assertEquals(emptyList<Pair<String, Int>>(), testRows())
    }

    @Test
    fun overwriteReplacesOnlyAfterNewFileIsComplete() {
        val original = publisher.publishMuxed(video, audio, "mux-replace.mp4", "video/mp4", "test", subfolder, null) { false }

        // A failed replacement keeps the original (#44).
        runCatching {
            publisher.publishMuxed(video, audio, "mux-replace.mp4", "video/mp4", "test", subfolder, original) { true }
        }
        assertEquals(listOf("mux-replace.mp4" to 0), testRows())
        assertTrue("original must survive a failed replace", exists(original))

        // A successful replacement leaves exactly one file under the original name.
        val replaced = publisher.publishMuxed(video, audio, "mux-replace.mp4", "video/mp4", "test", subfolder, original) { false }
        assertEquals(listOf("mux-replace.mp4" to 0), testRows())
        assertFalse("old entry removed", exists(original))
        assertTrue(exists(replaced))
    }

    @Test
    fun copyPathStillPublishes() {
        val uri = publisher.publishToDownloads(audio, "copy-ok.m4a", "audio/mp4", "test", subfolder, null)
        assertEquals(listOf("copy-ok.m4a" to 0), testRows())
        assertEquals(setOf("audio/mp4a-latm"), inspect(uri).first)
    }

    // --- helpers -------------------------------------------------------------------------

    private fun copyAsset(testContext: Context, path: String): File {
        val out = File(appContext.cacheDir, "instrumented-" + path.substringAfterLast('/'))
        testContext.assets.open(path).use { input -> out.outputStream().use { input.copyTo(it) } }
        return out
    }

    /** (display name, is_pending) of every row in the test subfolder, pending rows included. */
    private fun testRows(): List<Pair<String, Int>> {
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf("%${folder.rootName}/$subfolder%"))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            }
        }
        val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.IS_PENDING)
        return resolver.query(collection(), projection, args, null)?.use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0) to c.getInt(1)) }
        }.orEmpty().sortedBy { it.first }
    }

    private fun deleteTestRows() {
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf("%${folder.rootName}/$subfolder%"))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            }
        }
        resolver.query(collection(), arrayOf(MediaStore.MediaColumns._ID), args, null)?.use { c ->
            while (c.moveToNext()) {
                runCatching { resolver.delete(Uri.withAppendedPath(collection(), c.getLong(0).toString()), null, null) }
            }
        }
    }

    private fun collection(): Uri = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    private fun exists(uri: Uri): Boolean =
        runCatching { resolver.openFileDescriptor(uri, "r")?.use { true } ?: false }.getOrDefault(false)

    /** Track MIME types, number of video samples, and how many are key frames. */
    private fun inspect(uri: Uri): Triple<Set<String>, Int, Int> {
        val extractor = MediaExtractor()
        try {
            resolver.openFileDescriptor(uri, "r").use { pfd ->
                assertNotNull(pfd)
                extractor.setDataSource(pfd!!.fileDescriptor)
            }
            val mimes = (0 until extractor.trackCount).map {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty()
            }
            val videoTrack = mimes.indexOfFirst { it.startsWith("video/") }
            var samples = 0
            var keys = 0
            if (videoTrack >= 0) {
                extractor.selectTrack(videoTrack)
                while (extractor.sampleTrackIndex >= 0) {
                    samples++
                    if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) keys++
                    extractor.advance()
                }
            }
            return Triple(mimes.toSet(), samples, keys)
        } finally {
            extractor.release()
        }
    }
}
