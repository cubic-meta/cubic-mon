package de.cubicmeta.mon.history

import de.cubicmeta.mon.sampling.SeriesSample
import de.cubicmeta.mon.sampling.SeriesValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class SeriesAggregatorTest {
    private val aggregator = SeriesAggregator { 0 }

    private fun add(endMs: Long, elapsedMs: Long, vararg values: SeriesValue) =
        aggregator.add(SeriesSample(endMs, elapsedMs, values.toList()))

    private fun pending(series: SeriesId, tier: Tier) =
        aggregator.pending().filter { it.series == series && it.tier == tier }.sortedBy { it.startMs }

    @Test
    fun `a spanning value lands in the finest tier of its series and every coarser one`() {
        add(61_000, 1_000, SeriesValue(SeriesId.CPU_FREQ_PERMILLE, 500), SeriesValue(SeriesId.STORAGE_FREE_KB, 7_000))
        Tier.entries.forEach { tier ->
            assertEquals("cpu ${tier.name}", 1, pending(SeriesId.CPU_FREQ_PERMILLE, tier).size)
        }
        assertEquals(0, pending(SeriesId.STORAGE_FREE_KB, Tier.SECOND).size)
        assertEquals(0, pending(SeriesId.STORAGE_FREE_KB, Tier.TEN_SECONDS).size)
        assertEquals(1, pending(SeriesId.STORAGE_FREE_KB, Tier.MINUTE).size)
        assertEquals(7_000, pending(SeriesId.STORAGE_FREE_KB, Tier.DAY).single().avg)
    }

    @Test
    fun `averages are time weighted and extremes are kept`() {
        // 30 s at 800, then 10 s at 200, inside one minute bucket.
        add(30_000, 30_000, SeriesValue(SeriesId.BATTERY_TEMP_DECI_C, 800))
        add(40_000, 10_000, SeriesValue(SeriesId.BATTERY_TEMP_DECI_C, 200))
        val minute = pending(SeriesId.BATTERY_TEMP_DECI_C, Tier.MINUTE).single()
        assertEquals((800L * 30_000 + 200 * 10_000) / 40_000, minute.avg)
        assertEquals(200, minute.min)
        assertEquals(800, minute.max)
        assertEquals(40_000, minute.weightMs)
    }

    @Test
    fun `negative values such as dBm average and bound correctly`() {
        add(1_000, 1_000, SeriesValue(SeriesId.WIFI_RSSI_DBM, -60))
        add(2_000, 1_000, SeriesValue(SeriesId.WIFI_RSSI_DBM, -80))
        val bucket = pending(SeriesId.WIFI_RSSI_DBM, Tier.TEN_SECONDS).single()
        assertEquals(-70, bucket.avg)
        assertEquals(-80, bucket.min)
        assertEquals(-60, bucket.max)
    }

    @Test
    fun `a point value counts once in the bucket of its timestamp`() {
        add(15_000, 1_000, SeriesValue(SeriesId.LATENCY_MS, 42, point = true))
        add(45_000, 1_000, SeriesValue(SeriesId.LATENCY_MS, 18, point = true))
        val minute = pending(SeriesId.LATENCY_MS, Tier.MINUTE).single()
        assertEquals(2, minute.weightMs)
        assertEquals(30, minute.avg)
        assertEquals(18, minute.min)
        assertEquals(42, minute.max)
        val tens = pending(SeriesId.LATENCY_MS, Tier.TEN_SECONDS)
        assertEquals(listOf(10_000L, 40_000L), tens.map { it.startMs })
        assertEquals(0, pending(SeriesId.LATENCY_MS, Tier.SECOND).size)
    }

    @Test
    fun `loss rate is the average of point flags`() {
        add(1_000, 1_000, SeriesValue(SeriesId.LOSS_PERMILLE, 0, point = true))
        add(2_000, 1_000, SeriesValue(SeriesId.LOSS_PERMILLE, 1_000, point = true))
        add(3_000, 1_000, SeriesValue(SeriesId.LOSS_PERMILLE, 0, point = true))
        assertEquals(333, pending(SeriesId.LOSS_PERMILLE, Tier.MINUTE).single().avg)
    }

    @Test
    fun `pieces older than a tier's retention are skipped`() {
        val end = TimeUnit.MINUTES.toMillis(40)
        add(end, end, SeriesValue(SeriesId.BATTERY_LEVEL, 50))
        val tens = pending(SeriesId.BATTERY_LEVEL, Tier.TEN_SECONDS)
        assertEquals(180, tens.size)
        assertEquals(end - TimeUnit.MINUTES.toMillis(30), tens.first().startMs)
    }

    @Test
    fun `an implausible value is dropped so a day bucket cannot overflow`() {
        add(1_000, 1_000, SeriesValue(SeriesId.BATTERY_LEVEL, 101), SeriesValue(SeriesId.BATTERY_LEVEL, 99))
        assertEquals(99, pending(SeriesId.BATTERY_LEVEL, Tier.DAY).single().max)
        SeriesId.entries.forEach {
            assertTrue(it.name, Math.multiplyHigh(it.maxPlausible, Tier.DAY.bucketMs) == 0L)
        }
    }

    @Test
    fun `clear drops the pending increments`() {
        add(1_000, 1_000, SeriesValue(SeriesId.SCREEN_ON, 1_000))
        aggregator.clear()
        assertTrue(aggregator.pending().isEmpty())
    }
}
