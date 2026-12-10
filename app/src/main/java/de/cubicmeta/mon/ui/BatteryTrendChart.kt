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
import de.cubicmeta.mon.history.db.BtBattery
import java.util.Date

/**
 * A device's battery level over [range], one line per connection so the chart does not draw a
 * slope across the time the device was away. Uses the same slot grid and axis labels as the
 * series charts, so it reads like them.
 */
@Composable
fun BatteryTrendChart(segments: List<List<BtBattery>>, range: HistoryRange, windowStartMs: Long, nowMs: Long, color: Color) {
    val grid = remember(range, windowStartMs, nowMs) { ChartGrid(HistoryState(range, windowStartMs, nowMs, emptyList())) }
    val lines = remember(segments, grid) { batteryChartLines(segments, grid::toX, grid.slotCount) }

    val producer = remember { CartesianChartModelProducer() }
    LaunchedEffect(lines) {
        if (lines.isEmpty()) return@LaunchedEffect
        producer.runTransaction {
            lineModel { lines.forEach { line -> series(line.map { it.first }, line.map { it.second }) } }
        }
    }
    if (lines.isEmpty()) return

    val timeFormat = rememberTimeFormat(range)
    val axisFormat = rememberTimeFormat(range, axis = true)
    val labelStyle = TextStyle(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = MaterialTheme.typography.labelSmall.fontSize)
    val markerStyle = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurface)
    val line = LineCartesianLayer.rememberLine(
        fill = LineCartesianLayer.LineFill.single(Fill(color)),
        areaFill = LineCartesianLayer.AreaFill.single(Fill(Brush.verticalGradient(listOf(color.copy(alpha = 0.35f), Color.Transparent)))),
    )
    val chart = rememberCartesianChart(
        rememberLineCartesianLayer(
            // One style for every segment; the provider repeats it per series.
            lineProvider = LineCartesianLayer.LineProvider.series(List(lines.size) { line }),
            rangeProvider = remember(grid.slotCount) {
                CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = grid.slotCount.toDouble(), minY = 0.0, maxY = 100.0)
            },
        ),
        startAxis = VerticalAxis.rememberStart(
            label = rememberTextComponent(style = labelStyle),
            valueFormatter = remember { CartesianValueFormatter { _, value, _ -> "${value.toInt()} %" } },
            itemPlacer = remember { VerticalAxis.ItemPlacer.count(count = { 5 }) },
        ),
        bottomAxis = HorizontalAxis.rememberBottom(
            label = rememberTextComponent(style = labelStyle),
            valueFormatter = remember(axisFormat, grid) { CartesianValueFormatter { _, x, _ -> axisFormat.format(Date(grid.toTime(x))) } },
            itemPlacer = rememberTimeAxisPlacer(grid, range),
        ),
        marker = rememberDefaultCartesianMarker(
            label = rememberTextComponent(style = markerStyle),
            valueFormatter = remember(timeFormat, grid) {
                DefaultCartesianMarker.ValueFormatter { _, targets ->
                    val target = targets.firstOrNull() ?: return@ValueFormatter ""
                    val level = (target as? LineCartesianLayerMarkerTarget)?.points?.firstOrNull()?.entry?.y
                    listOfNotNull(timeFormat.format(Date(grid.toTime(target.x))), level?.let { "${it.toInt()} %" }).joinToString("  ")
                }
            },
        ),
        getXStep = { _: CartesianChartModel -> 1.0 },
    )
    CartesianChartHost(
        chart = chart,
        modelProducer = producer,
        modifier = Modifier.fillMaxWidth().height(180.dp),
        scrollState = rememberVicoScrollState(scrollEnabled = false),
        zoomState = rememberVicoZoomState(zoomEnabled = false, initialZoom = Zoom.Content),
        animationSpec = null,
    )
}

/**
 * The segments as chart points: slot x and level, clipped to the window, one point per slot
 * (the last report wins, Vico needs strictly increasing x), and only segments with two or
 * more points, since a single point draws no line.
 */
internal fun batteryChartLines(segments: List<List<BtBattery>>, toX: (Long) -> Long, slotCount: Long): List<List<Pair<Long, Double>>> =
    segments.map { segment ->
        segment.map { toX(it.timeMs).coerceIn(0, slotCount) to it.level.toDouble() }
            .groupBy { it.first }.map { (_, same) -> same.last() }
            .sortedBy { it.first }
    }.filter { it.size >= 2 }
