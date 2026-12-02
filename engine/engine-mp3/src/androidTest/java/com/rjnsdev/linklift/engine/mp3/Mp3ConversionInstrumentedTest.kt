package com.rjnsdev.linklift.engine.mp3

import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Converts a local 2 s AAC fixture to MP3 on-device (no network). Guards the JNI bridge (the
 * native symbols encode the Kotlin package name) and the LAME build.
 */
@RunWith(AndroidJUnit4::class)
class Mp3ConversionInstrumentedTest {

    private val context = InstrumentationRegistry.getInstrumentation().context

    private fun fixture(): File {
        val out = File(context.cacheDir, "mp3-fixture.m4a")
        context.assets.open("audio.m4a").use { input -> out.outputStream().use { input.copyTo(it) } }
        return out
    }

    @Test
    fun convertsAacToMp3WithId3Title() = runBlocking {
        val output = File(context.cacheDir, "converted.mp3").apply { delete() }

        val ok = AudioToMp3Converter.convert(fixture(), output, title = "Fixture", bitrateKbps = 128)

        assertTrue("converter reported failure", ok)
        assertTrue("output is empty", output.length() > 10_000)
        val header = output.inputStream().use { it.readNBytes(3) }.decodeToString()
        assertEquals("ID3 tag written first", "ID3", header)

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(output.absolutePath)
            val format = extractor.getTrackFormat(0)
            assertEquals("audio/mpeg", format.getString(MediaFormat.KEY_MIME))
            val durationUs = format.getLong(MediaFormat.KEY_DURATION)
            assertTrue("duration ${durationUs}us", durationUs in 1_800_000L..2_400_000L)
        } finally {
            extractor.release()
        }
    }

    @Test
    fun cancellationStopsConversion() = runBlocking {
        val output = File(context.cacheDir, "cancelled.mp3").apply { delete() }
        val result = runCatching {
            AudioToMp3Converter.convert(fixture(), output, isCancelled = { true })
        }
        assertTrue("expected cancellation or failure, got $result", result.isFailure || result.getOrNull() == false)
    }
}
