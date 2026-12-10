package de.cubicmeta.mon.alarm

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmMonitorTest {
    private class Store(var alarms: List<Alarm>) {
        val saves = mutableListOf<Triple<Long, Boolean, Long?>>()
        val notified = mutableListOf<Pair<Long, Long>>()

        val monitor = AlarmMonitor(
            alarms = { alarms },
            saveState = { id, firing, last ->
                saves += Triple(id, firing, last)
                // Mirrors the database, whose flow hands the new state back.
                alarms = alarms.map { if (it.id == id) it.copy(firing = firing, lastNotifiedMs = last) else it }
            },
            notify = { alarm, value -> notified += alarm.id to value },
        )
    }

    private val hot = Alarm(id = 7, metric = AlarmMetric.BATTERY_TEMPERATURE, upper = 400, minDurationMs = 10_000)

    @Test
    fun `notifies once and persists the state only when it changes`() = runTest {
        val store = Store(listOf(hot))
        for (t in 0L..60_000L step 1_000) store.monitor.check(t, mapOf(AlarmMetric.BATTERY_TEMPERATURE to 450L))
        assertEquals(listOf(7L to 450L), store.notified)
        assertEquals(listOf(Triple(7L, true, 10_000L)), store.saves)
    }

    @Test
    fun `a restarted monitor keeps quiet about an alarm that already fired`() = runTest {
        val store = Store(listOf(hot.copy(firing = true, lastNotifiedMs = 0)))
        for (t in 0L..60_000L step 1_000) store.monitor.check(t, mapOf(AlarmMetric.BATTERY_TEMPERATURE to 450L))
        assertTrue(store.notified.isEmpty())
    }

    @Test
    fun `editing an alarm restarts its evaluation`() = runTest {
        val store = Store(listOf(hot))
        for (t in 0L..9_000L step 1_000) store.monitor.check(t, mapOf(AlarmMetric.BATTERY_TEMPERATURE to 450L))
        // A new limit 1 s before the old timer would have fired: the 10 s start over.
        store.alarms = listOf(hot.copy(upper = 420))
        store.monitor.check(10_000, mapOf(AlarmMetric.BATTERY_TEMPERATURE to 450L))
        assertTrue(store.notified.isEmpty())
        store.monitor.check(20_000, mapOf(AlarmMetric.BATTERY_TEMPERATURE to 450L))
        assertEquals(listOf(7L to 450L), store.notified)
    }

    @Test
    fun `other metrics do not affect an alarm`() = runTest {
        val store = Store(listOf(hot))
        for (t in 0L..60_000L step 1_000) store.monitor.check(t, mapOf(AlarmMetric.BATTERY_LEVEL to 450L))
        assertTrue(store.notified.isEmpty())
        assertTrue(store.saves.isEmpty())
    }
}
