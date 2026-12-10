package de.cubicmeta.mon.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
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
import de.cubicmeta.mon.MemoryView
import de.cubicmeta.mon.R
import de.cubicmeta.mon.history.GaugeBucket
import de.cubicmeta.mon.ui.theme.LocalMemoryBandColors
import de.cubicmeta.mon.util.Formatters
import java.util.Date
import java.util.Locale

/**
 * The physical memory over the window as stacked bands (see [MemoryBand]), bottom-up from the
 * kernel to the free pages, plus a dashed line at the level that counts as used in [view].
 * Buckets recorded before the split existed have no bands, only the line.
 */
@Composable
fun MemoryChart(
    state: HistoryState,
    view: MemoryView,
    modifier: Modifier = Modifier,
    off: List<LongRange> = emptyList(),
) {
    val grid = remember(state.range, state.windowStartMs, state.windowEndMs) { ChartGrid(state) }
    val withSplit = remember(state) { state.gaugeBuckets.filter { it.hasSplit } }
    val hasBands = withSplit.isNotEmpty()

    val producer = remember { CartesianChartModelProducer() }
    LaunchedEffect(state, view) {
        producer.runTransaction {
            lineModel {
                if (hasBands) {
                    val xs = withSplit.map { grid.toX(it.startMs) }
                    val tops = withSplit.map { stackTopsBytes(it) }
                    // Top band first: every band paints over the part of the previous one it covers.
                    for (band in MemoryBand.entries.indices.reversed()) {
                        series(xs, tops.map { it[band] })
                    }
                }
                series(
                    state.gaugeBuckets.map { grid.toX(it.startMs) },
                    state.gaugeBuckets.map { it.avgKb(view) * 1024.0 },
                )
            }
        }
    }

    val locale = LocalLocale.current.platformLocale
    val timeFormat = rememberTimeFormat(state.range)
    val valueFormatter = remember(locale) {
        CartesianValueFormatter { _, value, _ -> Formatters.bytes(value.toLong(), locale).toString() }
    }
    val axisFormat = rememberTimeFormat(state.range, axis = true)
    val timeFormatter = remember(axisFormat, grid) {
        CartesianValueFormatter { _, x, _ -> axisFormat.format(Date(grid.toTime(x))) }
    }
    val usedLabel = stringResource(R.string.used)
    val bandLabels = MemoryBand.entries.map { stringResource(it.label) }
    val markerFormatter = remember(timeFormat, grid, locale, usedLabel, bandLabels) {
        DefaultCartesianMarker.ValueFormatter { _, targets ->
            val target = targets.firstOrNull() ?: return@ValueFormatter ""
            val points = (target as? LineCartesianLayerMarkerTarget)?.points.orEmpty()
            markerText(
                time = timeFormat.format(Date(grid.toTime(target.x))),
                ys = points.map { it.entry.y },
                usedLabel = usedLabel,
                bandLabels = bandLabels,
                locale = locale,
            )
        }
    }

    val bands = LocalMemoryBandColors.current
    val gap = MaterialTheme.colorScheme.surfaceContainer
    val labelStyle = TextStyle(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = MaterialTheme.typography.labelSmall.fontSize)
    val markerStyle = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurface)
    val maxTotal = withSplit.maxOfOrNull { it.totalAvgKb * 1024.0 }
    val maxValue = maxTotal ?: (state.gaugeBuckets.maxOfOrNull { it.avgKb(view) * 1024.0 } ?: 0.0)

    val bandLines = MemoryBand.entries.reversed().map { band ->
        // A thin surface-colored stroke separates the bands.
        LineCartesianLayer.rememberLine(
            fill = LineCartesianLayer.LineFill.single(Fill(gap)),
            stroke = LineCartesianLayer.LineStroke.Continuous(1.dp, StrokeCap.Butt),
            areaFill = LineCartesianLayer.AreaFill.single(Fill(band.color())),
        )
    }
    val usedLine = LineCartesianLayer.rememberLine(
        fill = LineCartesianLayer.LineFill.single(Fill(bands.usedLine)),
        stroke = LineCartesianLayer.LineStroke.Dashed(2.dp, StrokeCap.Butt, 6.dp, 4.dp),
    )

    val chart = rememberCartesianChart(
        rememberLineCartesianLayer(
            lineProvider = LineCartesianLayer.LineProvider.series(if (hasBands) bandLines + usedLine else listOf(usedLine)),
            rangeProvider = remember(grid.slotCount, maxTotal) {
                CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = grid.slotCount.toDouble(), minY = 0.0, maxY = maxTotal)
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
            label = rememberTextComponent(style = markerStyle, lineCount = 3),
            valueFormatter = markerFormatter,
        ),
        decorations = rememberOffBands(grid, off),
        // Sparse series (a 10 s series on the 1 s grid) must not widen the x step the axis counts in.
        getXStep = { _: CartesianChartModel -> 1.0 },
    )

    CartesianChartHost(
        chart = chart,
        modelProducer = producer,
        modifier = modifier.fillMaxWidth().height(260.dp),
        scrollState = rememberVicoScrollState(scrollEnabled = false),
        zoomState = rememberVicoZoomState(zoomEnabled = false, initialZoom = Zoom.Content),
        animationSpec = null,
    )
}

/** The top of each band in bytes, bottom-up (kernel first); the bucket must have a split. */
internal fun stackTopsBytes(bucket: GaugeBucket): List<Double> =
    MemoryBand.stackTops(bucket.splitAvg!!, bucket.otherAvgKb).map { it * 1024.0 }

/**
 * The marker text for the series values at one x. [ys] arrive in series order: the band tops
 * from the top of the stack down, then the used line — or the used line alone for a bucket
 * without a split. Pure so the band arithmetic can be unit tested.
 */
internal fun markerText(
    time: String,
    ys: List<Double>,
    usedLabel: String,
    bandLabels: List<String>,
    locale: Locale = Locale.getDefault(),
): String {
    fun bytes(v: Double) = Formatters.bytes(v.toLong(), locale).toString()
    val used = ys.lastOrNull() ?: return time
    val bandCount = bandLabels.size
    if (ys.size != bandCount + 1) return "$time · $usedLabel ${bytes(used)}"
    val tops = ys.dropLast(1).reversed() // bottom-up again
    val total = tops.last()
    val percent = if (total > 0) " (${Math.round(used * 100 / total)} %)" else ""
    val parts = tops.mapIndexed { i, top -> "${bandLabels[i]} ${bytes(top - (tops.getOrNull(i - 1) ?: 0.0))}" }
    return listOf(
        "$time · $usedLabel ${bytes(used)}$percent",
        parts.drop(3).reversed().joinToString(" · "),
        parts.take(3).reversed().joinToString(" · "),
    ).joinToString("\n")
}
