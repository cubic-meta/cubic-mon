package de.cubicmeta.mon.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.R
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.history.SeriesUnit
import de.cubicmeta.mon.sampling.Availability
import de.cubicmeta.mon.sampling.CpuCluster
import de.cubicmeta.mon.sampling.CpuFreqSource
import de.cubicmeta.mon.sampling.LiveSeries
import androidx.compose.ui.unit.dp

/** CPU frequency per cluster and the thermal state, live and over time. */
@Composable
fun CpuPage(
    live: LiveSeries?,
    settings: Settings,
    clusters: List<CpuCluster>,
    availability: Availability,
    state: HistoryState?,
    range: HistoryRange,
    onRangeChange: (HistoryRange) -> Unit,
    /** The alarms card of the page, placed above the permissions. */
    alarms: @Composable () -> Unit = {},
) {
    val locale = LocalLocale.current.platformLocale
    val enabled = settings.enabledFor(Indicator.CPU)
    val supported = availability != Availability.UNSUPPORTED
    // The banner on top of the page says when the indicator is off or unsupported; while it is
    // off the card stays with "N/A" instead of the values.
    if (supported) {
        val status = live?.get(SeriesId.THERMAL_STATUS)?.takeIf { enabled }
        LiveCard(
            label = status?.let { stringResource(SeriesFormat.thermalStatus(it)) } ?: stringResource(R.string.cpu_frequency),
            info = status?.let { SeriesId.THERMAL_STATUS.info },
            infoTitle = stringResource(R.string.thermal_status),
            extra = extra@{
                if (!enabled) return@extra
                val clusterText = clusters.mapIndexedNotNull { i, cluster ->
                    live?.get(CpuFreqSource.CLUSTER_SERIES.getOrNull(i) ?: return@mapIndexedNotNull null)?.let {
                        "${cluster.cpuCount}× ${SeriesFormat.frequency(it.toDouble(), locale)}"
                    }
                }
                if (clusterText.isNotEmpty()) FactsLine(clusterText.joinToString(SeriesFormat.SEPARATOR))
            },
        ) {
            BigValue(
                stringResource(R.string.cpu_frequency),
                live?.get(SeriesId.CPU_FREQ_PERMILLE)?.let { ((it + 5) / 10).toString() }, "%", chartColor(0),
                info = SeriesId.CPU_FREQ_PERMILLE.info,
                off = !enabled,
            )
            BigValue(
                stringResource(R.string.thermal_headroom),
                live?.get(SeriesId.THERMAL_HEADROOM_PERMILLE)?.let { ((it + 5) / 10).toString() }, "%", chartColor(2),
                info = SeriesId.THERMAL_HEADROOM_PERMILLE.info,
                off = !enabled,
            )
        }
    }

    HistoryHeading(range, onRangeChange)
    val share = SeriesSpec(SeriesId.CPU_FREQ_PERMILLE, stringResource(R.string.cpu_frequency), chartColor(0), area = true)
    val clusterSpecs = CpuFreqSource.CLUSTER_SERIES.mapIndexed { i, id ->
        val cluster = clusters.getOrNull(i)
        val cores = cluster?.cpuCount ?: 0
        SeriesSpec(id, pluralStringResource(R.plurals.cpu_cluster, cores, i, cores), chartColor(i))
    }
    val headroom = SeriesSpec(SeriesId.THERMAL_HEADROOM_PERMILLE, stringResource(R.string.thermal_headroom), chartColor(2), area = true)
    val statusSpec = SeriesSpec(SeriesId.THERMAL_STATUS, stringResource(R.string.thermal_status), chartColor(3))
    if (supported && showsHistory(Indicator.CPU, settings, state, range)) {
        ChartCard(stringResource(R.string.cpu_frequency), state, range, listOf(share), SeriesUnit.PERMILLE)
        ChartCard(stringResource(R.string.cpu_clusters), state, range, clusterSpecs, SeriesUnit.KILOHERTZ)
        ChartCard(stringResource(R.string.thermal_headroom), state, range, listOf(headroom), SeriesUnit.PERMILLE, height = 160.dp)
    }
    SeriesSummaryCard(
        state, range,
        // Clusters the device does not have would otherwise show up as "N/A" while the indicator is off.
        listOf(share to SeriesUnit.PERMILLE) +
            clusterSpecs.filterIndexed { i, spec -> i < clusters.size || state?.series?.get(spec.id).orEmpty().isNotEmpty() }
                .map { it to SeriesUnit.KILOHERTZ } +
            listOf(headroom to SeriesUnit.PERMILLE, statusSpec to SeriesUnit.LEVEL),
        off = if (supported) settings.disabled else emptySet(),
    )
    CpuUsageNoteCard()
    alarms()
    PermissionCard(rows = emptyList())
}

/** Why the page shows the clock speed and not the CPU usage that users expect from a monitor. */
@Composable
private fun CpuUsageNoteCard() {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.cpu_usage_title), style = MaterialTheme.typography.labelLarge)
            Text(
                stringResource(R.string.cpu_usage_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
