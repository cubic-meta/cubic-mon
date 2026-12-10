package de.cubicmeta.mon.history

import de.cubicmeta.mon.sampling.GaugeSample
import de.cubicmeta.mon.sampling.MemorySplit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GaugeAggregatorTest {
    private val aggregator = GaugeAggregator { 0 }

    private fun sample(endMs: Long, elapsedMs: Long, memUsedKb: Long) =
        GaugeSample(endMs, elapsedMs, memUsedKb, 1_000)

    private fun pending(tier: Tier) = aggregator.pending().filter { it.tier == tier }.sortedBy { it.startMs }

    @Test
    fun `a one second sample lands in every tier`() {
        aggregator.add(sample(61_000, 1_000, memUsedKb = 400))
        Tier.entries.forEach { tier ->
            val buckets = pending(tier)
            assertEquals(tier.name, 1, buckets.size)
            assertEquals(tier.name, 400, buckets[0].memAvgKb)
            assertEquals(tier.name, 400, buckets[0].memPeakKb)
        }
        assertEquals(60_000, pending(Tier.SECOND)[0].startMs)
        assertEquals(0, pending(Tier.HOUR)[0].startMs)
    }

    @Test
    fun `averages blend and peaks keep the maximum`() {
        aggregator.add(sample(1_000, 1_000, 100))
        aggregator.add(sample(2_000, 1_000, 300))
        aggregator.add(sample(3_000, 1_000, 200))
        assertEquals(3, pending(Tier.SECOND).size)
        val minute = pending(Tier.MINUTE).single()
        assertEquals(200, minute.memAvgKb)
        assertEquals(300, minute.memPeakKb)
    }

    @Test
    fun `a long sample is weighted by the time it covers`() {
        // 30 s at 800 kB, then 10 s at 200 kB, inside one minute bucket.
        aggregator.add(sample(30_000, 30_000, 800))
        aggregator.add(sample(40_000, 10_000, 200))
        val minute = pending(Tier.MINUTE).single()
        assertEquals((800L * 30_000 + 200 * 10_000) / 40_000, minute.memAvgKb)
        assertEquals(800, minute.memPeakKb)
    }

    @Test
    fun `pieces older than a tier's retention are skipped`() {
        aggregator.add(sample(600_000, 600_000, 500))
        val seconds = pending(Tier.SECOND)
        assertEquals(300, seconds.size)
        assertEquals(300_000, seconds.first().startMs)
        assertEquals(500, pending(Tier.QUARTER_HOUR).single().memAvgKb)
    }

    @Test
    fun `clear drops pending increments`() {
        aggregator.add(sample(1_000, 1_000, 100))
        assertTrue(aggregator.pending().isNotEmpty())
        aggregator.clear()
        assertTrue(aggregator.pending().isEmpty())
    }

    @Test
    fun `the split is averaged with its own weight`() {
        val split = MemorySplit(freeKb = 100, cacheKb = 200, mappedKb = 50, anonKb = 400, kernelKb = 150)
        aggregator.add(GaugeSample(1_000, 1_000, memUsedKb = 700, memTotalKb = 1_000, split = split))
        // A sample without a split (the ActivityManager fallback) adds to the used figure only.
        aggregator.add(GaugeSample(2_000, 1_000, memUsedKb = 500, memTotalKb = 1_000))
        val minute = pending(Tier.MINUTE).single()
        assertEquals(600, minute.memAvgKb)
        assertEquals(1_000, minute.splitWeightMs)
        assertEquals(split, minute.splitAvg)
        assertEquals(1_000, minute.totalAvgKb)
        assertEquals(100, minute.otherAvgKb)
        // Android view: total − free − cache − mapped.
        assertEquals(650, minute.androidAvgKb)
        assertEquals(650, minute.androidPeakKb)
    }

    @Test
    fun `without a split the android figures fall back to the kernel ones`() {
        aggregator.add(GaugeSample(1_000, 1_000, memUsedKb = 700, memTotalKb = 1_000))
        val minute = pending(Tier.MINUTE).single()
        assertEquals(false, minute.hasSplit)
        assertEquals(null, minute.splitAvg)
        assertEquals(700, minute.androidAvgKb)
        assertEquals(700, minute.peakKb(de.cubicmeta.mon.MemoryView.ANDROID))
    }
}
