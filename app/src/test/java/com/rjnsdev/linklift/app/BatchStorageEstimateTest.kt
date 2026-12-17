package com.rjnsdev.linklift.app

import com.rjnsdev.linklift.app.util.VIDEO_MERGE_TEMP_FACTOR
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

    private fun entry(i: Int, durationMs: Long?) =
        LinkBatchEntry(sourceUrl = "https://example.com/$i", title = "E$i", durationMs = durationMs)

    @Test
    fun estimateBatchStorageBytes_exactValue() {
        // 20 min at 1800 kbps = 1200 s * 1800 * 1000 / 8 = 270,000,000 bytes
        val entries = listOf(entry(0, 20 * 60_000L))
        val est = estimateBatchStorageBytes(entries, setOf(0), audioOnly = false, QualityPreset.Res720p)!!
        assertEquals(270_000_000L, est.estimatedBytes)
        assertEquals((270_000_000L * VIDEO_MERGE_TEMP_FACTOR).toLong(), est.peakBytes)
        val audio = estimateBatchStorageBytes(entries, setOf(0), audioOnly = true, QualityPreset.Res720p)!!
        assertEquals(audio.estimatedBytes, audio.peakBytes)
    }

    @Test
    fun estimateBatchStorageBytes_mixedKnownAndUnknownDurations() {
        val entries = listOf(entry(0, 600_000L), entry(1, null), entry(2, 1_200_000L), entry(3, 0L))
        val est = estimateBatchStorageBytes(entries, setOf(0, 1, 2, 3), audioOnly = true, QualityPreset.Res720p)!!
        assertEquals(4, est.selectedCount)
        assertEquals(2, est.knownDurationCount)
        assertTrue(est.isPartial)
        assertTrue(est.isReliable) // exactly half known
        // avg 900 s * 4 entries = 3600 s at 160 kbps = 72,000,000 bytes
        assertEquals(72_000_000L, est.estimatedBytes)

        val sparse = listOf(entry(0, 600_000L), entry(1, null), entry(2, null))
        val s = estimateBatchStorageBytes(sparse, setOf(0, 1, 2), audioOnly = true, QualityPreset.Res720p)!!
        assertFalse(s.isReliable)
    }

    @Test
    fun estimateBatchStorageBytes_nonPositiveDurationsAreUnknown() {
        val entries = listOf(entry(0, 0L), entry(1, -5L))
        assertNull(estimateBatchStorageBytes(entries, setOf(0, 1), audioOnly = false, QualityPreset.Res720p))
    }

    @Test
    fun estimateBatchStorageBytes_ignoresOutOfRangeIndices() {
        val entries = listOf(entry(0, 600_000L))
        assertNull(estimateBatchStorageBytes(entries, setOf(5, -1), audioOnly = false, QualityPreset.Res720p))
        val est = estimateBatchStorageBytes(entries, setOf(0, 5, -1), audioOnly = false, QualityPreset.Res720p)!!
        assertEquals(1, est.selectedCount)
        assertFalse(est.isPartial)
    }

    @Test
    fun estimateBatchBitrateKbps_askEveryTimeMatchesBestQuality() {
        assertEquals(
            estimateBatchBitrateKbps(audioOnly = false, QualityPreset.BestQuality),
            estimateBatchBitrateKbps(audioOnly = false, QualityPreset.AskEveryTime),
        )
        assertTrue(estimateBatchBitrateKbps(false, QualityPreset.BestQuality) > estimateBatchBitrateKbps(false, QualityPreset.Res1080p))
    }

    @Test
    fun isBatchStorageLow_boundaries() {
        val mb = 1024L * 1024L
        // available == estimate: fits but zero headroom -> low
        assertTrue(isBatchStorageLow(estimatedBytes = 500 * mb, availableBytes = 500 * mb))
        // exactly headroom remaining -> not low
        assertFalse(isBatchStorageLow(estimatedBytes = 400 * mb, availableBytes = 500 * mb))
        assertTrue(isBatchStorageLow(estimatedBytes = 400 * mb + 1, availableBytes = 500 * mb))
    }
}
