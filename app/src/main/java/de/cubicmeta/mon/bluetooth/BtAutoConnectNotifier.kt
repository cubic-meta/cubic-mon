package de.cubicmeta.mon.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import de.cubicmeta.mon.R
import de.cubicmeta.mon.ui.MainActivity

/**
 * Reports a connect of a device the user marked "do not connect automatically". Android does not
 * let an ordinary app block or drop another app's or the system's Bluetooth connection (that
 * needs BLUETOOTH_PRIVILEGED), so the notification leads to the system's Bluetooth settings,
 * where the device's profiles can be switched off.
 */
class BtAutoConnectNotifier(
    context: Context,
    private val marked: suspend () -> Set<String>,
) {
    private val app = context.applicationContext

    /** A connect that opened a new session; a repeat report of the same link stays silent. */
    @SuppressLint("MissingPermission") // POST_NOTIFICATIONS is checked in canPost().
    suspend fun onConnected(info: BtDeviceInfo, newSession: Boolean) {
        if (!shouldNotify(info.address, newSession, marked())) return
        if (!canPost()) return
        createChannel()
        val name = info.alias?.takeIf { it.isNotBlank() } ?: info.name?.takeIf { it.isNotBlank() } ?: info.address
        val title = app.getString(R.string.bt_autoconnect_notification_title, name)
        val text = app.getString(R.string.bt_autoconnect_notification_text)
        val notification = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mon)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setColor(ContextCompat.getColor(app, R.color.brand_teal))
            .setContentIntent(bluetoothSettings(info.address))
            .addAction(0, app.getString(R.string.bt_open_bluetooth_settings), bluetoothSettings(info.address))
            .addAction(0, app.getString(R.string.bt_autoconnect_details), openDevice(info.address))
            .build()
        runCatching { NotificationManagerCompat.from(app).notify(TAG, notificationId(info.address), notification) }
    }

    /** The link is gone, so is the reason for the notification. */
    fun onDisconnected(address: String) {
        runCatching { NotificationManagerCompat.from(app).cancel(TAG, notificationId(address)) }
    }

    private fun canPost(): Boolean =
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(app).areNotificationsEnabled()

    /** Also needed here: the manifest receiver can fire before the service ever created channels. */
    private fun createChannel() {
        app.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                app.getString(R.string.bt_autoconnect_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = app.getString(R.string.bt_autoconnect_channel_description) },
        )
    }

    private fun bluetoothSettings(address: String): PendingIntent = PendingIntent.getActivity(
        app, notificationId(address),
        Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun openDevice(address: String): PendingIntent = PendingIntent.getActivity(
        app, notificationId(address),
        Intent(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_BT_DEVICE, address),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val CHANNEL_ID = "bt_autoconnect"
        private const val TAG = "bt_autoconnect"

        /** Notify once per new link, only for marked devices. */
        fun shouldNotify(address: String, newSession: Boolean, marked: Set<String>): Boolean =
            newSession && address in marked

        /** Stable per device; the tag keeps it apart from the service's and budget notification ids. */
        fun notificationId(address: String): Int = address.uppercase().hashCode()
    }
}
