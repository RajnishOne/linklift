package com.rjnsdev.linklift.app.util

import com.rjnsdev.linklift.app.FileConflictBehavior
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileConflictResolverTest {

    @Test
    fun proceedResolutionStoresFileName() {
        val proceed: FileConflictResolution = FileConflictResolution.Proceed("my_video.mp4")
        assertEquals("my_video.mp4", (proceed as FileConflictResolution.Proceed).fileName)
    }

    @Test
    fun renamePatternSplitsCorrectly() {
        val fileName = "video.mp4"
        val dotIndex = fileName.lastIndexOf('.')
        val (base, ext) = if (dotIndex > 0) fileName.substring(0, dotIndex) to fileName.substring(dotIndex) else fileName to ""
        assertEquals("video", base)
        assertEquals(".mp4", ext)
        assertEquals("video (1).mp4", "$base (1)$ext")
    }
}
