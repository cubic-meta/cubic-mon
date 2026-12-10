package de.cubicmeta.mon.bluetooth

import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.sampling.Availability
import de.cubicmeta.mon.sampling.SeriesValue
import org.junit.Assert.assertEquals
import org.junit.Test

class BluetoothSourceTest {
    private fun source(supported: Boolean = true, permitted: Boolean = true, on: Boolean = true, count: Int = 2) =
        BluetoothSource({ supported }, { permitted }, { on }, { count })

    @Test
    fun availabilityFollowsAdapterThenPermission() {
        assertEquals(Availability.UNSUPPORTED, source(supported = false, permitted = false).availability())
        assertEquals(Availability.NEEDS_PERMISSION, source(permitted = false).availability())
        assertEquals(Availability.OK, source().availability())
    }

    @Test
    fun samplesOnFlagAndConnectedCount() {
        assertEquals(
            listOf(SeriesValue(SeriesId.BLUETOOTH_ON, 1_000), SeriesValue(SeriesId.BLUETOOTH_CONNECTED, 2)),
            source().sample(0),
        )
    }

    @Test
    fun aSwitchedOffAdapterHasNoConnections() {
        assertEquals(
            listOf(SeriesValue(SeriesId.BLUETOOTH_ON, 0), SeriesValue(SeriesId.BLUETOOTH_CONNECTED, 0)),
            source(on = false).sample(0),
        )
    }
}
