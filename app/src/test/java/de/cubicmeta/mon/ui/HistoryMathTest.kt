package de.cubicmeta.mon.ui

import de.cubicmeta.mon.history.GaugeBucket
import de.cubicmeta.mon.history.Tier
import de.cubicmeta.mon.util.Formatters
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Regressions in the history maths: KiB converted with 1000, an unweighted gauge average, a
 * windowStart aligned to zone 0 and duplicate Y-axis labels on tiny ranges.
 */
class HistoryMathTest {

    // /proc/meminfo is KiB; 2 048 000 KiB is 2 097 152 000 bytes = 2.1 GB, not 2.0 GB.
    @Test
    fun gaugeTextConvertsKibibytesWith1024() {
        assertEquals("2.1 GB", memoryText(2_048_000))
        assertEquals("1.0 MB", memoryText(1_024))
    }

    // The range average must weight each bucket by its measured milliseconds.
    @Test
    fun gaugeAverageIsTimeWeighted() {
        val full = GaugeBucket(Tier.MINUTE, 0, memWeightedKbMs = 1_000 * 900, memWeightMs = 900)
        val partial = GaugeBucket(Tier.MINUTE, 60_000, memWeightedKbMs = 2_000 * 100, memWeightMs = 100)
        // Unweighted mean of the two bucket averages would be 1 500.
        assertEquals(1_100L, timeWeightedAvgKb(listOf(full, partial)))
        assertEquals(0L, timeWeightedAvgKb(emptyList()))
    }

    // windowStart must use the same zone offset the buckets are aligned to.
    @Test
    fun chartWindowStartUsesZoneOffset() {
        val zoneOffset = 30 * 60 * 1_000L // +05:30, a non-whole-hour zone
        val windowStartMs = 1_730_000_000_000L
        assertEquals(Tier.DAY.bucketStart(windowStartMs, zoneOffset), chartWindowStart(windowStartMs, Tier.DAY, zoneOffset))
        assertNotEquals(Tier.DAY.bucketStart(windowStartMs, 0), Tier.DAY.bucketStart(windowStartMs, zoneOffset))
    }

    // Five forced ticks on a tiny range repeat labels ("1 B/s, 1 B/s, ...").
    @Test
    fun verticalTicksNeverRepeatLabelsOnSmallRanges() {
        for (range in listOf(0.0, 0.5, 1.0, 1.5, 2.0, 2.5, 3.0, 4.0, 5.0, 7.0, 10.0, 100.0, 1024.0)) {
            val count = verticalTickCount(range)
            val ticks = if (count == 1) listOf(0.0) else (0 until count).map { it * range / (count - 1) }
            val labels = ticks.map { Formatters.bytes(it.toLong(), Locale.US).toString() }
            assertEquals("duplicate Y labels for range $range: $labels", labels.size, labels.toSet().size)
        }
        assertEquals(1, verticalTickCount(0.0))
        assertEquals(5, verticalTickCount(100.0))
    }

    @Test
    fun `axis labels sit on round local times and keep their spacing while the window slides`() {
        val minute = 60_000L
        // Window starts 10 s after a whole minute: the first label is 50 slots in, then every 60.
        assertEquals(60 to 50, axisPlacement(windowStartMs = 1_000_020_000 + 10_000, bucketMs = 1_000, zoneOffsetMs = 0, tickMs = minute))
        // One second later the same label is one slot closer.
        assertEquals(60 to 49, axisPlacement(windowStartMs = 1_000_020_000 + 11_000, bucketMs = 1_000, zoneOffsetMs = 0, tickMs = minute))
        // On a whole minute the first label is at slot 0.
        assertEquals(60 to 0, axisPlacement(windowStartMs = 1_000_020_000, bucketMs = 1_000, zoneOffsetMs = 0, tickMs = minute))
        // The zone offset shifts what counts as a round time: UTC+1 at 23:30 UTC is 00:30 local.
        val hour4 = 4 * 3_600_000L
        val utcMidnightMinus30 = 86_400_000L * 100 - 30 * minute
        assertEquals(240 to 30, axisPlacement(utcMidnightMinus30, 60_000, zoneOffsetMs = 0, tickMs = hour4))
        assertEquals(240 to 210, axisPlacement(utcMidnightMinus30, 60_000, zoneOffsetMs = 3_600_000, tickMs = hour4))
    }

    @Test
    fun `the all range picks whole days so that about four labels fit`() {
        val day = 86_400_000L
        assertEquals(day, axisTickMs(HistoryRange.ALL, 3 * day))
        assertEquals(3 * day, axisTickMs(HistoryRange.ALL, 10 * day))
        assertEquals(60_000L, axisTickMs(HistoryRange.FIVE_MINUTES, 300_000))
    }
}
