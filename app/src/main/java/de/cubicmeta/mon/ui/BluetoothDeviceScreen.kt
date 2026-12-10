package de.cubicmeta.mon.ui

import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.provider.Settings as SystemSettings
import android.text.format.DateUtils
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import de.cubicmeta.mon.R
import de.cubicmeta.mon.bluetooth.BluetoothStats
import de.cubicmeta.mon.bluetooth.BtProfile
import de.cubicmeta.mon.history.db.BtDevice
import de.cubicmeta.mon.util.Formatters

/** The ranges that make sense for a device that reports its battery a few times an hour. */
internal val DEVICE_RANGES = listOf(HistoryRange.DAY, HistoryRange.MONTH, HistoryRange.YEAR, HistoryRange.ALL)

/** One device: battery now and over time, its connection statistics, what it is, and "remove". */
@Composable
fun BluetoothDeviceScreen(
    detail: BluetoothDetail?,
    connected: Boolean,
    noAutoConnect: Boolean,
    onNoAutoConnectChange: (String, Boolean) -> Unit,
    onRangeChange: (HistoryRange) -> Unit,
    onForget: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (detail == null) return@Column
        val device = detail.device
        val now = detail.nowMs
        val locale = LocalLocale.current.platformLocale
        val context = LocalContext.current
        val sessions = detail.sessions
        val running = sessions.firstOrNull { it.endMs == null }
        val currentStart = if (connected) running?.startMs else null

        // Battery: the level now, the drain of the running discharge, and the chart.
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.bt_battery), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    // The label says how old the level is; a device reports only now and then.
                    val age = device.lastBatteryMs?.let { relativeTime(it, now) } ?: stringResource(R.string.bluetooth_battery_unknown)
                    BigValue(age, device.lastBattery?.toString(), "%", chartColor(0))
                }
                BluetoothStats.drainPerHour(detail.battery, BluetoothStats.lastSession(sessions)?.startMs)?.let { drain ->
                    Text(
                        stringResource(R.string.bt_drain, String.format(locale, "%.1f %%", drain)),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DEVICE_RANGES.forEach {
                        FilterChip(selected = it == detail.range, onClick = { onRangeChange(it) }, label = { Text(stringResource(it.label)) })
                    }
                }
                val segments = BluetoothStats.chartSegments(detail.battery, sessions, now)
                if (segments.none { it.size >= 2 }) {
                    Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.bt_no_battery_history), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    }
                } else {
                    BatteryTrendChart(segments, detail.range, detail.windowStartMs, now, chartColor(0))
                }
            }
        }

        // Connections: today, the last 30 days, the last session and the last disconnect.
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.bt_connections), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val dayStart = startOfToday(now)
                val monthStart = now - 30 * BluetoothStats.DAY_MS
                FactRow(
                    stringResource(R.string.bt_today),
                    stringResource(
                        R.string.bt_count_duration,
                        BluetoothStats.connectionsSince(sessions, dayStart),
                        Formatters.duration(BluetoothStats.connectedMs(sessions, dayStart, now)),
                    ),
                )
                FactRow(
                    stringResource(R.string.bt_last_30_days),
                    stringResource(
                        R.string.bt_count_duration,
                        BluetoothStats.connectionsSince(sessions, monthStart),
                        Formatters.duration(BluetoothStats.connectedMs(sessions, monthStart, now)),
                    ),
                )
                BluetoothStats.lastSession(sessions)?.let { last ->
                    val duration = Formatters.duration(BluetoothStats.durationMs(last, now))
                    FactRow(
                        stringResource(R.string.bt_last_session),
                        if (last.endMs == null && currentStart != null) stringResource(R.string.bt_running, duration) else duration,
                    )
                }
                device.lastDisconnectedMs?.let { FactRow(stringResource(R.string.bt_last_disconnected), relativeTime(it, now)) }
            }
        }

        if (sessions.isNotEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.bt_recent_sessions), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    sessions.take(RECENT_SESSIONS).forEach { s ->
                        val end = s.endMs ?: now
                        val span = DateUtils.formatDateRange(context, s.startMs, end, timeFlags(s.startMs, now))
                        Text(
                            stringResource(R.string.bt_session_line, span, Formatters.duration(end - s.startMs)),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }

        AutoConnectCard(device, noAutoConnect, onNoAutoConnectChange)

        // What the device is.
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.bt_device_details), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FactRow(stringResource(R.string.bt_type), stringResource(kindLabel(device.majorClass)))
                transportLabel(device.type)?.let { FactRow(stringResource(R.string.bt_transport), stringResource(it)) }
                val profiles = BtProfile.of(device.profiles)
                if (profiles.isNotEmpty()) {
                    FactRow(stringResource(R.string.bt_profiles), profiles.map { stringResource(profileLabel(it)) }.joinToString(", "))
                }
                FactRow(stringResource(R.string.bt_paired), stringResource(if (device.bonded) R.string.yes else R.string.no))
                FactRow(stringResource(R.string.bt_address), device.address)
                FactRow(
                    stringResource(R.string.bt_first_seen),
                    DateUtils.formatDateTime(context, device.firstSeenMs, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH),
                )
            }
        }

        var confirm by rememberSaveable { mutableStateOf(false) }
        TextButton(onClick = { confirm = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(stringResource(R.string.bt_forget), color = MaterialTheme.colorScheme.error)
        }
        if (confirm) {
            AlertDialog(
                onDismissRequest = { confirm = false },
                text = { Text(stringResource(R.string.bt_forget_confirm, device.displayName)) },
                confirmButton = {
                    TextButton(onClick = {
                        confirm = false
                        onForget(device.address)
                    }) { Text(stringResource(R.string.remove)) }
                },
                dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }
}

/**
 * "Do not connect automatically": Android gives ordinary apps no way to block or drop a
 * Bluetooth connection, so the switch only asks for a notification on each connect, and the text
 * explains where the system turns the automatic connect off.
 */
@Composable
private fun AutoConnectCard(device: BtDevice, marked: Boolean, onChange: (String, Boolean) -> Unit) {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.bt_autoconnect), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(value = marked, role = Role.Switch, onValueChange = { onChange(device.address, it) }),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.bt_autoconnect_notify), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Switch(checked = marked, onCheckedChange = null)
            }
            if (marked && !NotificationManagerCompat.from(context).areNotificationsEnabled()) {
                Text(stringResource(R.string.bt_autoconnect_notifications_off), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
            Text(
                stringResource(if (device.type == BluetoothDevice.DEVICE_TYPE_LE) R.string.bt_autoconnect_how_le else R.string.bt_autoconnect_how),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = {
                    runCatching { context.startActivity(Intent(SystemSettings.ACTION_BLUETOOTH_SETTINGS)) }
                },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) { Text(stringResource(R.string.bt_open_bluetooth_settings)) }
        }
    }
}

/** A label on the left and its value on the right; the value wraps instead of pushing the label out. */
@Composable
private fun FactRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}

private fun startOfToday(nowMs: Long): Long =
    java.time.Instant.ofEpochMilli(nowMs).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        .atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()

private const val RECENT_SESSIONS = 10
