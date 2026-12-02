package com.rjnsdev.linklift.app.util

import com.rjnsdev.linklift.engine.model.*

import android.content.Context
import android.net.Uri
import com.rjnsdev.linklift.engine.model.FileConflictBehavior
import com.rjnsdev.linklift.app.MergeDownloadService

sealed interface FileConflictResolution {
    /** No conflict (or Rename picked a free name): save as [fileName]. */
    data class Proceed(val fileName: String) : FileConflictResolution

    /** File exists and the policy is Skip: don't download. */
    data class Skip(val existingUri: Uri, val message: String) : FileConflictResolution

    /**
     * File exists and the policy is Overwrite. Nothing has been deleted yet: the writer must
     * save the new file first and only then remove [existingUri] (#44), so a failed download
     * never costs the user their original file.
     */
    data class Replace(val fileName: String, val existingUri: Uri) : FileConflictResolution
}

/** Pure outcome of [FileConflictResolver.decide]; free of Android types so it's unit-testable. */
internal sealed interface ConflictDecision {
    data class Proceed(val fileName: String) : ConflictDecision
    data object Skip : ConflictDecision
    data class Replace(val fileName: String) : ConflictDecision
}

object FileConflictResolver {
    private const val MAX_RENAME_ATTEMPTS = 1000

    /**
     * Decides what to do when saving [fileName] into [subfolder]. Has no side effects: it never
     * deletes anything (see [FileConflictResolution.Replace]).
     */
    fun resolve(
        context: Context,
        fileName: String,
        subfolder: String?,
        behavior: FileConflictBehavior,
    ): FileConflictResolution {
        val cleanSubfolder = MergeDownloadService.sanitizeSubfolder(subfolder)
        val existingUri = findExistingMediaFile(context, fileName, cleanSubfolder)
            ?: return FileConflictResolution.Proceed(fileName)
        val decision = decide(fileName, behavior) { candidate ->
            candidate == fileName || findExistingMediaFile(context, candidate, cleanSubfolder) != null
        }
        return when (decision) {
            is ConflictDecision.Proceed -> FileConflictResolution.Proceed(decision.fileName)
            ConflictDecision.Skip -> FileConflictResolution.Skip(
                existingUri = existingUri,
                message = "Skipped $fileName (already exists)",
            )
            is ConflictDecision.Replace -> FileConflictResolution.Replace(decision.fileName, existingUri)
        }
    }

    /** Pure decision logic; [exists] reports whether a file with that name is already saved. */
    internal fun decide(
        fileName: String,
        behavior: FileConflictBehavior,
        exists: (String) -> Boolean,
    ): ConflictDecision {
        if (!exists(fileName)) return ConflictDecision.Proceed(fileName)
        return when (behavior) {
            FileConflictBehavior.Skip -> ConflictDecision.Skip
            FileConflictBehavior.Overwrite -> ConflictDecision.Replace(fileName)
            FileConflictBehavior.Rename -> ConflictDecision.Proceed(nextFreeName(fileName, exists))
        }
    }

    private fun nextFreeName(fileName: String, exists: (String) -> Boolean): String {
        val dotIndex = fileName.lastIndexOf('.')
        val (baseName, extension) = if (dotIndex > 0) {
            fileName.substring(0, dotIndex) to fileName.substring(dotIndex)
        } else {
            fileName to ""
        }
        var counter = 1
        var candidate = "$baseName ($counter)$extension"
        while (exists(candidate) && counter < MAX_RENAME_ATTEMPTS) {
            counter++
            candidate = "$baseName ($counter)$extension"
        }
        return candidate
    }
}
