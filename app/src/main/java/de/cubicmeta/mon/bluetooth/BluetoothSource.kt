package de.cubicmeta.mon.bluetooth

import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.sampling.Availability
import de.cubicmeta.mon.sampling.IndicatorSource
import de.cubicmeta.mon.sampling.SeriesValue

/**
 * Whether Bluetooth is on (0/1000, so the bucket average is the on-time share) and how many
 * devices are connected. Both come from memory, so they are sampled every tick like the
 * screen-on flag: a throttled spanning value would only cover one tick of each minute.
 */
class BluetoothSource(
    private val supported: () -> Boolean,
    private val permitted: () -> Boolean,
    private val adapterOn: () -> Boolean,
    private val connectedCount: () -> Int,
) : IndicatorSource {
    override val indicator = Indicator.BLUETOOTH

    override fun availability(): Availability = when {
        !supported() -> Availability.UNSUPPORTED
        !permitted() -> Availability.NEEDS_PERMISSION
        else -> Availability.OK
    }

    override fun sample(nowMs: Long): List<SeriesValue> {
        val on = adapterOn()
        return listOf(
            SeriesValue(SeriesId.BLUETOOTH_ON, if (on) 1_000 else 0),
            SeriesValue(SeriesId.BLUETOOTH_CONNECTED, if (on) connectedCount().toLong() else 0),
        )
    }

    companion object {
        fun of(tracker: BluetoothTracker) = BluetoothSource(
            supported = { tracker.supported },
            permitted = tracker::hasPermission,
            adapterOn = { tracker.live.value.adapterOn },
            connectedCount = { tracker.live.value.connected.size },
        )
    }
}
