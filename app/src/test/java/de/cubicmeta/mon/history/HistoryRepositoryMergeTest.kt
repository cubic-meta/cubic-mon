package de.cubicmeta.mon.history

import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryRepositoryMergeTest {
    @Test
    fun `unflushed increments add to stored rows and new rows are sorted in`() {
        val stored = listOf(
            Bucket(Tier.MINUTE, 0, rxOther = 100, peakRxBps = 50),
            Bucket(Tier.MINUTE, 60_000, rxOther = 200, peakRxBps = 10),
        )
        val unflushed = listOf(
            Bucket(Tier.MINUTE, 120_000, rxOther = 5),
            Bucket(Tier.MINUTE, 60_000, rxOther = 20, rxMobile = 7, peakRxBps = 30),
        )
        val merged = HistoryRepository.merge(stored, unflushed)
        assertEquals(listOf(0L, 60_000L, 120_000L), merged.map { it.startMs })
        assertEquals(220, merged[1].rxOther)
        assertEquals(7, merged[1].rxMobile)
        assertEquals(30, merged[1].peakRxBps)
        assertEquals(50, merged[0].peakRxBps)
    }
}
