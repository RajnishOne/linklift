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
