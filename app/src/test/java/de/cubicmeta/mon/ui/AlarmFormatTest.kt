package de.cubicmeta.mon.ui

import de.cubicmeta.mon.Area
import de.cubicmeta.mon.alarm.AlarmMetric
import de.cubicmeta.mon.util.SpeedUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class AlarmFormatTest {
    @Test
    fun `values read like the rest of the app`() {
        val l = Locale.US
        assertEquals("42.5 °C", AlarmFormat.value(AlarmMetric.BATTERY_TEMPERATURE, 425, SpeedUnit.BYTES, l))
        assertEquals("1.0 MB/s", AlarmFormat.value(AlarmMetric.NET_DOWN, 1_000_000, SpeedUnit.BYTES, l))
        assertEquals("81 %", AlarmFormat.value(AlarmMetric.RAM_USED, 805, SpeedUnit.BYTES, l))
    }

    @Test
    fun `durations`() {
        assertEquals("10 s", AlarmFormat.duration(10_000))
        assertEquals("1 min", AlarmFormat.duration(60_000))
        assertEquals("1 h", AlarmFormat.duration(3_600_000))
    }

    @Test
    fun `fields round trip`() {
        assertEquals("42.5", AlarmFormat.field(AlarmMetric.BATTERY_TEMPERATURE, 425, SpeedUnit.BYTES))
        assertEquals("20", AlarmFormat.field(AlarmMetric.BATTERY_LEVEL, 20, SpeedUnit.BYTES))
        assertEquals("2", AlarmFormat.field(AlarmMetric.STORAGE_FREE, 1_953_125, SpeedUnit.BYTES))
        assertEquals(42.5, AlarmFormat.parse("42,5")!!, 1e-9)
        assertEquals(-70.0, AlarmFormat.parse(" -70 ")!!, 1e-9)
        assertNull(AlarmFormat.parse(""))
        assertNull(AlarmFormat.parse("abc"))
    }

    @Test
    fun `cpu clusters the device lacks are not offered`() {
        val two = alarmMetrics(Area.CPU, clusterCount = 2)
        assertTrue(AlarmMetric.CPU_CLUSTER_1 in two)
        assertFalse(AlarmMetric.CPU_CLUSTER_2 in two)
        assertTrue(AlarmMetric.CPU_CLUSTER_3 in alarmMetrics(Area.CPU, clusterCount = 0))
        assertEquals(listOf(AlarmMetric.BLUETOOTH_ON, AlarmMetric.BLUETOOTH_CONNECTED), alarmMetrics(Area.BLUETOOTH, 0))
    }
}
