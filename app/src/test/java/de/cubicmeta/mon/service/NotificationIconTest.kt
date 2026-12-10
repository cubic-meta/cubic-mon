package de.cubicmeta.mon.service

import de.cubicmeta.mon.IconContent
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.sampling.LiveSeries
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.util.SpeedUnit
import org.junit.Assert.assertEquals
import org.junit.Test

/** The status bar icon must show a percentage for the gauge contents and a rate for the network ones. */
class NotificationIconTest {

    private fun settings(content: IconContent) =
        Settings(unit = SpeedUnit.BYTES, iconContent = content)

    @Test
    fun memoryContentShowsPercent() {
        // 12.3 % arrives as 123 permille, scaled by 1000 the same way the network rates are.
        val text = NotificationFactory.iconText(123L * 1_000, settings(IconContent.MEMORY))
        assertEquals("12 %", text.toString())
    }

    @Test
    fun gaugeContentOfZeroShowsZeroPercent() {
        val text = NotificationFactory.iconText(0L, settings(IconContent.MEMORY))
        assertEquals("0 %", text.toString())
    }

    @Test
    fun batteryAndCpuContentsShowPercentAndMilliamps() {
        val series = LiveSeries(0, mapOf(SeriesId.BATTERY_LEVEL to 78L, SeriesId.BATTERY_CURRENT_UA to -420_000L, SeriesId.CPU_FREQ_PERMILLE to 455L))
        val battery = settings(IconContent.BATTERY_PERCENT)
        assertEquals("78 %", NotificationFactory.iconText(NotificationFactory.iconValue(null, null, battery, series), battery).toString())
        val current = settings(IconContent.BATTERY_CURRENT)
        assertEquals("420 mA", NotificationFactory.iconText(NotificationFactory.iconValue(null, null, current, series), current).toString())
        val cpu = settings(IconContent.CPU_PERCENT)
        assertEquals("46 %", NotificationFactory.iconText(NotificationFactory.iconValue(null, null, cpu, series), cpu).toString())
    }

    @Test
    fun networkContentStillShowsARate() {
        val text = NotificationFactory.iconText(2_048L, settings(IconContent.TOTAL))
        assertEquals("2.0 kB/s", text.toString())
    }
}
