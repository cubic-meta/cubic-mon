package de.cubicmeta.mon.sampling

import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.history.SeriesId

/**
 * Whether the screen is on, as 0/1000 so the bucket average is the on-time share. The loop
 * only ticks every 30 s with the screen off, so a transition is attributed up to 30 s late.
 */
class ScreenOnSource(private val screenOn: () -> Boolean) : IndicatorSource {
    override val indicator = Indicator.SCREEN

    override fun availability() = Availability.OK

    override fun sample(nowMs: Long): List<SeriesValue> =
        listOf(SeriesValue(SeriesId.SCREEN_ON, if (screenOn()) 1_000 else 0))
}
