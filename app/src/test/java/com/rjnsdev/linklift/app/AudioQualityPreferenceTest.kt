package com.rjnsdev.linklift.app

import com.rjnsdev.linklift.app.util.chooseAudioFormatForQuality
import com.rjnsdev.linklift.engine.model.AudioFormatPreference
import com.rjnsdev.linklift.engine.model.MediaFormat
import com.rjnsdev.linklift.engine.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class AudioQualityPreferenceTest {

    private fun audioFmt(
        id: String,
        ext: String,
        abr: Int,
        sizeBytes: Long? = null,
    ) = MediaFormat(
        formatId = id,
        label = "Audio $abr kbps ${ext.uppercase()}",
        mediaUrl = "https://example.com/$id.$ext",
        mimeType = if (ext == "m4a") "audio/mp4" else "audio/$ext",
        kind = MediaKind.Audio,
        ext = ext,
        height = null,
        width = null,
        fps = null,
        abr = abr,
        tbr = abr,
        fileSizeBytes = sizeBytes,
        fileSizeApprox = false,
        isAudioOnly = true,
        isProgressive = false,
    )

    @Test
    fun audioQualityPreset_fromStorageKeyAndDefaults() {
        assertEquals(AudioQualityPreset.BestQuality, AudioQualityPreset.fromStorageKey(null))
        assertEquals(AudioQualityPreset.BestQuality, AudioQualityPreset.fromStorageKey("unknown"))
        assertEquals(AudioQualityPreset.High, AudioQualityPreset.fromStorageKey("192k"))
        assertEquals(AudioQualityPreset.Medium, AudioQualityPreset.fromStorageKey("128k"))
        assertEquals(AudioQualityPreset.SmallestFile, AudioQualityPreset.fromStorageKey("smallest_file"))
        assertEquals(AudioQualityPreset.BestQuality, UserPreferences().preferredAudioQuality)
    }

    @Test
    fun chooseAudioFormatForQuality_selectsByTargetBitrateAndFormat() {
        val formats = listOf(
            audioFmt("opus-64", "webm", abr = 64, sizeBytes = 1_000_000L),
            audioFmt("m4a-128", "m4a", abr = 128, sizeBytes = 2_000_000L),
            audioFmt("opus-160", "webm", abr = 160, sizeBytes = 2_500_000L),
            audioFmt("m4a-256", "m4a", abr = 256, sizeBytes = 4_000_000L),
        )

        val bestM4a = chooseAudioFormatForQuality(formats, AudioFormatPreference.M4a, AudioQualityPreset.BestQuality)
        assertEquals("m4a-256", bestM4a?.formatId)

        val mediumM4a = chooseAudioFormatForQuality(formats, AudioFormatPreference.M4a, AudioQualityPreset.Medium)
        assertEquals("m4a-128", mediumM4a?.formatId)

        val smallestAny = chooseAudioFormatForQuality(formats, AudioFormatPreference.Any, AudioQualityPreset.SmallestFile)
        assertEquals("opus-64", smallestAny?.formatId)

        val highOpus = chooseAudioFormatForQuality(formats, AudioFormatPreference.Opus, AudioQualityPreset.High)
        assertNotNull(highOpus)
        assertEquals("opus-160", highOpus?.formatId)
    }
}
