package de.cubicmeta.mon.ui

import de.cubicmeta.mon.AppPage
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.R
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.history.OffPeriod
import de.cubicmeta.mon.history.SeriesBucket
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.history.Tier
import de.cubicmeta.mon.sampling.Availability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InactivePagesTest {
    private val all: (Indicator) -> Availability = { Availability.OK }

    @Test
    fun aPageIsInactiveOnlyWhenAllItsIndicatorsAreOff() {
        val batteryOff = Settings(enabled = Indicator.defaults - Indicator.BATTERY)
        // Screen-on time still records on the battery page.
        assertTrue(pageActive(AppPage.BATTERY, batteryOff, all))
        assertEquals(PageNotice.PrimaryOff(R.string.battery_indicator_off), pageNotice(AppPage.BATTERY, batteryOff, all))

        val bothOff = Settings(enabled = Indicator.defaults - Indicator.BATTERY - Indicator.SCREEN)
        assertFalse(pageActive(AppPage.BATTERY, bothOff, all))
        assertEquals(PageNotice.Inactive, pageNotice(AppPage.BATTERY, bothOff, all))
    }

    @Test
    fun theOverviewIsAlwaysActive() {
        val none = Settings(enabled = emptySet())
        assertTrue(pageActive(AppPage.OVERVIEW, none, all))
        assertNull(pageNotice(AppPage.OVERVIEW, none, all))
    }

    @Test
    fun anUnsupportedIndicatorMakesItsPageInactive() {
        val noCpu: (Indicator) -> Availability = { if (it == Indicator.CPU) Availability.UNSUPPORTED else Availability.OK }
        val settings = Settings()
        assertFalse(pageActive(AppPage.CPU, settings, noCpu))
        assertEquals(PageNotice.Unsupported(R.string.cpu_unsupported), pageNotice(AppPage.CPU, settings, noCpu))
    }

    @Test
    fun offSpansAreClippedToTheWindow() {
        val state = HistoryState(
            HistoryRange.FIVE_MINUTES, windowStartMs = 1_000, windowEndMs = 2_000, buckets = emptyList(),
            off = mapOf(Indicator.CPU to listOf(OffPeriod(500, 1_200), OffPeriod(1_500, null), OffPeriod(100, 900))),
        )
        assertEquals(listOf(1_000L..1_200L, 1_500L..2_000L), state.offSpans(Indicator.CPU))
        assertTrue(state.hasAnyOf(Indicator.CPU))
        assertFalse(state.hasAnyOf(Indicator.BATTERY))
    }

    @Test
    fun valuesInTheWindowCountAsHistory() {
        val state = HistoryState(
            HistoryRange.FIVE_MINUTES, windowStartMs = 0, windowEndMs = 1_000, buckets = emptyList(),
            series = mapOf(SeriesId.SCREEN_ON to listOf(SeriesBucket(SeriesId.SCREEN_ON, Tier.MINUTE, 0, 1_000, 1_000, 1, 1))),
        )
        assertTrue(state.hasAnyOf(Indicator.SCREEN))
        val off = Settings(enabled = Indicator.defaults - Indicator.SCREEN)
        assertTrue(showsHistory(Indicator.SCREEN, off, state, HistoryRange.FIVE_MINUTES))
        assertFalse(showsHistory(Indicator.LATENCY, off, state, HistoryRange.FIVE_MINUTES))
    }
}
