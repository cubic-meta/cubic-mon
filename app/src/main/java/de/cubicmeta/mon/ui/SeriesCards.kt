package de.cubicmeta.mon.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.R
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.history.SeriesUnit
import de.cubicmeta.mon.ui.theme.LocalChartColors

/** A big number with a small label above and the unit beside it, as in the live header. */
@Composable
fun BigValue(
    label: String,
    value: String?,
    unit: String,
    color: Color,
    modifier: Modifier = Modifier,
    @StringRes info: Int? = null,
    /** The indicator behind the value is off: shows "N/A" instead of a stale or missing value. */
    off: Boolean = false,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        LabelWithInfo(label, info, MaterialTheme.typography.labelMedium, Modifier.heightIn(min = INFO_BUTTON_SIZE), color)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                if (off) stringResource(R.string.not_available) else value ?: "–",
                style = MaterialTheme.typography.displaySmall,
                color = if (off) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
            )
            Text(
                if (value != null && !off) unit else "",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
            )
        }
    }
}

/** A card with a label line and a row of big values spread evenly. */
@Composable
fun LiveCard(
    label: String,
    modifier: Modifier = Modifier,
    @StringRes info: Int? = null,
    infoTitle: String = label,
    extra: (@Composable () -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            LabelWithInfo(label, info, MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, infoTitle = infoTitle)
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly, content = content)
            extra?.invoke()
        }
    }
}

/** A line of secondary facts under the big values, e.g. "4.05 V · Charging". */
@Composable
fun FactsLine(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

/**
 * Whether a page shows the history of [indicator]: while it is on, and while it is off as long
 * as the range still holds values or off time of it, which the charts then grey out.
 */
fun showsHistory(indicator: Indicator, settings: Settings, state: HistoryState?, range: HistoryRange): Boolean =
    settings.enabledFor(indicator) || state?.takeIf { it.range == range }?.hasAnyOf(indicator) == true

@Composable
fun IndicatorOffCard(@StringRes text: Int) {
    Card(Modifier.fillMaxWidth()) {
        Text(stringResource(text), Modifier.padding(16.dp))
    }
}

@Composable
fun HistoryHeading(range: HistoryRange, onRangeChange: (HistoryRange) -> Unit) {
    Text(stringResource(R.string.history), style = MaterialTheme.typography.titleMedium)
    RangeChips(range, onRangeChange)
}

/** The chart colours of this theme, by index within a chart. */
@Composable
fun chartColor(index: Int): Color = LocalChartColors.current.series[index % LocalChartColors.current.series.size]

/** A titled card with a [SeriesChart], or the "no data" placeholder of the same height. */
@Composable
fun ChartCard(
    title: String,
    state: HistoryState?,
    range: HistoryRange,
    specs: List<SeriesSpec>,
    unit: SeriesUnit,
    height: Dp = 220.dp,
    @StringRes info: Int? = specs.mapNotNull { it.id.info }.distinct().singleOrNull(),
) {
    val current = state?.takeIf { it.range == range }
    val hasData = current != null && presentSpecs(current, specs).isNotEmpty()
    val off = current?.let { s -> specs.map { it.id.indicator }.distinct().flatMap { s.offSpans(it) } }.orEmpty()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(top = 12.dp, bottom = if (off.isEmpty()) 0.dp else 12.dp)) {
            LabelWithInfo(
                title,
                info,
                MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            if (!hasData) {
                NoDataPlaceholder(current, off, height)
            } else {
                SeriesChart(current!!, specs, unit, Modifier.padding(8.dp), height, off)
            }
            if (off.isNotEmpty()) OffBandsLegend(Modifier.padding(horizontal = 16.dp))
        }
    }
}

/** "Average (min – max)" per series over the selected range; series without data are skipped. */
@Composable
fun SeriesSummaryCard(
    state: HistoryState?,
    range: HistoryRange,
    rows: List<Pair<SeriesSpec, SeriesUnit>>,
    extra: (@Composable () -> Unit)? = null,
    /** Indicators that are off: their rows without data in the range say "N/A" instead of vanishing. */
    off: Set<Indicator> = emptySet(),
) {
    val current = state?.takeIf { it.range == range } ?: return
    val locale = LocalLocale.current.platformLocale
    val summaries = rows.mapNotNull { (spec, unit) ->
        val summary = summarize(current.series[spec.id].orEmpty())
        when {
            summary != null -> Triple(spec, unit, summary)
            spec.id.indicator in off -> Triple(spec, unit, null)
            else -> null
        }
    }
    if (summaries.isEmpty() && extra == null) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.summary_in_range), style = MaterialTheme.typography.labelLarge)
            summaries.forEach { (spec, unit, s) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    LabelWithInfo(
                        spec.label, spec.id.info, MaterialTheme.typography.titleSmall,
                        Modifier.weight(1f, fill = false).heightIn(min = INFO_BUTTON_SIZE).padding(end = 8.dp),
                        spec.color,
                    )
                    Text(
                        if (s == null) {
                            stringResource(R.string.not_available)
                        } else {
                            stringResource(
                                R.string.summary_avg_min_max,
                                SeriesFormat.of(unit, s.avg, locale),
                                SeriesFormat.of(unit, s.min, locale),
                                SeriesFormat.of(unit, s.max, locale),
                            )
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (s == null) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                    )
                }
            }
            extra?.invoke()
        }
    }
}
