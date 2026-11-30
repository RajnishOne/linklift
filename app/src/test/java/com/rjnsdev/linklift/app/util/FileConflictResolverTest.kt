package com.rjnsdev.linklift.app.util

import org.junit.Assert.assertEquals
import org.junit.Test

class FileConflictResolverTest {

    @Test
    fun proceedResolutionStoresFileName() {
        val proceed: FileConflictResolution = FileConflictResolution.Proceed("my_video.mp4")
        assertEquals("my_video.mp4", (proceed as FileConflictResolution.Proceed).fileName)
    }
}
