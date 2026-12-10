package de.cubicmeta.mon.sampling

import de.cubicmeta.mon.history.SeriesId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalSourceTest {
    @Test
    fun `status and headroom are read once per interval`() {
        var status = 0
        var headroom = 0.4f
        val source = ThermalSource({ status }, { headroom }, intervalMs = 10_000)
        val first = source.sample(0).associate { it.series to it.value }
        assertEquals(mapOf(SeriesId.THERMAL_STATUS to 0L, SeriesId.THERMAL_HEADROOM_PERMILLE to 400L), first)
        status = 2
        assertTrue(source.sample(5_000).isEmpty())
        assertEquals(2L, source.sample(10_000).single { it.series == SeriesId.THERMAL_STATUS }.value)
    }

    @Test
    fun `an unknown headroom is skipped and only the status is kept`() {
        val source = ThermalSource({ 1 }, { Float.NaN })
        assertEquals(listOf(SeriesValue(SeriesId.THERMAL_STATUS, 1)), source.sample(0))
    }

    @Test
    fun `without either API the source is unsupported`() {
        assertEquals(Availability.UNSUPPORTED, ThermalSource(null, null).availability())
        assertEquals(Availability.OK, ThermalSource({ 0 }, null).availability())
    }

    @Test
    fun `reset makes the next sample due again`() {
        val source = ThermalSource({ 0 }, null)
        source.sample(0)
        source.reset()
        assertEquals(1, source.sample(1).size)
    }
}
