package de.cubicmeta.mon.history

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.TimeUnit

class TierSlicerTest {
    private data class Piece(val tier: Tier, val start: Long, val ms: Long)

    private fun pieces(startMs: Long, endMs: Long, tiers: Iterable<Tier> = Tier.entries, zoneOffset: Long = 0): List<Piece> {
        val out = mutableListOf<Piece>()
        forEachPiece(startMs, endMs, { zoneOffset }, tiers) { tier, start, ms -> out += Piece(tier, start, ms) }
        return out
    }

    @Test
    fun `an interval crossing a minute boundary is cut in two for the minute tier`() {
        val minute = pieces(59_000, 61_000, listOf(Tier.MINUTE))
        assertEquals(listOf(Piece(Tier.MINUTE, 0, 1_000), Piece(Tier.MINUTE, 60_000, 1_000)), minute)
    }

    @Test
    fun `pieces older than the retention are skipped`() {
        val seconds = pieces(0, 600_000, listOf(Tier.SECOND))
        assertEquals(300, seconds.size)
        assertEquals(300_000, seconds.first().start)
        assertEquals(1, pieces(0, 600_000, listOf(Tier.DAY)).size)
    }

    @Test
    fun `only the requested tiers are visited`() {
        val tiers = pieces(1_000, 2_000, listOf(Tier.HOUR, Tier.DAY)).map { it.tier }
        assertEquals(listOf(Tier.HOUR, Tier.DAY), tiers)
    }

    @Test
    fun `day buckets start at local midnight`() {
        val offset = TimeUnit.HOURS.toMillis(2)
        val day = TimeUnit.DAYS.toMillis(1)
        // 23:30 local on day 0 to 00:30 local on day 1.
        val from = day - offset - TimeUnit.MINUTES.toMillis(30)
        val to = day - offset + TimeUnit.MINUTES.toMillis(30)
        val days = pieces(from, to, listOf(Tier.DAY), offset)
        assertEquals(listOf(Piece(Tier.DAY, -offset, 1_800_000), Piece(Tier.DAY, day - offset, 1_800_000)), days)
    }

    @Test
    fun `an empty interval yields nothing`() {
        assertEquals(emptyList<Piece>(), pieces(5_000, 5_000))
    }
}
