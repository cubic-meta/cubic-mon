package de.cubicmeta.mon.ui

import android.Manifest
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.os.Build
import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.R
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.bluetooth.BtProfile
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.history.SeriesUnit
import de.cubicmeta.mon.history.db.BtDevice
import de.cubicmeta.mon.sampling.Availability

/** Bluetooth on/off, the connected count, every recorded device, and the adapter history. */
@Composable
fun BluetoothPage(
    state: BluetoothState?,
    settings: Settings,
    availability: Availability,
    history: HistoryState?,
    range: HistoryRange,
    onRangeChange: (HistoryRange) -> Unit,
    onOpenDevice: (String) -> Unit,
    onPermissionGranted: () -> Unit,
    /** The alarms card of the page, placed above the permissions. */
    alarms: @Composable () -> Unit = {},
) {
    val access = rememberBluetoothAccess()
    LaunchedEffect(access.granted) { if (access.granted) onPermissionGranted() }
    val enabled = settings.enabledFor(Indicator.BLUETOOTH)
    // Unsupported or switched off, the banner on top of the page says so; the recorded devices
    // and the history stay visible.
    when {
        availability == Availability.UNSUPPORTED -> Unit
        // The way to fix it on top; charts that cannot fill up would only push it down.
        !access.granted -> {
            IndicatorOffCard(R.string.bluetooth_permission_needed)
            PermissionCard(rows = listOfNotNull(bluetoothAccessRow(access)))
            return
        }
        else -> {
            LiveCard(label = stringResource(R.string.live_values)) {
                BigValue(
                    stringResource(R.string.bluetooth_adapter),
                    state?.let { stringResource(if (it.live.adapterOn) R.string.bluetooth_on else R.string.bluetooth_off) },
                    "", chartColor(0),
                    off = !enabled,
                )
                BigValue(
                    stringResource(R.string.bluetooth_connected_now),
                    state?.let { if (it.live.adapterOn) it.live.connected.size.toString() else "0" },
                    "", chartColor(1),
                    info = SeriesId.BLUETOOTH_CONNECTED.info,
                    off = !enabled,
                )
            }
            Text(stringResource(R.string.bluetooth_devices), style = MaterialTheme.typography.titleMedium)
            val devices = state?.sortedDevices.orEmpty()
            if (devices.isEmpty()) {
                IndicatorOffCard(R.string.bluetooth_no_devices)
            } else {
                devices.forEach { device ->
                    DeviceCard(device, connected = state != null && device.address in state.live.connected, nowMs = state?.nowMs ?: 0L) {
                        onOpenDevice(device.address)
                    }
                }
            }
        }
    }

    if (availability != Availability.UNSUPPORTED && showsHistory(Indicator.BLUETOOTH, settings, history, range)) {
        HistoryHeading(range, onRangeChange)
        val count = SeriesSpec(SeriesId.BLUETOOTH_CONNECTED, stringResource(R.string.bluetooth_connected_count), chartColor(1), area = true)
        val on = SeriesSpec(SeriesId.BLUETOOTH_ON, stringResource(R.string.bluetooth_on_share), chartColor(0), area = true)
        ChartCard(stringResource(R.string.bluetooth_connected_count), history, range, listOf(count), SeriesUnit.LEVEL)
        ChartCard(stringResource(R.string.bluetooth_on_share), history, range, listOf(on), SeriesUnit.FLAG, height = 160.dp)
        SeriesSummaryCard(history, range, listOf(count to SeriesUnit.LEVEL, on to SeriesUnit.FLAG), off = settings.disabled)
    }
    alarms()
    PermissionCard(rows = listOfNotNull(bluetoothAccessRow(access)))
}

@Composable
private fun DeviceCard(device: BtDevice, connected: Boolean, nowMs: Long, onClick: () -> Unit) {
    val context = LocalContext.current
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = if (connected) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else CardDefaults.cardColors(),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_bluetooth), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(device.displayName, style = MaterialTheme.typography.titleMedium)
                val status = when {
                    connected && device.lastConnectedMs != null ->
                        stringResource(R.string.bluetooth_connected_since, DateUtils.formatDateTime(context, device.lastConnectedMs, timeFlags(device.lastConnectedMs, nowMs)))
                    device.lastConnectedMs != null ->
                        stringResource(R.string.bluetooth_last_connected, relativeTime(device.lastConnectedMs, nowMs))
                    else -> null
                }
                val kind = stringResource(kindLabel(device.majorClass))
                Text(
                    listOfNotNull(kind, status).joinToString(SeriesFormat.SEPARATOR),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    batteryLine(device, nowMs),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                painterResource(R.drawable.ic_chevron_right),
                contentDescription = stringResource(R.string.details),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/** "80 % · 5 min. ago", or that the device never reported a level. */
@Composable
internal fun batteryLine(device: BtDevice, nowMs: Long): String {
    val level = device.lastBattery
    val at = device.lastBatteryMs
    return if (level != null && at != null) {
        stringResource(R.string.bluetooth_battery_age, level, relativeTime(at, nowMs))
    } else {
        stringResource(R.string.bluetooth_battery_unknown)
    }
}

/** "5 minutes ago", "yesterday", … in the device language. */
internal fun relativeTime(timeMs: Long, nowMs: Long): String =
    DateUtils.getRelativeTimeSpanString(timeMs, maxOf(nowMs, timeMs), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()

/** Time only for today, date and time otherwise. */
internal fun timeFlags(timeMs: Long, nowMs: Long): Int =
    if (DateUtils.isToday(timeMs) && nowMs - timeMs < 86_400_000L) {
        DateUtils.FORMAT_SHOW_TIME
    } else {
        DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
    }

@StringRes
internal fun kindLabel(majorClass: Int?): Int = when (majorClass) {
    BluetoothClass.Device.Major.AUDIO_VIDEO -> R.string.bt_kind_audio
    BluetoothClass.Device.Major.PERIPHERAL -> R.string.bt_kind_input
    BluetoothClass.Device.Major.WEARABLE -> R.string.bt_kind_wearable
    BluetoothClass.Device.Major.PHONE -> R.string.bt_kind_phone
    BluetoothClass.Device.Major.COMPUTER -> R.string.bt_kind_computer
    BluetoothClass.Device.Major.HEALTH -> R.string.bt_kind_health
    BluetoothClass.Device.Major.TOY -> R.string.bt_kind_toy
    BluetoothClass.Device.Major.IMAGING -> R.string.bt_kind_imaging
    BluetoothClass.Device.Major.NETWORKING -> R.string.bt_kind_network
    else -> R.string.bt_kind_other
}

@StringRes
internal fun transportLabel(type: Int): Int? = when (type) {
    BluetoothDevice.DEVICE_TYPE_CLASSIC -> R.string.bt_transport_classic
    BluetoothDevice.DEVICE_TYPE_LE -> R.string.bt_transport_le
    BluetoothDevice.DEVICE_TYPE_DUAL -> R.string.bt_transport_dual
    else -> null
}

@StringRes
internal fun profileLabel(profile: BtProfile): Int = when (profile) {
    BtProfile.A2DP -> R.string.bt_profile_a2dp
    BtProfile.HEADSET -> R.string.bt_profile_headset
    BtProfile.LE_AUDIO -> R.string.bt_profile_le_audio
    BtProfile.HEARING_AID -> R.string.bt_profile_hearing_aid
    BtProfile.GATT -> R.string.bt_profile_gatt
}

/** BLUETOOTH_CONNECT from API 31 on; below that the install-time BLUETOOTH permission is enough. */
@Composable
fun rememberBluetoothAccess(): AccessState {
    val context = LocalContext.current
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return AccessState(granted = true) {}
    return rememberRuntimePermission(Manifest.permission.BLUETOOTH_CONNECT) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    }
}

/** The permission card row for nearby devices; none below API 31, where nothing has to be granted. */
@Composable
fun bluetoothAccessRow(access: AccessState): AccessRow? =
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        null
    } else {
        AccessRow(
            title = stringResource(R.string.bluetooth_permission_title),
            explanation = stringResource(R.string.bluetooth_permission_explanation),
            satisfied = access.granted,
            action = AccessAction.Button(stringResource(R.string.allow), access.request),
            revoke = access.revoke,
        )
    }
