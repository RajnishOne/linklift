package com.rjnsdev.linklift.app

import com.rjnsdev.linklift.app.util.estimateBatchBitrateKbps
import com.rjnsdev.linklift.app.util.estimateBatchStorageBytes
import com.rjnsdev.linklift.app.util.isBatchStorageLow
import com.rjnsdev.linklift.engine.model.LinkBatchEntry
import com.rjnsdev.linklift.engine.model.QualityPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchStorageEstimateTest {

    @Test
    fun estimateBatchStorageBytes_returnsNullWhenNoSelectionOrNoDurations() {
        val entries = listOf(
            LinkBatchEntry(sourceUrl = "https://example.com/1", title = "No duration", durationMs = null),
        )
        assertNull(estimateBatchStorageBytes(entries, emptySet(), audioOnly = false, QualityPreset.Res720p))
        assertNull(estimateBatchStorageBytes(entries, setOf(0), audioOnly = false, QualityPreset.Res720p))
    }

    @Test
    fun estimateBatchStorageBytes_scalesByQualityAndAudioOnly() {
        val entries = listOf(
            LinkBatchEntry(sourceUrl = "https://example.com/1", title = "One", durationMs = 600_000L), // 10 min
            LinkBatchEntry(sourceUrl = "https://example.com/2", title = "Two", durationMs = 600_000L), // 10 min
        )
        val hd = estimateBatchStorageBytes(entries, setOf(0, 1), audioOnly = false, QualityPreset.Res1080p)
        val sd = estimateBatchStorageBytes(entries, setOf(0, 1), audioOnly = false, QualityPreset.Res480p)
        val audio = estimateBatchStorageBytes(entries, setOf(0, 1), audioOnly = true, QualityPreset.Res1080p)

        assertNotNull(hd)
        assertNotNull(sd)
        assertNotNull(audio)
        assertTrue(hd!!.estimatedBytes > sd!!.estimatedBytes)
        assertTrue(sd.estimatedBytes > audio!!.estimatedBytes)
        assertEquals(2, hd.selectedCount)
        assertEquals(2, hd.knownDurationCount)
        assertEquals(160, estimateBatchBitrateKbps(audioOnly = true, QualityPreset.BestQuality))
    }

    @Test
    fun isBatchStorageLow_checksExceedingOrLowHeadroom() {
        val mb = 1024L * 1024L
        assertFalse(isBatchStorageLow(estimatedBytes = 100 * mb, availableBytes = null))
        assertFalse(isBatchStorageLow(estimatedBytes = 100 * mb, availableBytes = 500 * mb))
        assertTrue(isBatchStorageLow(estimatedBytes = 450 * mb, availableBytes = 500 * mb)) // < 100 MB headroom
        assertTrue(isBatchStorageLow(estimatedBytes = 600 * mb, availableBytes = 500 * mb)) // exceeds available
    }
}
