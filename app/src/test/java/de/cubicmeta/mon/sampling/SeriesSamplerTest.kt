package de.cubicmeta.mon.sampling

import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.history.SeriesId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeriesSamplerTest {
    private class FakeSource(
        override val indicator: Indicator,
        private val values: List<SeriesValue>,
        private var state: Availability = Availability.OK,
        private val failing: Boolean = false,
    ) : IndicatorSource {
        var samples = 0
        var resets = 0
        override fun availability() = state
        override fun sample(nowMs: Long): List<SeriesValue> {
            samples++
            if (failing) throw IllegalStateException("boom")
            return values
        }
        override fun reset() { resets++ }
    }

    private val battery = FakeSource(Indicator.BATTERY, listOf(SeriesValue(SeriesId.BATTERY_LEVEL, 80)))
    private val screen = FakeSource(Indicator.SCREEN, listOf(SeriesValue(SeriesId.SCREEN_ON, 1_000)))
    private val unsupported = FakeSource(Indicator.CPU, listOf(SeriesValue(SeriesId.CPU_FREQ_PERMILLE, 500)), Availability.UNSUPPORTED)
    private val broken = FakeSource(Indicator.SIGNAL, emptyList(), failing = true)
    private val errors = mutableListOf<IndicatorSource>()
    private var wall = 1_000L
    private var elapsed = 10_000L
    private val sampler = SeriesSampler(
        IndicatorRegistry(listOf(battery, screen, unsupported, broken)),
        { wall }, { elapsed },
        onError = { source, _ -> errors += source },
    )

    private fun tick(settings: Settings = Settings()): SeriesSample? {
        wall += 1_000
        elapsed += 1_000
        return sampler.sample(settings)
    }

    @Test
    fun `collects the values of every active source with one elapsed baseline`() {
        assertEquals(0, sampler.sample(Settings())!!.elapsedMs)
        val sample = tick()!!
        assertEquals(1_000, sample.elapsedMs)
        assertEquals(wall, sample.timeMs)
        assertEquals(
            setOf(SeriesId.BATTERY_LEVEL, SeriesId.SCREEN_ON),
            sample.values.map { it.series }.toSet(),
        )
    }

    @Test
    fun `a disabled or unsupported source is not sampled`() {
        tick(Settings(enabled = setOf(Indicator.BATTERY, Indicator.CPU)))
        assertEquals(1, battery.samples)
        assertEquals(0, screen.samples)
        assertEquals(0, unsupported.samples)
    }

    @Test
    fun `a throwing source is reported and skipped, the others still deliver`() {
        val sample = tick()!!
        assertEquals(listOf<IndicatorSource>(broken), errors)
        assertTrue(sample.values.any { it.series == SeriesId.BATTERY_LEVEL })
    }

    @Test
    fun `a source that is switched off gets reset once`() {
        tick()
        tick(Settings(enabled = setOf(Indicator.SCREEN)))
        tick(Settings(enabled = setOf(Indicator.SCREEN)))
        assertEquals(1, battery.resets)
        assertEquals(0, screen.resets)
    }

    @Test
    fun `nothing active yields no sample`() {
        assertNull(tick(Settings(enabled = setOf(Indicator.NETWORK))))
    }

    @Test
    fun `the registry reports availability per indicator`() {
        val registry = IndicatorRegistry(listOf(battery, unsupported))
        assertEquals(Availability.OK, registry.availability(Indicator.BATTERY))
        assertEquals(Availability.UNSUPPORTED, registry.availability(Indicator.CPU))
        // No source at all means the indicator has its own pipeline (network), not that it is missing.
        assertEquals(Availability.OK, registry.availability(Indicator.NETWORK))
    }

    @Test
    fun `the screen source reports 0 or 1000`() {
        var on = true
        val source = ScreenOnSource { on }
        assertEquals(1_000, source.sample(0).single().value)
        on = false
        assertEquals(0, source.sample(0).single().value)
    }
}
