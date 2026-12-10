package de.cubicmeta.mon.alarm

import de.cubicmeta.mon.Area
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.util.SpeedUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmMetricTest {
    @Test
    fun `every series can be watched by an alarm`() {
        SeriesId.entries.forEach { assertEquals(it, AlarmMetric.forSeries(it)?.series) }
    }

    @Test
    fun `every area has alarm metrics`() {
        Area.entries.forEach { area -> assertTrue(area.name, AlarmMetric.entries.any { it.indicator.area == area }) }
    }

    @Test
    fun `stored names are stable`() {
        assertEquals(AlarmMetric.BATTERY_TEMPERATURE, AlarmMetric.fromStoredName("BATTERY_TEMPERATURE"))
        assertEquals(AlarmMetric.NET_DOWN, AlarmMetric.fromStoredName("NET_DOWN"))
        assertNull(AlarmMetric.fromStoredName("SOMETHING_NEWER"))
    }

    @Test
    fun `display values convert to the stored integers`() {
        val b = SpeedUnit.BYTES
        assertEquals(20L, AlarmMetric.BATTERY_LEVEL.toStored(20.0, b))
        assertEquals(425L, AlarmMetric.BATTERY_TEMPERATURE.toStored(42.5, b))
        assertEquals(-1_500_000L, AlarmMetric.BATTERY_CURRENT.toStored(-1_500.0, b))
        assertEquals(4_200L, AlarmMetric.BATTERY_VOLTAGE.toStored(4.2, b))
        assertEquals(805L, AlarmMetric.RAM_USED.toStored(80.5, b))
        assertEquals(800L, AlarmMetric.CPU_FREQUENCY.toStored(80.0, b))
        assertEquals(1_800_000L, AlarmMetric.CPU_CLUSTER_0.toStored(1_800.0, b))
        assertEquals(-70L, AlarmMetric.WIFI_RSSI.toStored(-70.0, b))
        assertEquals(1_953_125L, AlarmMetric.STORAGE_FREE.toStored(2.0, b))
        assertEquals(1_000_000L, AlarmMetric.NET_DOWN.toStored(1.0, b))
        assertEquals(125_000L, AlarmMetric.NET_DOWN.toStored(1.0, SpeedUnit.BITS))
        assertEquals(42.5, AlarmMetric.BATTERY_TEMPERATURE.toDisplay(425, b), 1e-9)
        assertEquals(2.0, AlarmMetric.STORAGE_FREE.toDisplay(1_953_125, b), 1e-9)
    }

    @Test
    fun `display units`() {
        assertEquals("°C", AlarmMetric.BATTERY_TEMPERATURE.displayUnit(SpeedUnit.BYTES))
        assertEquals("MB/s", AlarmMetric.NET_UP.displayUnit(SpeedUnit.BYTES))
        assertEquals("Mb/s", AlarmMetric.NET_UP.displayUnit(SpeedUnit.BITS))
        assertEquals("%", AlarmMetric.RAM_USED.displayUnit(SpeedUnit.BYTES))
        assertTrue(AlarmMetric.SCREEN_ON.isFlag)
    }
}
