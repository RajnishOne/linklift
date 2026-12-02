package com.rjnsdev.linklift.engine.download

import com.rjnsdev.linklift.engine.model.*

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import kotlinx.coroutines.CancellationException
import java.io.File
import java.nio.ByteBuffer

/**
 * Muxes a video-only and an audio-only stream into MP4/WebM without re-encoding.
 * No Service/Context dependency (part of the future engine-download module).
 */
object MediaMuxing {

    /** Where [muxFiles] writes: a file path, or an open "rw" descriptor (MediaStore, API 26+). */
    sealed interface MuxOutput {
        class Path(val file: File) : MuxOutput
        class Descriptor(val fd: java.io.FileDescriptor) : MuxOutput
    }

    fun muxFiles(
        videoFile: File,
        audioFile: File,
        output: MuxOutput,
        outputMimeType: String,
        isCancelled: () -> Boolean = { false },
    ) {
        if (output is MuxOutput.Path && output.file.exists()) output.file.delete()

        val containerFormat = when {
            outputMimeType.contains("webm", ignoreCase = true) ->
                MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
            else -> MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
        }
        val muxer = when (output) {
            is MuxOutput.Path -> MediaMuxer(output.file.absolutePath, containerFormat)
            is MuxOutput.Descriptor -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                MediaMuxer(output.fd, containerFormat)
            } else {
                error("Muxing into a file descriptor requires Android 8.0+")
            }
        }
        val videoExtractor = MediaExtractor().apply { setDataSource(videoFile.absolutePath) }
        val audioExtractor = MediaExtractor().apply { setDataSource(audioFile.absolutePath) }

        var success = false
        try {
            val videoTrack = selectTrack(videoExtractor, "video/") ?: error("No video track in downloaded stream")
            val audioTrack = selectTrack(audioExtractor, "audio/") ?: error("No audio track in downloaded stream")

            val audioMime = audioTrack.format.getString(MediaFormat.KEY_MIME).orEmpty()
            if (containerFormat == MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4 && audioMime.contains("opus", ignoreCase = true)) {
                throw IllegalArgumentException("Cannot mux Opus audio ($audioMime) into an MP4 container.")
            }
            if (containerFormat == MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM &&
                (audioMime.contains("mp4a", ignoreCase = true) || audioMime.contains("aac", ignoreCase = true))) {
                throw IllegalArgumentException("Cannot mux AAC audio ($audioMime) into a WebM container.")
            }

            videoExtractor.selectTrack(videoTrack.index)
            audioExtractor.selectTrack(audioTrack.index)

            val outVideoIndex = muxer.addTrack(videoTrack.format)
            val outAudioIndex = muxer.addTrack(audioTrack.format)
            muxer.start()

            val initialBufferSize = maxOf(
                pickBufferSize(videoTrack.format),
                pickBufferSize(audioTrack.format),
                4 * 1024 * 1024 // 4 MB default for high-bitrate / 4K frames
            )

            muxTracksInterleaved(
                videoExtractor = videoExtractor,
                videoTrackIndex = outVideoIndex,
                audioExtractor = audioExtractor,
                audioTrackIndex = outAudioIndex,
                muxer = muxer,
                initialBufferSize = initialBufferSize,
                isCancelled = isCancelled,
            )

            success = true
        } finally {
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
            runCatching {
                if (success) muxer.stop()
                muxer.release()
            }
            // On failure the caller aborts the pending download (deletes the partial output).
            if (!success && output is MuxOutput.Path && output.file.exists()) output.file.delete()
        }
    }

    private data class SelectedTrack(val index: Int, val format: MediaFormat)

    private fun selectTrack(extractor: MediaExtractor, mimePrefix: String): SelectedTrack? {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(mimePrefix, ignoreCase = true)) {
                return SelectedTrack(i, format)
            }
        }
        return null
    }

    private fun pickBufferSize(format: MediaFormat): Int {
        return runCatching {
            format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
        }.getOrDefault(2 * 1024 * 1024)
    }

    private fun muxTracksInterleaved(
        videoExtractor: MediaExtractor,
        videoTrackIndex: Int,
        audioExtractor: MediaExtractor,
        audioTrackIndex: Int,
        muxer: MediaMuxer,
        initialBufferSize: Int,
        isCancelled: () -> Boolean,
    ) {
        var samplesSinceCancelCheck = 0
        // Direct buffers avoid a heap<->native copy on every readSampleData/writeSampleData call.
        var buffer = ByteBuffer.allocateDirect(initialBufferSize.coerceAtLeast(2 * 1024 * 1024))
        val info = MediaCodec.BufferInfo()

        var videoDone = false
        var audioDone = false
        var lastAudioPts = -1L
        var firstVideoPts: Long? = null
        var firstAudioPts: Long? = null

        // Checked before the first sample too: a job cancelled just as muxing starts (or a
        // short file) must not slip through to being published.
        if (isCancelled()) throw CancellationException("Muxing cancelled")

        while (!videoDone || !audioDone) {
            // End of stream is sampleTrackIndex < 0, NOT a negative sampleTime: AAC with encoder
            // priming legitimately starts at a negative timestamp (~-23 ms), and treating that
            // as EOS silently dropped the whole audio track (calculateSamplePts already shifts
            // negative starts to 0).
            if (!videoDone && videoExtractor.sampleTrackIndex < 0) videoDone = true
            if (!audioDone && audioExtractor.sampleTrackIndex < 0) audioDone = true
            if (videoDone && audioDone) break
            val videoPts = if (!videoDone) videoExtractor.sampleTime else Long.MAX_VALUE
            val audioPts = if (!audioDone) audioExtractor.sampleTime else Long.MAX_VALUE

            val writeVideo = if (videoDone) {
                false
            } else if (audioDone) {
                true
            } else {
                videoPts <= audioPts
            }

            val extractor = if (writeVideo) videoExtractor else audioExtractor
            val trackIndex = if (writeVideo) videoTrackIndex else audioTrackIndex

            // getSampleSize() is API 28+; older devices start from the default buffer and grow
            // on demand (same behaviour as before, without relying on NoSuchMethodError).
            val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { extractor.sampleSize.toInt() }.getOrDefault(-1)
            } else {
                -1
            }
            if (needed > 0 && needed > buffer.capacity()) {
                val newCap = maxOf(buffer.capacity() * 2, needed + 512 * 1024)
                buffer = ByteBuffer.allocateDirect(newCap)
            }

            buffer.clear()
            val sampleSize = extractor.readSampleData(buffer, 0)
            if (sampleSize < 0) {
                if (writeVideo) videoDone = true else audioDone = true
                continue
            }

            val rawPts = extractor.sampleTime
            val pts = if (writeVideo) {
                val offset = firstVideoPts ?: run {
                    firstVideoPts = rawPts
                    rawPts
                }
                calculateSamplePts(rawPts, isAudio = false, lastAudioPts = -1L, firstPtsOffset = offset)
            } else {
                val offset = firstAudioPts ?: run {
                    firstAudioPts = rawPts
                    rawPts
                }
                val samplePts = calculateSamplePts(rawPts, isAudio = true, lastAudioPts = lastAudioPts, firstPtsOffset = offset)
                lastAudioPts = samplePts
                samplePts
            }

            info.offset = 0
            info.size = sampleSize
            info.presentationTimeUs = pts
            // MediaExtractor.SAMPLE_FLAG_* and MediaCodec.BUFFER_FLAG_* use different bits: only
            // SYNC (1) == KEY_FRAME (1) lines up. Passing them through raw would turn
            // SAMPLE_FLAG_PARTIAL_FRAME (4) into BUFFER_FLAG_END_OF_STREAM (4) for the muxer.
            info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                MediaCodec.BUFFER_FLAG_KEY_FRAME
            } else {
                0
            }

            buffer.position(0)
            buffer.limit(sampleSize)

            muxer.writeSampleData(trackIndex, buffer, info)
            extractor.advance()
            // Muxing a 4K file takes a while; let a user cancel stop it (and the caller then
            // discards the partial output) instead of publishing after the fact.
            if (++samplesSinceCancelCheck >= 256) {
                samplesSinceCancelCheck = 0
                if (isCancelled()) throw CancellationException("Muxing cancelled")
            }
        }
    }

    /** Normalised PTS for a sample; video keeps container PTS order (B-frames, #15). */
    fun calculateSamplePts(
        rawPts: Long,
        isAudio: Boolean,
        lastAudioPts: Long = -1L,
        firstPtsOffset: Long = 0L,
    ): Long {
        val normalizedPts = if (firstPtsOffset < 0L) {
            maxOf(rawPts - firstPtsOffset, 0L)
        } else {
            maxOf(rawPts, 0L)
        }
        return if (isAudio) {
            if (normalizedPts <= lastAudioPts) lastAudioPts + 1L else normalizedPts
        } else {
            // Video frames (especially H.264 / H.265 with B-frames) arrive in decode order (DTS).
            // Their presentation timestamps (PTS) are naturally non-monotonic.
            // We must preserve the original container presentation timestamps to prevent frame judder and stutter.
            normalizedPts
        }
    }
}
