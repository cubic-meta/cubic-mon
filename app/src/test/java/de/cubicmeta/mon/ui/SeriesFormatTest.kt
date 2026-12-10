package de.cubicmeta.mon.ui

import de.cubicmeta.mon.R
import de.cubicmeta.mon.history.SeriesUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class SeriesFormatTest {
    private val us = Locale.US

    @Test
    fun `every unit renders its stored integer`() {
        assertEquals("78 %", SeriesFormat.of(SeriesUnit.PERCENT, 78, us))
        assertEquals("45 %", SeriesFormat.of(SeriesUnit.PERMILLE, 450, us))
        assertEquals("-420 mA", SeriesFormat.of(SeriesUnit.MICROAMPERE, -420_000, us))
        assertEquals("31.2 °C", SeriesFormat.of(SeriesUnit.DECI_CELSIUS, 312, us))
        assertEquals("4.05 V", SeriesFormat.of(SeriesUnit.MILLIVOLT, 4_050, us))
        assertEquals("1.84 GHz", SeriesFormat.of(SeriesUnit.KILOHERTZ, 1_836_000, us))
        assertEquals("610 MHz", SeriesFormat.of(SeriesUnit.KILOHERTZ, 610_000, us))
        assertEquals("3", SeriesFormat.of(SeriesUnit.LEVEL, 3, us))
        assertEquals("1.2 GB", SeriesFormat.of(SeriesUnit.KILOBYTE, 1_200_000, us))
        assertEquals("-61 dBm", SeriesFormat.of(SeriesUnit.DBM, -61, us))
        assertEquals("433 Mb/s", SeriesFormat.of(SeriesUnit.MBPS, 433, us))
        assertEquals("18 ms", SeriesFormat.of(SeriesUnit.MILLISECONDS, 18, us))
        assertEquals("100 %", SeriesFormat.of(SeriesUnit.FLAG, 1_000, us))
    }

    @Test
    fun `the overview lines leave out what is missing`() {
        assertEquals("78 % ⚡ · 900 mA · 31.2 °C", SeriesFormat.batteryLine(78, 900_000, 312, charging = true, locale = us))
        assertEquals("78 %", SeriesFormat.batteryLine(78, null, null, charging = false, locale = us))
        assertEquals("45 % · 2.37 GHz · Nominal", SeriesFormat.cpuLine(450, 2_367_000, "Nominal", us))
        assertEquals("45 %", SeriesFormat.cpuLine(450, null, null, us))
        assertEquals("Wi-Fi -61 dBm", SeriesFormat.signalLine("Wi-Fi", -61, "Mobile", null, us))
        assertNull(SeriesFormat.signalLine("Wi-Fi", null, "Mobile", null, us))
    }

    @Test
    fun `thermal levels map to names and the unknown ones to shutdown`() {
        assertEquals(R.string.thermal_none, SeriesFormat.thermalStatus(0))
        assertEquals(R.string.thermal_severe, SeriesFormat.thermalStatus(3))
        assertEquals(R.string.thermal_shutdown, SeriesFormat.thermalStatus(6))
        assertEquals(R.string.thermal_shutdown, SeriesFormat.thermalStatus(9))
    }
}
