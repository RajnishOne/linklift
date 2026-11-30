package com.rjnsdev.linklift.app.util

import android.content.Context
import android.net.Uri
import com.rjnsdev.linklift.app.FileConflictBehavior
import com.rjnsdev.linklift.app.MergeDownloadService

sealed interface FileConflictResolution {
    data class Proceed(val fileName: String) : FileConflictResolution
    data class Skip(val existingUri: Uri, val message: String) : FileConflictResolution
}

object FileConflictResolver {
    fun resolve(
        context: Context,
        fileName: String,
        subfolder: String?,
        behavior: FileConflictBehavior,
    ): FileConflictResolution {
        val cleanSubfolder = MergeDownloadService.sanitizeSubfolder(subfolder)
        val existingUri = findExistingMediaFile(context, fileName, cleanSubfolder)
            ?: return FileConflictResolution.Proceed(fileName)

        return when (behavior) {
            FileConflictBehavior.Skip -> {
                FileConflictResolution.Skip(
                    existingUri = existingUri,
                    message = "Skipped $fileName (already exists)",
                )
            }
            FileConflictBehavior.Overwrite -> {
                deleteDownloadedPhysicalFile(context, existingUri.toString())
                FileConflictResolution.Proceed(fileName)
            }
            FileConflictBehavior.Rename -> {
                FileConflictResolution.Proceed(fileName)
            }
        }
    }
}
