package de.cubicmeta.mon.bluetooth

import de.cubicmeta.mon.history.db.BtBattery
import de.cubicmeta.mon.history.db.BtSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothStatsTest {
    private val min = 60_000L
    private val hour = 60 * min
    private fun s(start: Long, end: Long?) = BtSession("A", start, end)
    private fun b(t: Long, level: Int) = BtBattery("A", t, level)

    @Test
    fun connectedTimeClipsToTheWindowAndCountsARunningSessionUpToNow() {
        val sessions = listOf(s(0, 2 * hour), s(3 * hour, null))
        // Window from 1 h: 1 h of the first session plus 1 h of the running one (now = 4 h).
        assertEquals(2 * hour, BluetoothStats.connectedMs(sessions, fromMs = hour, nowMs = 4 * hour))
    }

    @Test
    fun connectionsCountOnlySessionsStartedInTheWindow() {
        val sessions = listOf(s(0, 2 * hour), s(3 * hour, null))
        assertEquals(1, BluetoothStats.connectionsSince(sessions, hour))
    }

    @Test
    fun drainIsTheSlopeSinceTheLastRise() {
        // Charged from 50 to 90 in between, then 90 → 70 over two hours: 10 %/h.
        val points = listOf(b(0, 60), b(hour, 50), b(2 * hour, 90), b(3 * hour, 80), b(4 * hour, 70))
        assertEquals(10.0, BluetoothStats.drainPerHour(points, sessionStartMs = null)!!, 0.001)
    }

    @Test
    fun drainUsesOnlyTheNewestSession() {
        val points = listOf(b(0, 100), b(hour, 20), b(5 * hour, 100), b(6 * hour, 95))
        assertEquals(5.0, BluetoothStats.drainPerHour(points, sessionStartMs = 5 * hour)!!, 0.001)
    }

    @Test
    fun noDrainWithoutEnoughTimeOrWithoutADrop() {
        assertNull(BluetoothStats.drainPerHour(listOf(b(0, 80), b(10 * min, 70)), null))
        assertNull(BluetoothStats.drainPerHour(listOf(b(0, 80), b(2 * hour, 80)), null))
        assertNull(BluetoothStats.drainPerHour(listOf(b(0, 80)), null))
    }

    @Test
    fun segmentsSplitBySessionAndAreHeldToTheSessionEnd() {
        val sessions = listOf(s(0, 2 * hour), s(5 * hour, null))
        val points = listOf(b(0, 90), b(hour, 80), b(5 * hour, 100), b(6 * hour, 95))
        val segments = BluetoothStats.chartSegments(points, sessions, nowMs = 7 * hour)
        assertEquals(2, segments.size)
        // The first is held at 80 until the disconnect, the running one at 95 until now.
        assertEquals(b(2 * hour, 80), segments[0].last())
        assertEquals(b(7 * hour, 95), segments[1].last())
    }

    @Test
    fun pointsOutsideSessionsSplitAtLongGaps() {
        val points = listOf(b(0, 90), b(hour, 80), b(5 * hour, 100))
        val segments = BluetoothStats.segments(points, emptyList(), nowMs = 6 * hour)
        assertEquals(listOf(2, 1), segments.map { it.size })
    }

    @Test
    fun onlyPairedDevicesAreRecorded() {
        fun info(bonded: Boolean, name: String?, alias: String? = null) = BtDeviceInfo("A", name, alias, null, 0, bonded)
        assertTrue(BluetoothStats.worthRecording(info(bonded = true, name = null)))
        assertFalse(BluetoothStats.worthRecording(info(bonded = false, name = "Watch")))
        assertFalse(BluetoothStats.worthRecording(info(bonded = false, name = null, alias = "Watch")))
        assertFalse(BluetoothStats.worthRecording(info(bonded = false, name = " ")))
    }

    @Test
    fun profilesDecodeFromBits() {
        assertEquals(listOf(BtProfile.A2DP, BtProfile.HEADSET), BtProfile.of(3))
        assertEquals(emptyList<BtProfile>(), BtProfile.of(0))
    }
}
