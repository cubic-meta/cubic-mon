package de.cubicmeta.mon.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import de.cubicmeta.mon.AppPage
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.sampling.Availability
import de.cubicmeta.mon.sampling.CpuFreqSource
import de.cubicmeta.mon.sampling.LiveSeries
import de.cubicmeta.mon.MemoryView
import de.cubicmeta.mon.R
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.history.Bucket
import de.cubicmeta.mon.sampling.GaugeReading
import de.cubicmeta.mon.sampling.LiveSpeed
import de.cubicmeta.mon.util.Formatters

/** The live values plus one card per detail page. */
@Composable
fun OverviewPage(
    speed: LiveSpeed?,
    gauge: GaugeReading?,
    live: LiveSeries?,
    settings: Settings,
    today: Bucket?,
    bluetooth: BluetoothState?,
    availability: (Indicator) -> Availability,
    onOpen: (AppPage) -> Unit,
) {
    val locale = LocalLocale.current.platformLocale
    LiveHeader(speed, gauge, live, settings, values = settings.headerValues, label = R.string.live_values)
    val bluetoothAccess = rememberBluetoothAccess()
    // Pages whose indicators are all off move below the others, greyed out but still clickable.
    val (active, inactive) = OVERVIEW_PAGES.partition { pageActive(it, settings, availability) }
    for (page in active + inactive) {
        val off = page in inactive
        if (off) {
            SummaryCard(page, line = stringResource(R.string.overview_inactive), inactive = true, onClick = { onOpen(page) })
            continue
        }
        when (page) {
            AppPage.BATTERY -> SummaryCard(
                page,
                line = when {
                    !settings.enabledFor(Indicator.BATTERY) -> stringResource(R.string.battery_indicator_off)
                    live?.get(SeriesId.BATTERY_LEVEL) != null -> SeriesFormat.batteryLine(
                        live[SeriesId.BATTERY_LEVEL], live[SeriesId.BATTERY_CURRENT_UA], live[SeriesId.BATTERY_TEMP_DECI_C],
                        charging = (live[SeriesId.BATTERY_CHARGING] ?: 0) > 0, locale = locale,
                    )
                    else -> stringResource(R.string.notification_starting)
                },
                onClick = { onOpen(page) },
            )
            AppPage.CPU -> SummaryCard(
                page,
                line = when {
                    live?.get(SeriesId.CPU_FREQ_PERMILLE) != null -> SeriesFormat.cpuLine(
                        live[SeriesId.CPU_FREQ_PERMILLE],
                        CpuFreqSource.CLUSTER_SERIES.mapNotNull { live[it] }.maxOrNull(),
                        live[SeriesId.THERMAL_STATUS]?.let { stringResource(SeriesFormat.thermalStatus(it)) },
                        locale = locale,
                    )
                    else -> stringResource(R.string.notification_starting)
                },
                onClick = { onOpen(page) },
            )
            AppPage.MEMORY -> SummaryCard(
                page,
                line = when {
                    !settings.memoryEnabled -> stringResource(R.string.memory_indicator_off)
                    gauge != null -> memoryUsedLine(gauge, settings.memoryView)
                    else -> stringResource(R.string.notification_starting)
                },
                onClick = { onOpen(page) },
            )
            AppPage.NETWORK -> SummaryCard(
                page,
                line = when {
                    !settings.networkEnabled -> stringResource(R.string.network_indicator_off)
                    today != null -> stringResource(R.string.today_totals, Formatters.bytes(today.rx), Formatters.bytes(today.tx))
                    else -> stringResource(R.string.notification_starting)
                },
                // The signal joins the totals on one line when it fits, otherwise it gets a line of its own.
                second = if (settings.networkEnabled && today != null) {
                    SeriesFormat.signalLine(
                        stringResource(R.string.signal_wifi), live?.get(SeriesId.WIFI_RSSI_DBM),
                        stringResource(R.string.signal_mobile), live?.get(SeriesId.MOBILE_DBM), locale,
                    )
                } else {
                    null
                },
                onClick = { onOpen(page) },
            )
            AppPage.BLUETOOTH -> SummaryCard(
                page,
                line = when {
                    !bluetoothAccess.granted -> stringResource(R.string.bluetooth_permission_needed)
                    bluetooth == null -> stringResource(R.string.notification_starting)
                    !bluetooth.live.adapterOn -> stringResource(R.string.bluetooth_overview_off)
                    else -> {
                        val connected = bluetooth.devices.filter { it.address in bluetooth.live.connected }
                        val lowest = connected.mapNotNull { it.lastBattery }.minOrNull()
                        val count = bluetooth.live.connected.size
                        if (lowest != null) {
                            stringResource(R.string.bluetooth_overview_lowest, count, lowest)
                        } else {
                            stringResource(R.string.bluetooth_overview_connected, count)
                        }
                    }
                },
                onClick = { onOpen(page) },
            )
            AppPage.OVERVIEW -> Unit
        }
    }
}

/** The detail pages in the order the overview lists them while all are active. */
private val OVERVIEW_PAGES = listOf(AppPage.BATTERY, AppPage.CPU, AppPage.MEMORY, AppPage.NETWORK, AppPage.BLUETOOTH)

/**
 * [first] and [second] side by side with a separator when the width allows, otherwise [second]
 * on its own line without the separator; neither part is ever broken in the middle.
 */
@Composable
internal fun OneOrTwoLines(first: String, second: String?, style: TextStyle, color: Color) {
    if (second == null) {
        Text(first, style = style, color = color)
        return
    }
    Layout(
        content = {
            Text(first, style = style, color = color, maxLines = 1)
            Text(SeriesFormat.SEPARATOR, style = style, color = color, maxLines = 1)
            Text(second, style = style, color = color, maxLines = 1)
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0, maxWidth = Constraints.Infinity)
        val a = measurables[0].measure(loose)
        val sep = measurables[1].measure(loose)
        val b = measurables[2].measure(loose)
        val oneLine = a.width + sep.width + b.width <= constraints.maxWidth
        if (oneLine) {
            val height = maxOf(a.height, sep.height, b.height)
            layout(constraints.maxWidth, height) {
                a.placeRelative(0, 0)
                sep.placeRelative(a.width, 0)
                b.placeRelative(a.width + sep.width, 0)
            }
        } else {
            layout(constraints.maxWidth, a.height + b.height) {
                a.placeRelative(0, 0)
                b.placeRelative(0, a.height)
            }
        }
    }
}

/** "8.9 GB of 12 GB used · Android view". */
@Composable
internal fun memoryUsedLine(gauge: GaugeReading, view: MemoryView): String {
    val used = stringResource(R.string.memory_used_of, memoryText(gauge.usedKb(view)), memoryText(gauge.memTotalKb))
    return "$used · ${stringResource(view.label)}"
}

val MemoryView.label: Int
    get() = when (this) {
        MemoryView.ANDROID -> R.string.memory_view_android
        MemoryView.KERNEL -> R.string.memory_view_kernel
    }

/** Memory is stored in kilobytes (the kernel reports KiB); the formatters add the unit. */
internal fun memoryText(kb: Long): String = Formatters.bytes(kb * 1024).toString()

@Composable
private fun SummaryCard(page: AppPage, line: String, onClick: () -> Unit, second: String? = null, inactive: Boolean = false) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            Modifier.padding(16.dp).alpha(if (inactive) INACTIVE_ALPHA else 1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(page.icon),
                contentDescription = null,
                tint = if (inactive) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
            )
            Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                Text(stringResource(page.label), style = MaterialTheme.typography.titleMedium)
                OneOrTwoLines(line, second, MaterialTheme.typography.bodyMedium, MaterialTheme.colorScheme.onSurfaceVariant)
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

/** How strongly an inactive page's card is faded, as Material does for disabled content. */
private const val INACTIVE_ALPHA = 0.45f
