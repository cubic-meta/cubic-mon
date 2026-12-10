package de.cubicmeta.mon.history

import org.junit.Assert.assertEquals
import org.junit.Test

class GaugeHistoryRepositoryMergeTest {
    @Test
    fun `unflushed increments blend into stored rows and new rows are sorted in`() {
        val stored = listOf(
            GaugeBucket(
                Tier.MINUTE, 0,
                memWeightedKbMs = 100 * 60_000, memWeightMs = 60_000, memPeakKb = 100,
            ),
            GaugeBucket(
                Tier.MINUTE, 60_000,
                memWeightedKbMs = 300 * 60_000, memWeightMs = 60_000, memPeakKb = 300,
            ),
        )
        val unflushed = listOf(
            GaugeBucket(
                Tier.MINUTE, 120_000,
                memWeightedKbMs = 500 * 1_000, memWeightMs = 1_000, memPeakKb = 500,
            ),
            GaugeBucket(
                Tier.MINUTE, 60_000,
                memWeightedKbMs = 600 * 30_000, memWeightMs = 30_000, memPeakKb = 600,
            ),
        )
        val merged = GaugeHistoryRepository.merge(stored, unflushed)
        assertEquals(listOf(0L, 60_000L, 120_000L), merged.map { it.startMs })
        assertEquals((300L * 60_000 + 600 * 30_000) / 90_000, merged[1].memAvgKb)
        assertEquals(600, merged[1].memPeakKb)
        assertEquals(100, merged[0].memAvgKb)
        assertEquals(500, merged[2].memAvgKb)
    }
}
