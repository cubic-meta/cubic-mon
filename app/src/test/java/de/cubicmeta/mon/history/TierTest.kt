package de.cubicmeta.mon.history

import org.junit.Assert.assertEquals
import org.junit.Test

class TierTest {
    private val hour = 3_600_000L

    @Test
    fun `buckets align to their size`() {
        assertEquals(12_000L, Tier.SECOND.bucketStart(12_345, 0))
        assertEquals(10_000L, Tier.TEN_SECONDS.bucketStart(12_345, 0))
        assertEquals(0L, Tier.MINUTE.bucketStart(59_999, 0))
        assertEquals(60_000L, Tier.MINUTE.bucketStart(60_000, 0))
    }

    @Test
    fun `day buckets start at local midnight`() {
        val offset = 2 * hour // e.g. CEST
        val t = 5 * 24 * hour + 23 * hour // 23:00 UTC = 01:00 local on the next day
        val start = Tier.DAY.bucketStart(t, offset)
        assertEquals(6 * 24 * hour - offset, start)
        // Midnight local is 22:00 UTC.
        assertEquals(22 * hour, Math.floorMod(start, 24 * hour))
    }

    @Test
    fun `negative offsets work too`() {
        val offset = -5 * hour
        val t = 10 * 24 * hour + 3 * hour // 03:00 UTC = 22:00 local on the previous day
        assertEquals(9 * 24 * hour + 5 * hour, Tier.DAY.bucketStart(t, offset))
    }

    @Test
    fun `ids round trip`() {
        Tier.entries.forEach { assertEquals(it, Tier.fromId(it.id)) }
    }
}
