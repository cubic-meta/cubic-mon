package de.cubicmeta.mon.ui

import androidx.compose.ui.graphics.Color
import de.cubicmeta.mon.history.SeriesBucket
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.history.SeriesUnit
import de.cubicmeta.mon.history.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SeriesChartMathTest {
    private fun bucket(series: SeriesId, startMs: Long, value: Long, weight: Long) =
        SeriesBucket(series, Tier.MINUTE, startMs, value * weight, weight, value, value)

    private fun state(vararg series: Pair<SeriesId, List<SeriesBucket>>) =
        HistoryState(HistoryRange.DAY, 0, 86_400_000, emptyList(), series = series.toMap())

    @Test
    fun `summary is weighted by covered time and keeps the extremes`() {
        val s = summarize(
            listOf(bucket(SeriesId.BATTERY_LEVEL, 0, 80, 60_000), bucket(SeriesId.BATTERY_LEVEL, 60_000, 60, 20_000)),
        )!!
        assertEquals(75, s.avg)
        assertEquals(60, s.min)
        assertEquals(80, s.max)
        assertNull(summarize(emptyList()))
    }

    @Test
    fun `only series with buckets are drawn, in spec order`() {
        val specs = listOf(
            SeriesSpec(SeriesId.MOBILE_DBM, "m", Color.Red),
            SeriesSpec(SeriesId.WIFI_RSSI_DBM, "w", Color.Blue),
        )
        val present = presentSpecs(state(SeriesId.WIFI_RSSI_DBM to listOf(bucket(SeriesId.WIFI_RSSI_DBM, 0, -60, 1))), specs)
        assertEquals(listOf(SeriesId.WIFI_RSSI_DBM), present.map { it.id })
    }

    @Test
    fun `charts start at zero except for dBm`() {
        assertEquals(0.0, chartMinY(SeriesUnit.PERCENT))
        assertNull(chartMinY(SeriesUnit.DBM))
        assertNull(chartMinY(SeriesUnit.MICROAMPERE))
    }

    @Test
    fun `tick labels stay distinct for small and negative ranges`() {
        val format = { v: Double -> SeriesFormat.of(SeriesUnit.PERCENT, v, java.util.Locale.US) }
        assertEquals(5, verticalTickCount(0.0, 100.0, format))
        assertEquals(3, verticalTickCount(0.0, 2.0, format))
        assertEquals(1, verticalTickCount(0.0, 0.0, format))
        val dbm = { v: Double -> SeriesFormat.of(SeriesUnit.DBM, v, java.util.Locale.US) }
        assertEquals(5, verticalTickCount(-90.0, -50.0, dbm))
    }

    @Test
    fun `battery drain is the slope of the level and needs an uncharged range`() {
        val hour = 3_600_000L
        val level = listOf(bucket(SeriesId.BATTERY_LEVEL, 0, 80, 1), bucket(SeriesId.BATTERY_LEVEL, 2 * hour, 70, 1))
        assertEquals(5.0, batteryDrainPerHour(level, emptyList())!!, 1e-9)
        assertNull(batteryDrainPerHour(level, listOf(bucket(SeriesId.BATTERY_CHARGING, hour, 1_000, 1))))
        assertNull(batteryDrainPerHour(level.take(1), emptyList()))
    }
}
