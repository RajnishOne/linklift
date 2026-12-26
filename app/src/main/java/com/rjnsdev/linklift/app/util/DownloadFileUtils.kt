package com.rjnsdev.linklift.app.util

import com.rjnsdev.linklift.engine.download.*

import com.rjnsdev.linklift.engine.model.*

import com.rjnsdev.linklift.engine.util.*

import com.rjnsdev.linklift.app.*

import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

internal fun shareDownloadedFile(
    context: Context,
    localUri: String?,
    mimeType: String?,
    title: String? = null,
) {
    if (localUri.isNullOrBlank()) {
        Toast.makeText(context, "File path is unavailable to share.", Toast.LENGTH_SHORT).show()
        return
    }

    runCatching {
        val resolvedUri = resolvableDownloadedUri(context, localUri)
        val resolvedMime = resolveDownloadedMimeType(context, resolvedUri, mimeType) ?: "*/*"

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = resolvedMime
            putExtra(Intent.EXTRA_STREAM, resolvedUri)
            clipData = ClipData.newRawUri("media", resolvedUri)
            if (!title.isNullOrBlank()) {
                putExtra(Intent.EXTRA_SUBJECT, title)
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        val chooser = Intent.createChooser(shareIntent, "Share ${title ?: "media"}").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }.onFailure { e ->
        Toast.makeText(
            context,
            "Unable to share file: ${e.localizedMessage ?: "Unknown error"}",
            Toast.LENGTH_SHORT,
        ).show()
    }
}

internal fun copyTextToClipboard(
    context: Context,
    text: String,
    label: String = "Link",
) {
    if (text.isBlank()) return
    runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = ClipData.newPlainText(label, text)
        clipboard?.setPrimaryClip(clip)
        Toast.makeText(context, "$label copied to clipboard", Toast.LENGTH_SHORT).show()
    }.onFailure {
        Toast.makeText(context, "Failed to copy $label", Toast.LENGTH_SHORT).show()
    }
}

internal fun openDownloadedFile(context: Context, localUri: String, mimeType: String?) {
    val resolvedUri = resolvableDownloadedUri(context, localUri)
    val resolvedMimeType = resolveDownloadedMimeType(context, resolvedUri, mimeType)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        if (resolvedMimeType != null) {
            setDataAndType(resolvedUri, resolvedMimeType)
        } else {
            data = resolvedUri
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    runCatching {
        context.startActivity(Intent.createChooser(intent, "Open file").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }.onFailure {
        Toast.makeText(context, "Couldn't open this file outside LinkLift.", Toast.LENGTH_SHORT).show()
    }
}

internal fun isDownloadedMediaAvailable(context: Context, localUri: String?): Boolean {
    if (localUri.isNullOrBlank()) return false

    val trimmed = localUri.trim()
    val uri = when {
        trimmed.startsWith("/") -> Uri.fromFile(File(trimmed))
        else -> Uri.parse(trimmed)
    }

    return when (uri.scheme?.lowercase(Locale.ROOT)) {
        "file" -> {
            val path = uri.path
            if (path != null && runCatching {
                val f = File(path)
                f.exists() && f.length() > 0L
            }.getOrDefault(false)) {
                true
            } else {
                runCatching {
                    val resolved = resolvableDownloadedUri(context, trimmed)
                    context.contentResolver.openFileDescriptor(resolved, "r")?.use { pfd ->
                        pfd.statSize != 0L
                    } ?: context.contentResolver.openInputStream(resolved)?.use { true }
                    ?: false
                }.getOrDefault(false)
            }
        }
        "content" -> runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                pfd.statSize != 0L
            } ?: context.contentResolver.openInputStream(uri)?.use { true }
            ?: false
        }.getOrDefault(false)
        else -> false
    }
}

internal fun resolvableDownloadedUri(context: Context, localUri: String): Uri {
    val trimmed = localUri.trim()
    val uri = when {
        trimmed.startsWith("/") -> Uri.fromFile(File(trimmed))
        else -> Uri.parse(trimmed)
    }
    if (!uri.scheme.equals("file", ignoreCase = true)) return uri

    val filePath = uri.path ?: return uri
    return runCatching {
        FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            File(filePath),
        )
    }.getOrDefault(uri)
}

internal fun resolveDownloadedMimeType(
    context: Context,
    uri: Uri,
    mimeType: String?,
): String? {
    val normalizedMimeType = mimeType?.takeIf { it.isNotBlank() && it != "*/*" }
    if (normalizedMimeType != null) return normalizedMimeType

    context.contentResolver.getType(uri)?.let { return it }

    val extension = MimeTypeMap.getFileExtensionFromUrl(uri.toString())
        .orEmpty()
        .lowercase(Locale.ROOT)
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
}

internal fun extractSubfolderFromUriString(uriString: String?): String? {
    if (uriString.isNullOrBlank()) return null
    return runCatching {
        val trimmed = uriString.trim()
        val rawPath = runCatching { java.net.URI(trimmed).path }.getOrNull()
            ?: runCatching { Uri.parse(trimmed).path }.getOrNull()
            ?: trimmed
        val decoded = runCatching { java.net.URLDecoder.decode(rawPath, "UTF-8") }.getOrDefault(rawPath)
        val marker = "LinkLift/"
        val index = decoded.indexOf(marker)
        if (index != -1) {
            val afterMarker = decoded.substring(index + marker.length).trimStart('/')
            if (afterMarker.contains('/')) {
                val subfolder = afterMarker.substringBeforeLast('/')
                MergeDownloadService.sanitizeSubfolder(subfolder).takeIf { it.isNotBlank() }
            } else {
                null
            }
        } else {
            null
        }
    }.getOrNull()
}

internal fun findExistingBatchEntryFile(
    context: Context?,
    title: String,
    sourceUrl: String,
    isAudioOnly: Boolean,
    subfolder: String? = null,
): Uri? {
    if (title.isBlank()) return null
    val candidateExts = if (isAudioOnly) {
        listOf("mp3", "m4a", "opus", "webm", "aac")
    } else {
        listOf("mp4", "webm", "mkv")
    }
    for (ext in candidateExts) {
        val candidateName = buildSafeFileName(title, ext, sourceUrl)
        val uri = findExistingMediaFile(context, candidateName, subfolder, LinkLiftDownloadFolder)
        if (uri != null) {
            return uri
        }
    }
    return null
}

internal data class BatchStorageEstimate(
    /** Estimated final output size of the selected items. */
    val estimatedBytes: Long,
    val knownDurationCount: Int,
    val selectedCount: Int,
    /** Estimated peak need, including temporary merge space for video downloads. */
    val peakBytes: Long = estimatedBytes,
) {
    /** True when some selected entries had no duration and were extrapolated from the average. */
    val isPartial: Boolean get() = knownDurationCount < selectedCount

    /** True when at least half of the selected entries had a known duration. */
    val isReliable: Boolean get() = knownDurationCount * 2 >= selectedCount
}

/** Extra space needed on top of the output for temporary video+audio merge files (1.0 = none). */
internal const val VIDEO_MERGE_TEMP_FACTOR = 1.25

/** Free space that should remain after downloading before we start warning. */
internal const val BATCH_STORAGE_HEADROOM_BYTES = 100L * 1024L * 1024L

internal fun estimateBatchBitrateKbps(
    audioOnly: Boolean,
    qualityPreset: QualityPreset,
): Int {
    // TODO: follow the target-audio-quality preference once it exists.
    if (audioOnly) return 160
    return when (qualityPreset) {
        // Conservative: 4K/8K sources can be far larger than 1080p.
        QualityPreset.BestQuality, QualityPreset.AskEveryTime -> 12000
        QualityPreset.Res1080p -> 3500
        QualityPreset.Res720p -> 1800
        QualityPreset.Res480p -> 900
        QualityPreset.Res360p, QualityPreset.SmallestFile -> 450
    }
}

internal fun estimateBatchStorageBytes(
    entries: List<LinkBatchEntry>,
    selectedIndices: Set<Int>,
    audioOnly: Boolean,
    qualityPreset: QualityPreset,
): BatchStorageEstimate? {
    if (selectedIndices.isEmpty() || entries.isEmpty()) return null
    var knownCount = 0
    var knownDurationMs = 0L
    var selectedCount = 0
    for (idx in selectedIndices) {
        val entry = entries.getOrNull(idx) ?: continue
        selectedCount++
        val dur = entry.durationMs
        if (dur != null && dur > 0L) {
            knownCount++
            knownDurationMs += dur
        }
    }
    if (selectedCount == 0 || knownCount == 0 || knownDurationMs <= 0L) return null

    val avgDurationMs = knownDurationMs.toDouble() / knownCount.toDouble()
    val totalDurationSec = (avgDurationMs * selectedCount) / 1000.0
    val bitrateKbps = estimateBatchBitrateKbps(audioOnly, qualityPreset)
    val bytes = ((totalDurationSec * bitrateKbps * 1000.0) / 8.0).toLong().coerceAtLeast(1L)
    val peak = if (audioOnly) bytes else (bytes * VIDEO_MERGE_TEMP_FACTOR).toLong()
    return BatchStorageEstimate(
        estimatedBytes = bytes,
        knownDurationCount = knownCount,
        selectedCount = selectedCount,
        peakBytes = peak,
    )
}

internal fun isBatchStorageLow(
    estimatedBytes: Long,
    availableBytes: Long?,
    headroomBytes: Long = BATCH_STORAGE_HEADROOM_BYTES,
): Boolean {
    if (availableBytes == null || estimatedBytes <= 0L) return false
    return estimatedBytes > availableBytes || (availableBytes - estimatedBytes) < headroomBytes
}

/**
 * Free bytes on the volume downloads are written to. LinkLift saves through MediaStore into the
 * primary shared Downloads folder (no user-selected SAF tree), so that volume is measured.
 * Returns null when it cannot be resolved so no warning is shown.
 */
@Suppress("DEPRECATION")
internal fun getAvailableDownloadStorageBytes(context: Context): Long? {
    val downloadsDir = runCatching {
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    }.getOrNull()?.takeIf { it.exists() } ?: return null
    return runCatching { StatFs(downloadsDir.path).availableBytes }.getOrNull()
}

private const val MAX_SUBFOLDER_LENGTH = 80
/** Matches only what [buildPlaylistItemFileTitle] writes, so "10-minute workout" is not a number. */
private val PLAYLIST_NUMBER_PREFIX_REGEX = Regex("""^(\d{3,})(?: - |$)""")

internal fun extractPlaylistNumberPrefix(nameOrTitle: String?): String? {
    if (nameOrTitle.isNullOrBlank()) return null
    return PLAYLIST_NUMBER_PREFIX_REGEX.find(nameOrTitle.trim())?.groupValues?.get(1)
}

/**
 * Title for a retried download: [title] with the playlist number of [previousName] (the failed
 * download's title, or its file name without extension). Null when [previousName] has no number.
 */
internal fun applyPlaylistNumberPrefix(
    title: String,
    previousName: String?,
): String? {
    val prefix = extractPlaylistNumberPrefix(previousName) ?: return null
    val cleanPrevious = previousName.orEmpty().trim()
    val cleanTitle = title.trim()
    if (cleanTitle.isBlank()) return cleanPrevious
    // The number can belong to the video's own title ("2024 - Recap"). It was added by us only if
    // the previous name repeats it ("001 - 001 - Intro").
    val previousRemainder = cleanPrevious.removePrefix(prefix).removePrefix(" - ")
    val numberIsFromTitle = extractPlaylistNumberPrefix(cleanTitle) == prefix &&
        extractPlaylistNumberPrefix(previousRemainder) != prefix
    return if (numberIsFromTitle) cleanTitle else "$prefix - $cleanTitle"
}

internal fun formatPlaylistEntryNumberPrefix(
    zeroBasedIndex: Int,
    totalEntries: Int,
): String {
    val safeIndex = zeroBasedIndex.coerceAtLeast(0)
    // Fixed minimum width of 3 so the prefix does not change when the playlist item limit changes
    // (that would break Skip/Rename matching of already-downloaded files). Grows only above 999.
    val digits = maxOf(3, totalEntries.coerceAtLeast(1).toString().length)
    return (safeIndex + 1).toString().padStart(digits, '0')
}

internal fun buildPlaylistItemFileTitle(
    title: String,
    zeroBasedIndex: Int,
    totalEntries: Int,
    includeNumberPrefix: Boolean,
): String {
    val cleanTitle = title.trim()
    if (!includeNumberPrefix) return cleanTitle
    val prefix = formatPlaylistEntryNumberPrefix(zeroBasedIndex, totalEntries)
    return if (cleanTitle.isBlank()) prefix else "$prefix - $cleanTitle"
}

internal fun sanitizePlaylistFolderSegment(title: String?): String {
    if (title.isNullOrBlank()) return ""
    val singleSegment = title.replace('/', '_').replace('\\', '_')
    return MergeDownloadService.sanitizeSubfolder(singleSegment)
        .trimEnd('.', '_', ' ')
}

internal fun buildEffectiveBatchSubfolder(
    baseSubfolder: String,
    playlistTitle: String?,
    usePlaylistSubfolder: Boolean,
): String {
    val cleanBase = MergeDownloadService.sanitizeSubfolder(baseSubfolder)
    if (!usePlaylistSubfolder) return cleanBase
    val playlistSegment = sanitizePlaylistFolderSegment(playlistTitle)
    if (playlistSegment.isBlank()) return cleanBase
    if (cleanBase.isBlank()) return playlistSegment

    // Whole path (base + "/" + segment) must stay within the 80 char sanitizeSubfolder limit.
    val maxSegmentLen = MAX_SUBFOLDER_LENGTH - cleanBase.length - 1
    if (maxSegmentLen < 1) return cleanBase
    val fittedSegment = playlistSegment.take(maxSegmentLen).trimEnd('.', '_', ' ')
    if (fittedSegment.isBlank()) return cleanBase
    return "$cleanBase/$fittedSegment"
}

/** Single bitrate (kbps) used for every comparison; 0 when the source reports none. */
private fun audioBitrateKbps(f: MediaFormat): Int = (f.abr ?: f.tbr ?: 0).coerceAtLeast(0)

/**
 * Picks the audio-only source stream for [audioPref] / [audioQuality].
 *
 * MP3 is never a source format on the supported sites: it is produced by re-encoding, so for
 * [AudioFormatPreference.Mp3] every stream is a candidate and the choice only decides which source
 * gets re-encoded (best: highest bitrate; High/Medium: the lowest stream that still reaches the
 * target, so we do not encode above what the source holds; smallest: lowest bitrate).
 */
internal fun chooseAudioFormatForQuality(
    audioFormats: List<MediaFormat>,
    audioPref: AudioFormatPreference = AudioFormatPreference.Any,
    audioQuality: AudioQualityPreset = AudioQualityPreset.BestQuality,
): MediaFormat? {
    if (audioFormats.isEmpty()) return null
    fun matchesAudioPref(format: MediaFormat): Boolean = when (audioPref) {
        AudioFormatPreference.Any, AudioFormatPreference.Mp3 -> true
        AudioFormatPreference.M4a -> format.ext.equals("m4a", ignoreCase = true)
        AudioFormatPreference.Opus -> format.ext.equals("webm", ignoreCase = true) || format.ext.equals("opus", ignoreCase = true)
    }

    val pool = audioFormats.filter(::matchesAudioPref).ifEmpty { audioFormats }
    val isMp3 = audioPref == AudioFormatPreference.Mp3

    return when (audioQuality) {
        AudioQualityPreset.BestQuality -> pool.maxByOrNull { audioBitrateKbps(it) }
        AudioQualityPreset.SmallestFile -> {
            // Sizes are only comparable when every candidate reports one; otherwise fall back to
            // bitrate so a stream with a known size is not preferred over one with an unknown size.
            if (pool.all { (it.fileSizeBytes ?: 0L) > 0L }) {
                pool.minByOrNull { it.fileSizeBytes ?: Long.MAX_VALUE }
            } else {
                pool.minByOrNull { audioBitrateKbps(it).takeIf { b -> b > 0 } ?: Int.MAX_VALUE }
            }
        }
        AudioQualityPreset.High, AudioQualityPreset.Medium -> {
            val target = audioQuality.targetBitrateKbps ?: 192
            val withBitrate = pool.filter { audioBitrateKbps(it) > 0 }
            if (isMp3) {
                val adequate = withBitrate.filter { audioBitrateKbps(it) >= target }
                adequate.minByOrNull { audioBitrateKbps(it) }
                    ?: withBitrate.maxByOrNull { audioBitrateKbps(it) }
            } else {
                val atOrBelow = withBitrate.filter { audioBitrateKbps(it) <= target }
                if (atOrBelow.isNotEmpty()) {
                    atOrBelow.maxByOrNull { audioBitrateKbps(it) }
                } else {
                    withBitrate.minByOrNull { audioBitrateKbps(it) }
                }
            }
        }
    } ?: pool.first()
}

/**
 * Audio-only pick shared by every flow (batch, preview filter, retry). The quality preset can only
 * steer the choice when the source offers audio-only streams. Otherwise (muxed/progressive only)
 * [fallback] decides; the preset then still applies to the MP3 bitrate at conversion time.
 */
internal fun chooseAudioOnlyFormat(
    formats: List<MediaFormat>,
    audioPref: AudioFormatPreference,
    audioQuality: AudioQualityPreset,
    fallback: () -> MediaFormat?,
): MediaFormat? {
    val audioOnly = formats.filter { it.isAudioOnly }
    return if (audioOnly.isNotEmpty()) chooseAudioFormatForQuality(audioOnly, audioPref, audioQuality) else fallback()
}

internal fun selectBatchFormat(
    formats: List<MediaFormat>,
    preset: QualityPreset,
    videoPref: VideoFormatPreference,
    audioPref: AudioFormatPreference,
    preferAudioOnly: Boolean,
): MediaFormat? {
    if (!preferAudioOnly) {
        return chooseFormatForPreset(
            formats = formats,
            preset = preset,
            videoPref = videoPref,
            audioPref = audioPref,
            preferAudioOnly = false,
        )
    }

    val directAudio = formats.filter { it.isAudioOnly }
    if (directAudio.isNotEmpty()) {
        return chooseAudioFormat(directAudio, audioPref)
    }

    val pairedAudio = formats.mapNotNull { it.mergeAudio }.distinctBy { it.formatId }
    if (pairedAudio.isNotEmpty()) {
        return chooseAudioFormat(pairedAudio, audioPref)
    }

    // Last resort: a muxed (non video-only) format whose audio track gets extracted.
    // Video-only formats have no audio to extract, so return null when nothing else exists.
    val candidates = formats.filter { !it.isVideoOnly && !it.isAudioOnly }
    if (candidates.isEmpty()) return null
    // Compare one unit across all candidates: real size when every candidate reports it,
    // otherwise bitrate, then height.
    return if (candidates.all { it.fileSizeBytes != null }) {
        candidates.minByOrNull { it.fileSizeBytes!! }
    } else {
        candidates.minWithOrNull(
            compareBy<MediaFormat> { it.tbr ?: Int.MAX_VALUE }
                .thenBy { it.height ?: Int.MAX_VALUE },
        )
    }
}

/**
 * Whether a batch item must go through MergeDownloadService. In audio-only mode this is only
 * required when audio has to be extracted from a video container or the container renamed;
 * plain direct-audio formats keep the normal routing.
 */
internal fun shouldUseMergeServiceForBatch(
    chosen: MediaFormat?,
    sourceUrl: String,
    audioPref: AudioFormatPreference,
    preferAudioOnly: Boolean,
): Boolean {
    if (chosen == null) return false
    if (preferAudioOnly) {
        val needsExtraction = !chosen.isAudioOnly && chosen.mergeAudio == null
        val needsContainerChange = chosen.isAudioOnly && chosen.ext.equals("mp4", ignoreCase = true)
        if (needsExtraction || needsContainerChange) return true
    }
    return shouldDownloadWithMergeService(
        format = chosen,
        sourceUrl = sourceUrl,
        audioPref = audioPref,
    )
}

internal fun planBatchOutput(
    format: MediaFormat?,
    audioPref: AudioFormatPreference,
    preferAudioOnly: Boolean,
): PlannedOutput {
    if (preferAudioOnly) {
        if (format == null) {
            val mp3 = audioPref == AudioFormatPreference.Mp3
            return PlannedOutput(if (mp3) "mp3" else "m4a", if (mp3) "audio/mpeg" else "audio/mp4", mp3)
        }
        val mp3 = format.ext.equals("mp3", ignoreCase = true) || audioPref == AudioFormatPreference.Mp3
        if (mp3) {
            return PlannedOutput(ext = "mp3", mimeType = "audio/mpeg", isMp3 = true)
        }
        if (!format.isAudioOnly || format.ext.equals("mp4", ignoreCase = true)) {
            return PlannedOutput(ext = "m4a", mimeType = "audio/mp4", isMp3 = false)
        }
        return planMergeOutput(format, audioPref)
    }
    return if (format != null) {
        planMergeOutput(format, audioPref)
    } else {
        PlannedOutput("mp4", "video/mp4", false)
    }
}

