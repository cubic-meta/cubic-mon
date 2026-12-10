package de.cubicmeta.mon.history

import de.cubicmeta.mon.sampling.Sample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TierAggregatorTest {
    private val aggregator = TierAggregator { 0 }

    private fun sample(endMs: Long, elapsedMs: Long, rxOther: Long, txMobile: Long = 0) =
        Sample(endMs, elapsedMs, rxMobile = 0, txMobile = txMobile, rxOther = rxOther, txOther = 0)

    private fun pending(tier: Tier) = aggregator.pending().filter { it.tier == tier }.sortedBy { it.startMs }

    @Test
    fun `a one second sample lands in every tier`() {
        aggregator.add(sample(endMs = 61_000, elapsedMs = 1_000, rxOther = 500, txMobile = 50))
        Tier.entries.forEach { tier ->
            val buckets = pending(tier)
            assertEquals(tier.name, 1, buckets.size)
            assertEquals(500, buckets[0].rxOther)
            assertEquals(50, buckets[0].txMobile)
            assertEquals(500, buckets[0].peakRxBps)
        }
        assertEquals(60_000, pending(Tier.SECOND)[0].startMs)
        assertEquals(60_000, pending(Tier.MINUTE)[0].startMs)
        assertEquals(0, pending(Tier.HOUR)[0].startMs)
    }

    @Test
    fun `consecutive samples accumulate in coarse buckets and keep the highest peak`() {
        aggregator.add(sample(1_000, 1_000, 100))
        aggregator.add(sample(2_000, 1_000, 300))
        aggregator.add(sample(3_000, 1_000, 200))
        assertEquals(3, pending(Tier.SECOND).size)
        val minute = pending(Tier.MINUTE).single()
        assertEquals(600, minute.rxOther)
        assertEquals(300, minute.peakRxBps)
    }

    @Test
    fun `long samples are spread over fine buckets`() {
        // 30 s while the screen was off, 30 kB in total.
        aggregator.add(sample(endMs = 40_000, elapsedMs = 30_000, rxOther = 30_000))
        val seconds = pending(Tier.SECOND)
        assertEquals(30, seconds.size)
        assertTrue(seconds.all { it.rxOther == 1_000L })
        assertEquals(10_000, seconds.first().startMs)

        val tens = pending(Tier.TEN_SECONDS)
        assertEquals(listOf(10_000L, 20_000L, 30_000L), tens.map { it.startMs })
        assertTrue(tens.all { it.rxOther == 10_000L })

        assertEquals(30_000, pending(Tier.MINUTE).single().rxOther)
    }

    @Test
    fun `uneven splits are proportional`() {
        // 2 s sample crossing a 10 s boundary: 1.5 s before, 0.5 s after.
        aggregator.add(sample(endMs = 10_500, elapsedMs = 2_000, rxOther = 2_000))
        val tens = pending(Tier.TEN_SECONDS)
        assertEquals(listOf(1_500L, 500L), tens.map { it.rxOther })
    }

    @Test
    fun `pieces older than a tier's retention are skipped`() {
        // 10 minutes in one sample; the 1 s tier keeps only 5 minutes.
        aggregator.add(sample(endMs = 600_000, elapsedMs = 600_000, rxOther = 600_000))
        val seconds = pending(Tier.SECOND)
        assertEquals(300, seconds.size)
        assertEquals(300_000, seconds.first().startMs)
        assertEquals(600_000, pending(Tier.QUARTER_HOUR).single().rxOther)
    }

    @Test
    fun `clear drops pending increments`() {
        aggregator.add(sample(1_000, 1_000, 100))
        aggregator.clear()
        assertTrue(aggregator.pending().isEmpty())
    }
}
