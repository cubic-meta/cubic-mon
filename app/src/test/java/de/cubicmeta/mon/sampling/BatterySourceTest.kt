package de.cubicmeta.mon.sampling

import de.cubicmeta.mon.history.SeriesId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatterySourceTest {
    private fun values(reading: BatteryReading) = BatterySource.values(reading).associate { it.series to it.value }

    @Test
    fun `microampere readings keep their magnitude and follow the charging flag`() {
        assertEquals(-420_000L, BatterySource.normaliseCurrent(-420_000, charging = false))
        assertEquals(-420_000L, BatterySource.normaliseCurrent(420_000, charging = false))
        assertEquals(1_200_000L, BatterySource.normaliseCurrent(-1_200_000, charging = true))
    }

    @Test
    fun `small magnitudes are milliamperes`() {
        assertEquals(-420_000L, BatterySource.normaliseCurrent(-420, charging = false))
        assertEquals(1_500_000L, BatterySource.normaliseCurrent(1_500, charging = true))
    }

    @Test
    fun `an unknown current is dropped`() {
        assertNull(BatterySource.normaliseCurrent(Int.MIN_VALUE, charging = false))
    }

    @Test
    fun `a full reading yields every series`() {
        val v = values(BatteryReading(level = 78, scale = 100, charging = true, tempDeciC = 312, voltageMv = 4_050, currentRaw = 900_000))
        assertEquals(78L, v[SeriesId.BATTERY_LEVEL])
        assertEquals(1_000L, v[SeriesId.BATTERY_CHARGING])
        assertEquals(312L, v[SeriesId.BATTERY_TEMP_DECI_C])
        assertEquals(4_050L, v[SeriesId.BATTERY_VOLTAGE_MV])
        assertEquals(900_000L, v[SeriesId.BATTERY_CURRENT_UA])
    }

    @Test
    fun `missing extras and a scale other than 100 are handled`() {
        val v = values(BatteryReading(level = 3, scale = 4, charging = false, tempDeciC = null, voltageMv = null, currentRaw = null))
        assertEquals(mapOf(SeriesId.BATTERY_LEVEL to 75L, SeriesId.BATTERY_CHARGING to 0L), v)
        assertEquals(emptyList<SeriesValue>(), BatterySource { null }.sample(0))
    }
}
