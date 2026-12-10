package de.cubicmeta.mon.bluetooth

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.IntentCompat
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.container
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Records ACL connects and disconnects even while the service is not running (killed, or not
 * yet restarted after an update). The two actions are exempt from the background broadcast
 * limits, so a manifest receiver gets them. Writes are idempotent, so the service's own
 * receiver getting the same event does no harm.
 */
class BluetoothConnectionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val connected = when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> true
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> false
            else -> return
        }
        val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        val result = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val container = context.container
                if (container.settings.settings.first().enabledFor(Indicator.BLUETOOTH)) {
                    container.bluetooth.onAcl(device, connected).join()
                }
            } finally {
                result.finish()
            }
        }
    }
}
