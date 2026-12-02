package com.rjnsdev.linklift.app.util

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.rjnsdev.linklift.app.MergeDownloadService
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/**
 * Writes finished downloads into Downloads/LinkLift: MediaStore on Android 10+, files on 9 and
 * lower. Supports writing straight from the muxer (#53) and safe replacement (#44).
 * Extracted from MergeDownloadService so it can be instrumented-tested and moved into the
 * engine-download module.
 */
internal class DownloadPublisher(private val context: Context) {

    /**
     * A download being written into Downloads/LinkLift that isn't visible under its final name
     * yet. Write into it ([MediaStoreEntry.openForWrite] / [LegacyFile.tempFile]), then
     * [commitDownload] or [abortDownload]. Lets the muxer write straight into the destination
     * instead of a cache file that is copied afterwards (#53).
     */
    sealed interface PendingDownload {
        val fileName: String
        val mimeType: String
        val replacing: Uri?

        /** Android 10+: an IS_PENDING MediaStore row, invisible to other apps until committed. */
        class MediaStoreEntry(
            val uri: Uri,
            override val fileName: String,
            override val mimeType: String,
            override val replacing: Uri?,
        ) : PendingDownload

        /** Android 9 and lower: a hidden temp file next to the final one, renamed on commit. */
        class LegacyFile(
            val tempFile: File,
            val target: File,
            override val fileName: String,
            override val mimeType: String,
            override val replacing: Uri?,
        ) : PendingDownload
    }

    private fun openDownload(
        fileName: String,
        mimeType: String,
        description: String,
        subfolder: String?,
        replacing: Uri?,
    ): PendingDownload = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        openMediaStoreDownload(fileName, mimeType, description, subfolder, replacing)
    } else {
        openLegacyDownload(fileName, mimeType, subfolder, replacing)
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun openMediaStoreDownload(
        fileName: String,
        mimeType: String,
        description: String,
        subfolder: String?,
        replacing: Uri?,
    ): PendingDownload.MediaStoreEntry {
        val clean = MergeDownloadService.sanitizeSubfolder(subfolder)
        val relativePath = if (clean.isBlank()) {
            "${Environment.DIRECTORY_DOWNLOADS}/LinkLift"
        } else {
            "${Environment.DIRECTORY_DOWNLOADS}/LinkLift/$clean"
        }
        val values = ContentValues().apply {
            // While replacing, use a temp name so the original keeps its name until commit (#44).
            put(MediaStore.Downloads.DISPLAY_NAME, if (replacing != null) pendingTempName(fileName, hidden = false) else fileName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            if (description.isNotBlank()) {
                put(MediaStore.MediaColumns.TITLE, description.take(120))
            }
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = context.contentResolver.insert(collection, values)
            ?: error("MediaStore refused the Downloads entry for $fileName")
        return PendingDownload.MediaStoreEntry(uri, fileName, mimeType, replacing)
    }

    @Suppress("DEPRECATION")
    private fun openLegacyDownload(
        fileName: String,
        mimeType: String,
        subfolder: String?,
        replacing: Uri?,
    ): PendingDownload.LegacyFile {
        val clean = MergeDownloadService.sanitizeSubfolder(subfolder)
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val baseDir = File(dir, "LinkLift")
        val targetDir = if (clean.isBlank()) baseDir else File(baseDir, clean)
        if (!targetDir.exists()) {
            val created = targetDir.mkdirs()
            if (!created && !targetDir.exists()) {
                throw IOException("Failed to create download directory: ${targetDir.absolutePath}")
            }
        }
        val temp = File(targetDir, pendingTempName(fileName, hidden = true))
        if (temp.exists()) temp.delete()
        return PendingDownload.LegacyFile(temp, File(targetDir, fileName), fileName, mimeType, replacing)
    }

    /** Makes a fully written download visible under its final name (safe replace, #44). */
    private fun commitDownload(pending: PendingDownload): Uri = when (pending) {
        is PendingDownload.MediaStoreEntry -> commitMediaStoreDownload(pending)
        is PendingDownload.LegacyFile -> commitLegacyDownload(pending)
    }

    private fun commitMediaStoreDownload(pending: PendingDownload.MediaStoreEntry): Uri {
        val resolver = context.contentResolver
        val values = ContentValues()
        if (pending.replacing != null) {
            // New file is complete: now remove the old one and take over its name.
            deleteReplacedFile(pending.replacing)
            values.put(MediaStore.Downloads.DISPLAY_NAME, pending.fileName)
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            val renamed = runCatching { resolver.update(pending.uri, values, null, null) > 0 }.getOrDefault(false)
            if (renamed) return pending.uri
            // Couldn't take the name (old file still there): publish under a unique name.
            values.clear()
            values.put(MediaStore.Downloads.DISPLAY_NAME, keepBothName(pending.fileName))
        }
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        resolver.update(pending.uri, values, null, null)
        return pending.uri
    }

    private fun commitLegacyDownload(pending: PendingDownload.LegacyFile): Uri {
        var target = pending.target
        if (pending.replacing != null) deleteReplacedFile(pending.replacing)
        if ((pending.replacing != null && target.exists()) || !pending.tempFile.renameTo(target)) {
            // Original couldn't be removed (or rename failed): keep both rather than lose either.
            target = File(target.parentFile, keepBothName(pending.fileName))
            if (!pending.tempFile.renameTo(target)) target = pending.tempFile
        }
        runCatching {
            MediaScannerConnection.scanFile(
                context,
                arrayOf(target.absolutePath),
                arrayOf(pending.mimeType),
                null,
            )
        }
        return Uri.fromFile(target)
    }

    /** Discards a pending download (failure or cancellation); the original file is untouched. */
    private fun abortDownload(pending: PendingDownload) {
        runCatching {
            when (pending) {
                is PendingDownload.MediaStoreEntry ->
                    context.contentResolver.delete(pending.uri, null, null)
                is PendingDownload.LegacyFile -> pending.tempFile.delete()
            }
        }
    }

    /** Runs [write] against a freshly opened destination, committing on success. */
    private inline fun writeDownload(
        fileName: String,
        mimeType: String,
        description: String,
        subfolder: String?,
        replacing: Uri?,
        write: (PendingDownload) -> Unit,
    ): Uri {
        val pending = openDownload(fileName, mimeType, description, subfolder, replacing)
        try {
            write(pending)
            return commitDownload(pending)
        } catch (error: Throwable) {
            abortDownload(pending)
            throw error
        }
    }

    /** Copies an already-complete file (single stream, MP3, sidecars) into Downloads/LinkLift. */
    fun publishToDownloads(
        source: File,
        fileName: String,
        mimeType: String,
        description: String,
        subfolder: String? = null,
        replacing: Uri? = null,
    ): Uri = writeDownload(fileName, mimeType, description, subfolder, replacing) { pending ->
        when (pending) {
            is PendingDownload.MediaStoreEntry ->
                context.contentResolver.openOutputStream(pending.uri)?.use { out ->
                    FileInputStream(source).use { input -> input.copyTo(out) }
                } ?: error("Couldn't open output stream for $fileName")
            is PendingDownload.LegacyFile ->
                FileInputStream(source).use { input ->
                    FileOutputStream(pending.tempFile).use { out -> input.copyTo(out) }
                }
        }
    }

    /**
     * Muxes [videoFile] + [audioFile] straight into Downloads/LinkLift (#53). Previously the muxer
     * wrote a full-size cache file that was then copied: one extra full write, ~1.5x peak space.
     */
    fun publishMuxed(
        videoFile: File,
        audioFile: File,
        fileName: String,
        mimeType: String,
        description: String,
        subfolder: String?,
        replacing: Uri?,
        isCancelled: () -> Boolean,
    ): Uri = writeDownload(fileName, mimeType, description, subfolder, replacing) { pending ->
        when (pending) {
            is PendingDownload.MediaStoreEntry ->
                // MP4/WebM muxers seek back to write headers, so the descriptor must be "rw".
                context.contentResolver.openFileDescriptor(pending.uri, "rw")?.use { pfd ->
                    MediaMuxing.muxFiles(videoFile, audioFile, MediaMuxing.MuxOutput.Descriptor(pfd.fileDescriptor), mimeType, isCancelled)
                } ?: error("Couldn't open $fileName for writing")
            is PendingDownload.LegacyFile ->
                MediaMuxing.muxFiles(videoFile, audioFile, MediaMuxing.MuxOutput.Path(pending.tempFile), mimeType, isCancelled)
        }
    }

    /**
     * Name used while a download is being written, so nothing (in particular an original being
     * replaced) is disturbed until it's complete. Legacy files get a leading dot (hidden);
     * MediaStore entries are already invisible while IS_PENDING, and MediaStore may rewrite
     * leading dots, so they don't use one.
     */
    private fun pendingTempName(fileName: String, hidden: Boolean): String =
        (if (hidden) ".linklift-pending-" else "linklift-pending-") + fileName

    /** `video.final.mp4` -> `video.final (new).mp4`: used only if the old file can't be removed. */
    private fun keepBothName(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        return if (dot > 0) fileName.substring(0, dot) + " (new)" + fileName.substring(dot) else "$fileName (new)"
    }

    /**
     * Deletes the file being replaced. Called only after the new file is completely written.
     * If deletion fails (e.g. the file is owned by another app), the new file simply keeps a
     * unique name: the user ends up with both files, never with neither.
     */
    private fun deleteReplacedFile(existing: Uri): Boolean =
        runCatching { deleteDownloadedPhysicalFile(context, existing.toString()) }
            .getOrDefault(false)
}
