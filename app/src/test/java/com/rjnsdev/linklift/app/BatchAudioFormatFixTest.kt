package com.rjnsdev.linklift.app

import com.rjnsdev.linklift.app.util.planBatchOutput
import com.rjnsdev.linklift.app.util.selectBatchFormat
import com.rjnsdev.linklift.engine.model.AudioFormatPreference
import com.rjnsdev.linklift.engine.model.MediaFormat
import com.rjnsdev.linklift.engine.model.MediaKind
import com.rjnsdev.linklift.engine.model.QualityPreset
import com.rjnsdev.linklift.engine.model.VideoFormatPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchAudioFormatFixTest {

    private fun fmt(
        id: String,
        ext: String,
        isAudioOnly: Boolean,
        isVideoOnly: Boolean = false,
        isProgressive: Boolean = !isAudioOnly && !isVideoOnly,
        height: Int? = if (isAudioOnly) null else 720,
        abr: Int? = if (isAudioOnly) 128 else null,
        tbr: Int? = 500,
        mergeAudio: MediaFormat? = null,
    ) = MediaFormat(
        formatId = id,
        label = "$id $ext",
        mediaUrl = "https://example.com/$id.$ext",
        mimeType = when {
            isAudioOnly && ext == "m4a" -> "audio/mp4"
            isAudioOnly -> "audio/$ext"
            else -> "video/$ext"
        },
        kind = if (isAudioOnly) MediaKind.Audio else MediaKind.Video,
        ext = ext,
        height = height,
        width = null,
        fps = null,
        abr = abr,
        tbr = tbr,
        fileSizeBytes = null,
        fileSizeApprox = false,
        isAudioOnly = isAudioOnly,
        isProgressive = isProgressive,
        isVideoOnly = isVideoOnly,
        mergeAudio = mergeAudio,
    )

    @Test
    fun selectBatchFormat_audioOnlyUsesPairedAudioWhenDirectAudioMissing() {
        val pairedM4a = fmt(id = "140", ext = "m4a", isAudioOnly = true, abr = 128)
        val formats = listOf(
            fmt(id = "18", ext = "mp4", isAudioOnly = false, height = 360),
            fmt(id = "137", ext = "mp4", isAudioOnly = false, isVideoOnly = true, height = 1080, mergeAudio = pairedM4a),
        )

        val chosen = selectBatchFormat(
            formats = formats,
            preset = QualityPreset.BestQuality,
            videoPref = VideoFormatPreference.Any,
            audioPref = AudioFormatPreference.Any,
            preferAudioOnly = true,
        )

        assertNotNull(chosen)
        assertTrue(chosen!!.isAudioOnly)
        assertEquals("140", chosen.formatId)
        val planned = planBatchOutput(chosen, AudioFormatPreference.Any, preferAudioOnly = true)
        assertEquals("m4a", planned.ext)
        assertEquals("audio/mp4", planned.mimeType)
    }

    @Test
    fun planBatchOutput_audioOnlyNeverOutputsMp4EvenForProgressiveFallback() {
        val progressiveMp4 = fmt(id = "18", ext = "mp4", isAudioOnly = false, height = 360)
        val chosen = selectBatchFormat(
            formats = listOf(progressiveMp4),
            preset = QualityPreset.BestQuality,
            videoPref = VideoFormatPreference.Any,
            audioPref = AudioFormatPreference.Any,
            preferAudioOnly = true,
        )

        assertEquals("18", chosen?.formatId)
        val plannedAuto = planBatchOutput(chosen, AudioFormatPreference.Any, preferAudioOnly = true)
        assertEquals("m4a", plannedAuto.ext)
        assertEquals("audio/mp4", plannedAuto.mimeType)
        assertFalse(plannedAuto.isMp3)

        val plannedMp3 = planBatchOutput(chosen, AudioFormatPreference.Mp3, preferAudioOnly = true)
        assertEquals("mp3", plannedMp3.ext)
        assertEquals("audio/mpeg", plannedMp3.mimeType)
        assertTrue(plannedMp3.isMp3)
    }

    @Test
    fun planBatchOutput_normalizesMp4AudioOnlyContainerToM4a() {
        val audioMp4 = fmt(id = "140", ext = "mp4", isAudioOnly = true, abr = 128)
        val planned = planBatchOutput(audioMp4, AudioFormatPreference.Any, preferAudioOnly = true)
        assertEquals("m4a", planned.ext)
        assertEquals("audio/mp4", planned.mimeType)
    }
}
