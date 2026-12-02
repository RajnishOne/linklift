package com.rjnsdev.linklift.engine.download

import android.os.Environment
import java.io.File

/**
 * Where an app saves downloads: Download/<rootName>[/<subfolder>]. LinkLift uses "LinkLift";
 * other apps built on the engine pass their own name.
 */
data class DownloadFolder(val rootName: String) {
    init {
        require(rootName.isNotBlank() && '/' !in rootName) { "rootName must be a single folder name" }
    }

    /** MediaStore RELATIVE_PATH (Android 10+), without a trailing slash. */
    fun relativePath(subfolder: String?): String {
        val clean = sanitizeSubfolder(subfolder)
        val base = "${Environment.DIRECTORY_DOWNLOADS}/$rootName"
        return if (clean.isBlank()) base else "$base/$clean"
    }

    /** Public directory for direct file access (Android 9 and lower). */
    @Suppress("DEPRECATION")
    fun legacyDirectory(subfolder: String?): File {
        val clean = sanitizeSubfolder(subfolder)
        val base = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), rootName)
        return if (clean.isBlank()) base else File(base, clean)
    }

    companion object {
        /** Makes a user-chosen subfolder safe for MediaStore paths and file systems. */
        fun sanitizeSubfolder(name: String?): String {
            if (name.isNullOrBlank()) return ""
            return name.trim()
                .trim('/', '\\', '.')
                .replace(Regex("""[\\:*?"<>|]+"""), "_")
                .replace(Regex("""/+"""), "/")
                .take(80)
        }
    }
}
