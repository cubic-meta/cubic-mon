package de.cubicmeta.mon.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.cubicmeta.mon.R
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.LifecycleResumeEffect
import de.cubicmeta.mon.HeaderValue
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.sampling.InterfaceRate
import de.cubicmeta.mon.service.NotificationFactory
import de.cubicmeta.mon.usage.AppUsageResult
import de.cubicmeta.mon.usage.UsagePeriod
import de.cubicmeta.mon.usage.UsageTransport
import de.cubicmeta.mon.budget.BudgetPeriod
import de.cubicmeta.mon.budget.BudgetScope
import de.cubicmeta.mon.budget.BudgetStatus
import java.text.DateFormat
import java.util.Date
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.history.SeriesUnit
import de.cubicmeta.mon.sampling.LiveSeries
import de.cubicmeta.mon.sampling.LiveSpeed
import de.cubicmeta.mon.util.Formatters
import de.cubicmeta.mon.util.SpeedUnit

/** Live speeds and the traffic history with its network filter. */
@Composable
fun NetworkPage(
    speed: LiveSpeed?,
    live: LiveSeries?,
    interfaces: List<InterfaceRate>,
    settings: Settings,
    state: HistoryState?,
    range: HistoryRange,
    filter: NetworkFilter,
    budgets: List<BudgetStatus>,
    usage: AppUsageResult?,
    usagePeriod: UsagePeriod,
    usageTransport: UsageTransport,
    onUsagePeriodChange: (UsagePeriod) -> Unit,
    onUsageTransportChange: (UsageTransport) -> Unit,
    onUsageReload: () -> Unit,
    onIndicatorChange: (Indicator, Boolean) -> Unit,
    onRangeChange: (HistoryRange) -> Unit,
    onFilterChange: (NetworkFilter) -> Unit,
    /** The alarms card of the page, placed above the permissions. */
    alarms: @Composable () -> Unit = {},
    /** The manual speed test; a slot, so its state and callbacks stay out of this signature. */
    speedTestCard: @Composable () -> Unit = {},
) {
    LiveHeader(
        speed, null, null, settings,
        values = setOf(HeaderValue.NETWORK),
        // Switched off, the speeds read "N/A" and the banner on top of the page says why.
        label = if (settings.networkEnabled) {
            headerLabel(networkEnabled = true, memoryEnabled = false, speed?.transport)
        } else {
            R.string.indicator_network
        },
        showOff = true,
    )
    if (settings.networkEnabled && interfaces.isNotEmpty()) InterfacesCard(interfaces, settings.unit)
    val signalOn = settings.enabledFor(Indicator.SIGNAL)
    val showSignal = showsHistory(Indicator.SIGNAL, settings, state, range)
    if (showSignal) SignalLiveCard(live, off = !signalOn)
    HistoryHeading(range, onRangeChange)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        NetworkFilter.entries.forEachIndexed { index, it ->
            SegmentedButton(
                selected = it == filter,
                onClick = { onFilterChange(it) },
                shape = SegmentedButtonDefaults.itemShape(index, NetworkFilter.entries.size),
                label = { Text(stringResource(it.label), maxLines = 1) },
            )
        }
    }
    val current = state?.takeIf { it.range == range }
    val off = current?.offSpans(Indicator.NETWORK).orEmpty()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(bottom = if (off.isEmpty()) 0.dp else 12.dp)) {
            if (current == null || current.buckets.isEmpty()) {
                NoDataPlaceholder(current, off, 240.dp)
            } else {
                NetworkChart(current, filter, settings.unit, Modifier.padding(8.dp), off)
            }
            if (off.isNotEmpty()) OffBandsLegend(Modifier.padding(horizontal = 16.dp))
        }
    }
    if (current != null && current.buckets.isNotEmpty()) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(top = 16.dp)) {
                Text(
                    stringResource(R.string.volume_title),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                VolumeChart(current, filter, Modifier.padding(8.dp))
            }
        }
    }
    current?.let { Totals(it, filter, settings.unit) }
    if (budgets.isNotEmpty()) BudgetsCard(budgets)
    val usageAccess = rememberUsageAccess()
    LifecycleResumeEffect(Unit) {
        onUsageReload()
        onPauseOrDispose { }
    }
    if (usageAccess.granted && usage != AppUsageResult.NeedsPermission) {
        AppsCard(usage, usagePeriod, usageTransport, onUsagePeriodChange, onUsageTransportChange)
    }

    val wifi = SeriesSpec(SeriesId.WIFI_RSSI_DBM, stringResource(R.string.signal_wifi), chartColor(0))
    val mobile = SeriesSpec(SeriesId.MOBILE_DBM, stringResource(R.string.signal_mobile), chartColor(1))
    val link = SeriesSpec(SeriesId.WIFI_LINK_MBPS, stringResource(R.string.signal_link), chartColor(0), area = true)
    val level = SeriesSpec(SeriesId.MOBILE_LEVEL, stringResource(R.string.signal_level), chartColor(1))
    if (showSignal) {
        ChartCard(stringResource(R.string.history_of, stringResource(R.string.signal)), state, range, listOf(wifi, mobile), SeriesUnit.DBM)
        ChartCard(stringResource(R.string.signal_link), state, range, listOf(link), SeriesUnit.MBPS, height = 160.dp)
        SeriesSummaryCard(
            state, range,
            listOf(wifi to SeriesUnit.DBM, mobile to SeriesUnit.DBM, link to SeriesUnit.MBPS, level to SeriesUnit.LEVEL),
            off = settings.disabled,
        )
    }
    if (showsHistory(Indicator.LATENCY, settings, state, range)) {
        val latencyOff = !settings.enabledFor(Indicator.LATENCY)
        val rtt = SeriesSpec(SeriesId.LATENCY_MS, stringResource(R.string.latency_rtt), chartColor(0), area = true)
        val loss = SeriesSpec(SeriesId.LOSS_PERMILLE, stringResource(R.string.latency_loss), chartColor(2), area = true)
        LiveCard(stringResource(R.string.latency_title)) {
            BigValue(stringResource(R.string.latency_rtt), live?.get(SeriesId.LATENCY_MS)?.toString(), "ms", chartColor(0), info = SeriesId.LATENCY_MS.info, off = latencyOff)
            val lossInRange = state?.takeIf { it.range == range }?.series?.get(SeriesId.LOSS_PERMILLE)?.let { summarize(it) }
            BigValue(stringResource(R.string.latency_loss), lossInRange?.let { ((it.avg + 5) / 10).toString() }, "%", chartColor(2), info = SeriesId.LOSS_PERMILLE.info, off = latencyOff)
        }
        ChartCard(stringResource(R.string.latency_rtt), state, range, listOf(rtt), SeriesUnit.MILLISECONDS, height = 160.dp)
        ChartCard(stringResource(R.string.latency_loss), state, range, listOf(loss), SeriesUnit.PERMILLE, height = 160.dp)
        SeriesSummaryCard(state, range, listOf(rtt to SeriesUnit.MILLISECONDS, loss to SeriesUnit.PERMILLE), off = settings.disabled)
    }
    speedTestCard()
    alarms()
    PermissionCard(
        rows = listOf(usageAccessRow(usageAccess), wifiNameRow(rememberWifiNameAccess()), latencyProbeRow(settings, onIndicatorChange)),
    )
}

@Composable
private fun BudgetsCard(budgets: List<BudgetStatus>) {
    val dateFormat = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.budgets_title), style = MaterialTheme.typography.labelLarge)
            budgets.forEach { status ->
                val over = status.fraction >= 1.0
                val color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(budgetLabel(status), style = MaterialTheme.typography.titleSmall)
                        Text("${status.percent} %", style = MaterialTheme.typography.titleSmall, color = color)
                    }
                    LinearProgressIndicator(
                        progress = { status.fraction.coerceIn(0.0, 1.0).toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                        color = color,
                    )
                    Text(
                        stringResource(
                            R.string.budget_status_text,
                            Formatters.bytes(status.usedBytes).toString(),
                            Formatters.bytes(status.limitBytes).toString(),
                            dateFormat.format(Date(status.periodEndMs)),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun budgetLabel(status: BudgetStatus): String = stringResource(
    R.string.budget_label,
    stringResource(if (status.scope == BudgetScope.MOBILE) R.string.budget_scope_mobile else R.string.budget_scope_wifi),
    stringResource(if (status.period == BudgetPeriod.MONTH) R.string.budget_period_month else R.string.budget_period_day),
)

/** One line per interface: name, transport and its live rates. The VPN tunnel and its carrier both appear. */
@Composable
private fun InterfacesCard(interfaces: List<InterfaceRate>, unit: SpeedUnit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.interfaces_title), style = MaterialTheme.typography.labelLarge)
            interfaces.forEach { rate ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "${rate.name} · ${stringResource(NotificationFactory.transportLabel(rate.transport))}",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        "↓ ${Formatters.rate(rate.rxBps.toDouble(), unit)}  ↑ ${Formatters.rate(rate.txBps.toDouble(), unit)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                stringResource(R.string.interfaces_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SignalLiveCard(live: LiveSeries?, off: Boolean) {
    LiveCard(stringResource(R.string.signal)) {
        BigValue(stringResource(R.string.signal_wifi), live?.get(SeriesId.WIFI_RSSI_DBM)?.toString(), "dBm", chartColor(0), info = SeriesId.WIFI_RSSI_DBM.info, off = off)
        BigValue(stringResource(R.string.signal_link), live?.get(SeriesId.WIFI_LINK_MBPS)?.toString(), "Mb/s", chartColor(0), info = SeriesId.WIFI_LINK_MBPS.info, off = off)
        BigValue(stringResource(R.string.signal_mobile), live?.get(SeriesId.MOBILE_DBM)?.toString(), "dBm", chartColor(1), info = SeriesId.MOBILE_DBM.info, off = off)
    }
}

@Composable
private fun Totals(state: HistoryState, filter: NetworkFilter, unit: SpeedUnit) {
    val rx = state.buckets.sumOf { filter.rx(it) }
    val tx = state.buckets.sumOf { filter.tx(it) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.totals), style = MaterialTheme.typography.labelLarge)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("↓ ${Formatters.bytes(rx)}", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleLarge)
                Text("↑ ${Formatters.bytes(tx)}", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.titleLarge)
            }
            // Peaks are tracked per sample for all networks combined, so they ignore the filter.
            val peakRx = state.buckets.maxOfOrNull { it.peakRxBps } ?: 0
            val peakTx = state.buckets.maxOfOrNull { it.peakTxBps } ?: 0
            Text(
                "${stringResource(R.string.peak)}: ↓ ${Formatters.rate(peakRx.toDouble(), unit)}  ↑ ${Formatters.rate(peakTx.toDouble(), unit)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
