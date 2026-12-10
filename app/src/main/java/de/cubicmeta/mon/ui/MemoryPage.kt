package de.cubicmeta.mon.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.cubicmeta.mon.MemoryView
import de.cubicmeta.mon.R
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.history.SeriesUnit
import de.cubicmeta.mon.sampling.LiveSeries
import de.cubicmeta.mon.util.Formatters
import de.cubicmeta.mon.history.GaugeBucket
import de.cubicmeta.mon.sampling.GaugeReading
import de.cubicmeta.mon.ui.theme.LocalMemoryBandColors

/** The live memory figures, the stacked history and what the bands mean. */
@Composable
fun MemoryPage(
    gauge: GaugeReading?,
    live: LiveSeries?,
    settings: Settings,
    state: HistoryState?,
    range: HistoryRange,
    onRangeChange: (HistoryRange) -> Unit,
    /** The alarms card of the page, placed above the permissions. */
    alarms: @Composable () -> Unit = {},
) {
    MemoryLiveCard(gauge, settings)
    Text(stringResource(R.string.history), style = MaterialTheme.typography.titleMedium)
    RangeChips(range, onRangeChange)
    val current = state?.takeIf { it.range == range }
    val off = current?.offSpans(Indicator.MEMORY).orEmpty()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(bottom = if (off.isEmpty()) 0.dp else 12.dp)) {
            if (current == null || current.gaugeBuckets.isEmpty()) {
                NoDataPlaceholder(current, off, 260.dp)
            } else {
                MemoryChart(current, settings.memoryView, Modifier.padding(8.dp), off)
            }
            if (off.isNotEmpty()) OffBandsLegend(Modifier.padding(horizontal = 16.dp))
        }
    }
    current?.takeIf { it.gaugeBuckets.isNotEmpty() }?.let { MemoryTotals(it, settings.memoryView) }
    val swap = SeriesSpec(SeriesId.SWAP_USED_KB, stringResource(R.string.memory_swap_used), chartColor(1), area = true)
    val storage = SeriesSpec(SeriesId.STORAGE_FREE_KB, stringResource(R.string.storage_free), chartColor(0), area = true)
    val low = SeriesSpec(SeriesId.LOW_MEMORY, stringResource(R.string.memory_low), chartColor(2))
    val hasSwap = current?.series?.get(SeriesId.SWAP_USED_KB).orEmpty().isNotEmpty()
    if ((settings.memoryEnabled && (gauge?.swapTotalKb ?: 0) > 0) || hasSwap) {
        ChartCard(stringResource(R.string.memory_swap_title), state, range, listOf(swap), SeriesUnit.KILOBYTE, height = 160.dp)
    }
    if (showsHistory(Indicator.STORAGE, settings, state, range)) {
        val storageOn = settings.enabledFor(Indicator.STORAGE)
        LiveCard(stringResource(R.string.storage_free)) {
            BigValue(
                stringResource(R.string.storage_free),
                live?.get(SeriesId.STORAGE_FREE_KB)?.let { Formatters.bytes(it * 1024).value },
                live?.get(SeriesId.STORAGE_FREE_KB)?.let { Formatters.bytes(it * 1024).unit } ?: "",
                chartColor(0),
                off = !storageOn,
            )
        }
        ChartCard(stringResource(R.string.history_of, stringResource(R.string.storage_free)), state, range, listOf(storage), SeriesUnit.KILOBYTE, height = 160.dp)
    }
    SeriesSummaryCard(
        state, range,
        listOf(swap to SeriesUnit.KILOBYTE, storage to SeriesUnit.KILOBYTE, low to SeriesUnit.FLAG),
        // Swap is only charted on devices that have it, so it gets no "N/A" row.
        off = settings.disabled.filterTo(HashSet()) { it == Indicator.STORAGE },
    )
    MemoryBandsCard(
        view = settings.memoryView,
        hasOldSamples = current?.gaugeBuckets?.any { !it.hasSplit } == true,
    )
    alarms()
    PermissionCard(rows = emptyList())
}

@Composable
private fun MemoryLiveCard(gauge: GaugeReading?, settings: Settings) {
    val view = settings.memoryView
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(
                text = stringResource(view.label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.Center) {
                PercentValue(stringResource(R.string.used), gauge?.permille(view), MaterialTheme.colorScheme.tertiary, off = !settings.memoryEnabled)
            }
            // The banner on top of the page says why the value is "N/A".
            if (!settings.memoryEnabled) return@Column
            if (gauge != null) {
                Text(
                    stringResource(R.string.memory_used_of, memoryText(gauge.usedKb(view)), memoryText(gauge.memTotalKb)),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
                if (gauge.swapTotalKb > 0) {
                    Text(
                        stringResource(R.string.memory_swap, memoryText(gauge.swapUsedKb), memoryText(gauge.swapTotalKb)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                }
            }
        }
    }
}

@Composable
private fun MemoryTotals(state: HistoryState, view: MemoryView) {
    val avg = timeWeightedAvgKb(state.gaugeBuckets, view)
    val peak = state.gaugeBuckets.maxOf { it.peakKb(view) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.memory_in_range), style = MaterialTheme.typography.labelLarge)
            Text(
                "${stringResource(R.string.average)}: ${memoryText(avg)}",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                "${stringResource(R.string.peak)}: ${memoryText(peak)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The legend of the stacked chart with one line per band, and how the two views relate. */
@Composable
private fun MemoryBandsCard(view: MemoryView, hasOldSamples: Boolean) {
    val usedLine = LocalMemoryBandColors.current.usedLine
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.memory_bands_title), style = MaterialTheme.typography.labelLarge)
            Text(
                stringResource(R.string.memory_bands_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            MemoryBand.entries.reversed().forEach { band ->
                Row(verticalAlignment = Alignment.Top) {
                    Box(
                        Modifier
                            .padding(top = 4.dp)
                            .size(14.dp)
                            .background(band.color(), RoundedCornerShape(3.dp)),
                    )
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(stringResource(band.label), style = MaterialTheme.typography.titleSmall)
                        Text(
                            stringResource(band.description),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 10.dp).width(14.dp).height(2.dp).background(usedLine))
                Column(Modifier.padding(start = 12.dp)) {
                    Text(
                        "${stringResource(R.string.used)} · ${stringResource(view.label)}",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        stringResource(R.string.memory_views_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (hasOldSamples) {
                Text(
                    stringResource(R.string.memory_no_split),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Range average of the gauge buckets, weighted by the milliseconds each bucket measured —
 * a bucket that covers 900 ms of a 1 000 ms slot must not count as much as a full one.
 */
internal fun timeWeightedAvgKb(buckets: List<GaugeBucket>, view: MemoryView = MemoryView.KERNEL): Long {
    val weight = buckets.sumOf { it.memWeightMs }
    return if (weight > 0) buckets.sumOf { it.avgKb(view) * it.memWeightMs } / weight else 0L
}
