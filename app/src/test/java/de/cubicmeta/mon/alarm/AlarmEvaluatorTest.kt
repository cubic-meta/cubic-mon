package de.cubicmeta.mon.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmEvaluatorTest {
    private val below20 = Alarm(id = 1, metric = AlarmMetric.BATTERY_LEVEL, lower = 20, minDurationMs = 60_000)

    /** Feeds one value per [stepMs] and returns the times that notified. */
    private fun run(alarm: Alarm, values: List<Long?>, stepMs: Long = 10_000, start: AlarmState = AlarmState()): Pair<List<Long>, AlarmState> {
        var state = start
        val notified = mutableListOf<Long>()
        values.forEachIndexed { i, v ->
            val now = i * stepMs
            val step = AlarmEvaluator.step(alarm, state, v, now)
            state = step.state
            if (step.notify) notified += now
        }
        return notified to state
    }

    @Test
    fun `fires only after the value stayed outside for the minimum duration`() {
        val (notified, state) = run(below20, List(8) { 15L })
        // Outside since 0, so the 60 s are full at 60 000.
        assertEquals(listOf(60_000L), notified)
        assertTrue(state.firing)
    }

    @Test
    fun `a short spike does not fire`() {
        val (notified, _) = run(below20, listOf(15L, 15L, 15L, 50L, 15L, 15L, 15L, 15L, 15L))
        assertTrue(notified.isEmpty())
    }

    @Test
    fun `upper limit and a range`() {
        val range = Alarm(metric = AlarmMetric.BATTERY_TEMPERATURE, lower = 100, upper = 400, minDurationMs = 10_000)
        assertEquals(listOf(10_000L), run(range, listOf(450L, 450L, 450L)).first)
        assertEquals(listOf(10_000L), run(range, listOf(50L, 50L, 50L)).first)
        assertTrue(run(range, listOf(400L, 100L, 250L)).first.isEmpty())
    }

    @Test
    fun `once mode notifies a single time while the value stays outside`() {
        val (notified, _) = run(below20, List(100) { 10L })
        assertEquals(1, notified.size)
    }

    @Test
    fun `repeat mode notifies again after the interval`() {
        val alarm = below20.copy(repeatEveryMs = 300_000)
        val (notified, _) = run(alarm, List(80) { 10L })
        assertEquals(listOf(60_000L, 360_000L, 660_000L), notified)
    }

    @Test
    fun `re-arms only after the value was back inside for the minimum duration`() {
        // Fires at 60 s, back inside for 30 s only (not re-armed), outside again: no new alarm.
        val brief = List(7) { 10L } + List(3) { 50L } + List(10) { 10L }
        assertEquals(listOf(60_000L), run(below20, brief).first)
        // Back inside for 60 s re-arms; the next crossing fires after its own 60 s.
        val long = List(7) { 10L } + List(7) { 50L } + List(7) { 10L }
        assertEquals(listOf(60_000L, 200_000L), run(below20, long).first)
    }

    @Test
    fun `a persisted firing state does not notify again after a restart`() {
        val (notified, _) = run(below20, List(20) { 10L }, start = AlarmState(firing = true, lastNotifiedMs = -5_000))
        assertTrue(notified.isEmpty())
    }

    @Test
    fun `missing values keep the timer for a while, a long gap restarts it`() {
        val shortGap = listOf(10L, null, null, 10L, 10L, 10L, 10L)
        assertEquals(listOf(60_000L), run(below20, shortGap).first)
        // 10 min without a value: the outside time before the gap does not count.
        val longGap = listOf(10L, 10L, 10L) + List(60) { null } + List(7) { 10L }
        assertEquals(listOf(690_000L), run(below20, longGap).first)
    }

    @Test
    fun `a disabled alarm never fires and forgets its state`() {
        val (notified, state) = run(below20.copy(enabled = false), List(20) { 10L }, start = AlarmState(firing = true))
        assertTrue(notified.isEmpty())
        assertFalse(state.firing)
        assertNull(state.outsideSinceMs)
    }

    @Test
    fun `flag alarms fire while on or off`() {
        val (lower, upper) = Alarm.flagLimits(whenOn = true)
        val whileOn = Alarm(metric = AlarmMetric.BATTERY_CHARGING, lower = lower, upper = upper, minDurationMs = 10_000)
        assertEquals(listOf(10_000L), run(whileOn, listOf(1_000L, 1_000L)).first)
        assertTrue(run(whileOn, listOf(0L, 0L, 0L)).first.isEmpty())
        val (l2, u2) = Alarm.flagLimits(whenOn = false)
        val whileOff = whileOn.copy(lower = l2, upper = u2)
        assertEquals(listOf(10_000L), run(whileOff, listOf(0L, 0L)).first)
    }

    @Test
    fun `validity`() {
        assertTrue(below20.isValid)
        assertFalse(below20.copy(lower = null).isValid)
        assertFalse(below20.copy(upper = 10).isValid)
        assertFalse(below20.copy(upper = 20).isValid)
        assertTrue(below20.copy(upper = 21).isValid)
    }
}
