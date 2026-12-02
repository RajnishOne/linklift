package com.rjnsdev.linklift.engine.download


import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #53: merge jobs need the streams plus the output (~2x media size) and a small margin. */
class FreeSpaceRequirementTest {

    private val margin = 20L * 1024 * 1024

    @Test
    fun requiresTwiceTheMediaPlusMargin() {
        assertEquals((100L + 50L) * 2 + margin, requiredFreeBytes(videoSize = 100L, audioSize = 50L))
    }

    @Test
    fun singleKnownStreamStillCounts() {
        assertEquals(800L * 2 + margin, requiredFreeBytes(videoSize = 0L, audioSize = 800L))
    }

    @Test
    fun unknownSizesNeverBlockADownload() {
        assertNull(requiredFreeBytes(videoSize = 0L, audioSize = 0L))
        assertNull(requiredFreeBytes(videoSize = -1L, audioSize = -1L))
    }
}
