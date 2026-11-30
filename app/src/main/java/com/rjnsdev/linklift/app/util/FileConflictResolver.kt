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
                val dotIndex = fileName.lastIndexOf('.')
                val (baseName, extension) = if (dotIndex > 0) {
                    fileName.substring(0, dotIndex) to fileName.substring(dotIndex)
                } else {
                    fileName to ""
                }
                var counter = 1
                var candidateName = "$baseName ($counter)$extension"
                while (findExistingMediaFile(context, candidateName, cleanSubfolder) != null && counter <= 1000) {
                    counter++
                    candidateName = "$baseName ($counter)$extension"
                }
                FileConflictResolution.Proceed(candidateName)
            }
        }
    }
}
