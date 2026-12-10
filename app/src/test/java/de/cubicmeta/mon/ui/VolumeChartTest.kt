package de.cubicmeta.mon.ui

import de.cubicmeta.mon.history.Bucket
import de.cubicmeta.mon.history.Tier
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.TimeUnit

/** The columns of the data volume chart: their length per range and the sums they hold. */
class VolumeChartTest {
    private val hour = TimeUnit.HOURS.toMillis(1)
    private val day = TimeUnit.DAYS.toMillis(1)

    @Test
    fun `every range has a column length that keeps the chart readable`() {
        fun columns(range: HistoryRange) = range.durationMs!! / volumeColumnMs(range, range.durationMs!!)
        assertEquals(30, columns(HistoryRange.FIVE_MINUTES))
        assertEquals(30, columns(HistoryRange.THIRTY_MINUTES))
        assertEquals(24, columns(HistoryRange.DAY))
        HistoryRange.entries.filter { it.durationMs != null }.forEach { range ->
            assert(columns(range) <= MAX_COLUMNS) { "$range has ${columns(range)} columns" }
        }
    }

    @Test
    fun `the open-ended range goes from days to weeks to months as it grows`() {
        val all = HistoryRange.entries.single { it.durationMs == null }
        assertEquals(day, volumeColumnMs(all, 60 * day))
        assertEquals(7 * day, volumeColumnMs(all, 61 * day))
        assertEquals(7 * day, volumeColumnMs(all, 420 * day))
        assertEquals(30 * day, volumeColumnMs(all, 421 * day))
        // Beyond five years the columns stay months rather than growing without end.
        assertEquals(30 * day, volumeColumnMs(all, 4000 * day))
    }

    @Test
    fun `buckets are summed into the column they start in`() {
        val buckets = listOf(
            Bucket(Tier.MINUTE, 0, rxOther = 10, txOther = 1),
            Bucket(Tier.MINUTE, hour - 60_000, rxOther = 5, rxMobile = 100, txMobile = 7),
            Bucket(Tier.MINUTE, hour, rxOther = 3),
        )
        assertEquals(
            listOf(VolumeColumn(0, rx = 115, tx = 8), VolumeColumn(hour, rx = 3, tx = 0)),
            volumeColumns(buckets, NetworkFilter.ALL, hour, zoneOffsetMs = 0),
        )
    }

    @Test
    fun `the network filter picks the bytes and columns without traffic are left out`() {
        val buckets = listOf(
            Bucket(Tier.MINUTE, 0, rxOther = 10),
            Bucket(Tier.MINUTE, hour, rxMobile = 4, txMobile = 2),
            Bucket(Tier.MINUTE, 2 * hour),
        )
        assertEquals(listOf(VolumeColumn(hour, 4, 2)), volumeColumns(buckets, NetworkFilter.MOBILE, hour, 0))
        assertEquals(listOf(VolumeColumn(0, 10, 0)), volumeColumns(buckets, NetworkFilter.OTHER, hour, 0))
    }

    @Test
    fun `day columns start at local midnight, not at midnight UTC`() {
        val berlin = hour // UTC+1
        // 23:30 UTC is 00:30 in Berlin, so it belongs to the next local day.
        val late = Bucket(Tier.QUARTER_HOUR, day - 30 * 60_000, rxOther = 1)
        val early = Bucket(Tier.QUARTER_HOUR, day + 6 * hour, rxOther = 2)
        assertEquals(
            listOf(VolumeColumn(day - berlin, rx = 3, tx = 0)),
            volumeColumns(listOf(late, early), NetworkFilter.ALL, day, berlin),
        )
        assertEquals(2, volumeColumns(listOf(late, early), NetworkFilter.ALL, day, 0).size)
    }

    @Test
    fun `the sum of the columns is the sum of the buckets`() {
        val buckets = (0 until 500).map { Bucket(Tier.MINUTE, it * 60_000L, rxOther = it.toLong(), txMobile = 2L * it) }
        val columns = volumeColumns(buckets, NetworkFilter.ALL, hour, 3 * hour)
        assertEquals(buckets.sumOf { it.rx }, columns.sumOf { it.rx })
        assertEquals(buckets.sumOf { it.tx }, columns.sumOf { it.tx })
    }
}
