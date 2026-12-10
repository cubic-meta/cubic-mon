package de.cubicmeta.mon.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.Zoom
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModel
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.compose.cartesian.data.lineModel
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.marker.DefaultCartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.marker.LineCartesianLayerMarkerTarget
import com.patrykandpatrick.vico.compose.cartesian.marker.rememberDefaultCartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoZoomState
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.component.rememberTextComponent
import de.cubicmeta.mon.history.SeriesBucket
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.history.SeriesUnit
import java.util.Date

/** One line of a [SeriesChart]: which series, how it is labelled in the marker, its colour. */
data class SeriesSpec(
    val id: SeriesId,
    val label: String,
    val color: Color,
    /** Fill the area under the line, for the first series of a chart. */
    val area: Boolean = false,
)

/** The series of [specs] that have buckets in [state], in spec order. */
internal fun presentSpecs(state: HistoryState, specs: List<SeriesSpec>): List<SeriesSpec> =
    specs.filter { state.series[it.id].orEmpty().isNotEmpty() }

/** The Y range the chart should show: from zero up, unless the unit goes negative (dBm, discharge current). */
internal fun chartMinY(unit: SeriesUnit): Double? =
    if (unit == SeriesUnit.DBM || unit == SeriesUnit.MICROAMPERE) null else 0.0

/**
 * The bucket averages of up to four series sharing one [unit], one point per bucket. The
 * marker lists every series at the touched slot; series with no bucket there are left out.
 */
@Composable
fun SeriesChart(
    state: HistoryState,
    specs: List<SeriesSpec>,
    unit: SeriesUnit,
    modifier: Modifier = Modifier,
    height: Dp = 220.dp,
    /** Spans in which the indicator was off, drawn as grey bands; see [HistoryState.offSpans]. */
    off: List<LongRange> = emptyList(),
) {
    val present = presentSpecs(state, specs)
    val grid = remember(state.range, state.windowStartMs, state.windowEndMs) { ChartGrid(state) }

    val producer = remember { CartesianChartModelProducer() }
    LaunchedEffect(state, present) {
        if (present.isEmpty()) return@LaunchedEffect
        producer.runTransaction {
            lineModel {
                for (spec in present) {
                    val buckets = state.series.getValue(spec.id)
                    series(buckets.map { grid.toX(it.startMs) }, buckets.map { it.avg.toDouble() })
                }
            }
        }
    }

    val locale = LocalLocale.current.platformLocale
    val timeFormat = rememberTimeFormat(state.range)
    val valueFormatter = remember(unit, locale) {
        CartesianValueFormatter { _, value, _ -> SeriesFormat.of(unit, value, locale) }
    }
    val axisFormat = rememberTimeFormat(state.range, axis = true)
    val timeFormatter = remember(axisFormat, grid) {
        CartesianValueFormatter { _, x, _ -> axisFormat.format(Date(grid.toTime(x))) }
    }
    val byColor: Map<Color, SeriesSpec> = remember(present) { present.associateBy { spec -> spec.color } }
    val markerFormatter = remember(timeFormat, grid, unit, locale, byColor) {
        DefaultCartesianMarker.ValueFormatter { _, targets ->
            val target = targets.firstOrNull() ?: return@ValueFormatter ""
            val points = (target as? LineCartesianLayerMarkerTarget)?.points.orEmpty()
            val values = points.map { p ->
                val label = byColor[p.color]?.label
                val text = SeriesFormat.of(unit, p.entry.y, locale)
                if (label != null) "$label $text" else text
            }
            (listOf(timeFormat.format(Date(grid.toTime(target.x)))) + values).joinToString("  ")
        }
    }

    val values = present.flatMap { state.series.getValue(it.id).map { b -> b.avg.toDouble() } }
    val maxValue = values.maxOrNull() ?: 0.0
    val minValue = chartMinY(unit) ?: (values.minOrNull() ?: 0.0)
    val labelStyle = TextStyle(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = MaterialTheme.typography.labelSmall.fontSize)
    val markerStyle = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurface)

    val lines = present.map { spec ->
        LineCartesianLayer.rememberLine(
            fill = LineCartesianLayer.LineFill.single(Fill(spec.color)),
            areaFill = if (spec.area) {
                LineCartesianLayer.AreaFill.single(
                    Fill(Brush.verticalGradient(listOf(spec.color.copy(alpha = 0.35f), Color.Transparent))),
                )
            } else {
                null
            },
        )
    }
    val minY = chartMinY(unit)
    val chart = rememberCartesianChart(
        rememberLineCartesianLayer(
            lineProvider = LineCartesianLayer.LineProvider.series(lines),
            rangeProvider = remember(grid.slotCount, minY) {
                CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = grid.slotCount.toDouble(), minY = minY, maxY = null)
            },
        ),
        startAxis = VerticalAxis.rememberStart(
            label = rememberTextComponent(style = labelStyle),
            valueFormatter = valueFormatter,
            itemPlacer = remember(minValue, maxValue, unit) {
                val ticks = verticalTickCount(minValue, maxValue) { SeriesFormat.of(unit, it, locale) }
                VerticalAxis.ItemPlacer.count(count = { ticks })
            },
        ),
        bottomAxis = HorizontalAxis.rememberBottom(
            label = rememberTextComponent(style = labelStyle),
            valueFormatter = timeFormatter,
            itemPlacer = rememberTimeAxisPlacer(grid, state.range),
        ),
        marker = rememberDefaultCartesianMarker(
            label = rememberTextComponent(style = markerStyle),
            valueFormatter = markerFormatter,
        ),
        decorations = rememberOffBands(grid, off),
        // Sparse series (a 10 s series on the 1 s grid) must not widen the x step the axis counts in.
        getXStep = { _: CartesianChartModel -> 1.0 },
    )

    CartesianChartHost(
        chart = chart,
        modelProducer = producer,
        modifier = modifier.fillMaxWidth().height(height),
        scrollState = rememberVicoScrollState(scrollEnabled = false),
        zoomState = rememberVicoZoomState(zoomEnabled = false, initialZoom = Zoom.Content),
        animationSpec = null,
    )
}

/** Weighted average, minimum and maximum of a series over a range. */
data class SeriesSummary(val avg: Long, val min: Long, val max: Long)

internal fun summarize(buckets: List<SeriesBucket>): SeriesSummary? {
    val weight = buckets.sumOf { it.weightMs }
    if (weight <= 0) return null
    return SeriesSummary(
        avg = buckets.sumOf { it.weightedValueMs } / weight,
        min = buckets.minOf { it.min },
        max = buckets.maxOf { it.max },
    )
}
