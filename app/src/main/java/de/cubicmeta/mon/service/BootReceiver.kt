package de.cubicmeta.mon.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import de.cubicmeta.mon.container
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Restarts monitoring after a reboot or an app update, if the user enabled it. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return
        val result = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val settings = context.container.settings.settings.first()
                if (settings.startOnBoot && settings.anyIndicatorEnabled) {
                    MonitorService.start(context)
                }
            } finally {
                result.finish()
            }
        }
    }
}
