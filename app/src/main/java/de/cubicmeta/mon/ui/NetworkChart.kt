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
import de.cubicmeta.mon.util.Formatters
import de.cubicmeta.mon.util.SpeedUnit
import java.util.Date

/** Download and upload rate over the window, one point per bucket. */
@Composable
fun NetworkChart(
    state: HistoryState,
    filter: NetworkFilter,
    unit: SpeedUnit,
    modifier: Modifier = Modifier,
    off: List<LongRange> = emptyList(),
) {
    val grid = remember(state.range, state.windowStartMs, state.windowEndMs) { ChartGrid(state) }
    val bucketMs = grid.bucketMs

    val producer = remember { CartesianChartModelProducer() }
    LaunchedEffect(state, filter) {
        producer.runTransaction {
            val xs = state.buckets.map { grid.toX(it.startMs) }
            // Bytes per bucket -> bytes per second; the formatters convert to bits if needed.
            lineModel {
                series(xs, state.buckets.map { filter.rx(it) * 1000.0 / bucketMs })
                series(xs, state.buckets.map { filter.tx(it) * 1000.0 / bucketMs })
            }
        }
    }

    val locale = LocalLocale.current.platformLocale
    val timeFormat = rememberTimeFormat(state.range)
    val valueFormatter = remember(unit, locale) {
        CartesianValueFormatter { _, value, _ -> Formatters.rate(value, unit, locale).toString() }
    }
    val axisFormat = rememberTimeFormat(state.range, axis = true)
    val timeFormatter = remember(axisFormat, grid) {
        CartesianValueFormatter { _, x, _ -> axisFormat.format(Date(grid.toTime(x))) }
    }
    val markerFormatter = remember(timeFormat, grid, unit, locale) {
        DefaultCartesianMarker.ValueFormatter { _, targets ->
            val target = targets.firstOrNull() ?: return@ValueFormatter ""
            val points = (target as? LineCartesianLayerMarkerTarget)?.points.orEmpty()
            val values = points.zip(listOf("↓", "↑")) { p, arrow -> "$arrow ${Formatters.rate(p.entry.y, unit, locale)}" }
            (listOf(timeFormat.format(Date(grid.toTime(target.x)))) + values).joinToString("  ")
        }
    }

    val downColor = MaterialTheme.colorScheme.primary
    val upColor = MaterialTheme.colorScheme.tertiary
    val maxValue = state.buckets.maxOfOrNull { maxOf(filter.rx(it), filter.tx(it)) * 1000.0 / bucketMs } ?: 0.0
    val labelStyle = TextStyle(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = MaterialTheme.typography.labelSmall.fontSize)
    val markerStyle = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurface)

    val chart = rememberCartesianChart(
        rememberLineCartesianLayer(
            lineProvider = LineCartesianLayer.LineProvider.series(
                LineCartesianLayer.rememberLine(
                    fill = LineCartesianLayer.LineFill.single(Fill(downColor)),
                    areaFill = LineCartesianLayer.AreaFill.single(
                        Fill(Brush.verticalGradient(listOf(downColor.copy(alpha = 0.35f), Color.Transparent))),
                    ),
                ),
                LineCartesianLayer.rememberLine(fill = LineCartesianLayer.LineFill.single(Fill(upColor))),
            ),
            rangeProvider = remember(grid.slotCount) {
                CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = grid.slotCount.toDouble(), minY = 0.0, maxY = null)
            },
        ),
        startAxis = VerticalAxis.rememberStart(
            label = rememberTextComponent(style = labelStyle),
            valueFormatter = valueFormatter,
            itemPlacer = remember(maxValue) {
                val ticks = verticalTickCount(maxValue)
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
        modifier = modifier.fillMaxWidth().height(240.dp),
        scrollState = rememberVicoScrollState(scrollEnabled = false),
        zoomState = rememberVicoZoomState(zoomEnabled = false, initialZoom = Zoom.Content),
        animationSpec = null,
    )
}
