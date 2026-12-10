package de.cubicmeta.mon.ui

import de.cubicmeta.mon.history.db.BtBattery
import org.junit.Assert.assertEquals
import org.junit.Test

class BatteryTrendChartTest {
    private fun b(t: Long, level: Int) = BtBattery("A", t, level)

    @Test
    fun oneSlotKeepsTheLastReportAndSinglePointsAreDropped() {
        val lines = batteryChartLines(
            listOf(listOf(b(10, 90), b(15, 85), b(30, 80)), listOf(b(50, 70))),
            toX = { it / 10 },
            slotCount = 100,
        )
        assertEquals(listOf(listOf(1L to 85.0, 3L to 80.0)), lines)
    }

    @Test
    fun pointsAreClippedToTheWindow() {
        val lines = batteryChartLines(listOf(listOf(b(-50, 90), b(2_000, 80))), toX = { it / 10 }, slotCount = 100)
        assertEquals(listOf(listOf(0L to 90.0, 100L to 80.0)), lines)
    }
}
