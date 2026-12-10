package de.cubicmeta.mon.util

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class FormattersTest {
    private fun rate(bps: Double, unit: SpeedUnit = SpeedUnit.BYTES) =
        Formatters.rate(bps, unit, Locale.ROOT).toString()

    @Test
    fun `bytes per second use one decimal below ten`() {
        assertEquals("0 B/s", rate(0.0))
        assertEquals("999 B/s", rate(999.0))
        assertEquals("1.0 kB/s", rate(1_000.0))
        assertEquals("1.2 MB/s", rate(1_234_567.0))
        assertEquals("12 MB/s", rate(12_345_678.0))
        assertEquals("850 kB/s", rate(850_000.0))
    }

    @Test
    fun `values that would round to 1000 move to the next unit`() {
        assertEquals("1.0 kB/s", rate(999.6))
        assertEquals("1.0 MB/s", rate(999_700.0))
        assertEquals("10 kB/s", rate(9_960.0))
    }

    @Test
    fun `bits multiply by eight`() {
        assertEquals("8.0 Mb/s", rate(1_000_000.0, SpeedUnit.BITS))
        assertEquals("800 b/s", rate(100.0, SpeedUnit.BITS))
    }

    @Test
    fun `invalid input shows zero`() {
        assertEquals("0 B/s", rate(Double.NaN))
        assertEquals("0 B/s", rate(Double.POSITIVE_INFINITY))
    }

    @Test
    fun `byte totals`() {
        assertEquals("1.5 GB", Formatters.bytes(1_500_000_000, Locale.ROOT).toString())
        assertEquals("512 B", Formatters.bytes(512, Locale.ROOT).toString())
    }

    @Test
    fun `value and unit are split for the icon`() {
        val formatted = Formatters.rate(1_234_567.0, SpeedUnit.BYTES, Locale.ROOT)
        assertEquals(FormattedValue("1.2", "MB/s"), formatted)
    }

    @Test
    fun `locale decimal separator is used`() {
        assertEquals("1,2 MB/s", Formatters.rate(1_234_567.0, SpeedUnit.BYTES, Locale.GERMANY).toString())
    }

    @Test
    fun `durations show the two largest parts`() {
        assertEquals("< 1 min", Formatters.duration(59_000))
        assertEquals("42 min", Formatters.duration(42 * 60_000L))
        assertEquals("1 h 28 min", Formatters.duration(88 * 60_000L))
        assertEquals("2 h", Formatters.duration(120 * 60_000L))
        assertEquals("3 d 4 h", Formatters.duration((3 * 24 + 4) * 3_600_000L + 59 * 60_000L))
        assertEquals("< 1 min", Formatters.duration(-5))
    }
}
