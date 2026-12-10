package de.cubicmeta.mon.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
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
import com.patrykandpatrick.vico.compose.cartesian.data.columnModel
import com.patrykandpatrick.vico.compose.cartesian.layer.ColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.marker.DefaultCartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.marker.rememberDefaultCartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoZoomState
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.component.rememberLineComponent
import com.patrykandpatrick.vico.compose.common.component.rememberTextComponent
import de.cubicmeta.mon.history.Bucket
import de.cubicmeta.mon.history.Tier
import de.cubicmeta.mon.util.Formatters
import java.util.Date
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/** The data transferred in one column of the volume chart, which spans [volumeColumnMs]. */
internal data class VolumeColumn(val startMs: Long, val rx: Long, val tx: Long)

/**
 * How long one column of the volume chart is: 10 s in the 5 min range, a minute in 30 min, an
 * hour in 24 h, a day in 30 days and a week in a year. The open-ended range takes days while
 * they fit [MAX_COLUMNS], then weeks, then 30 days.
 */
internal fun volumeColumnMs(range: HistoryRange, windowMs: Long): Long = when (range.tier) {
    Tier.SECOND -> TimeUnit.SECONDS.toMillis(10)
    Tier.TEN_SECONDS -> TimeUnit.MINUTES.toMillis(1)
    Tier.MINUTE -> TimeUnit.HOURS.toMillis(1)
    Tier.QUARTER_HOUR -> TimeUnit.DAYS.toMillis(1)
    Tier.HOUR -> TimeUnit.DAYS.toMillis(7)
    Tier.DAY -> listOf(1L, 7L, 30L).map(TimeUnit.DAYS::toMillis).let { steps ->
        steps.firstOrNull { windowMs <= it * MAX_COLUMNS } ?: steps.last()
    }
}

internal const val MAX_COLUMNS = 60

/**
 * Sums the buckets into columns of [columnMs] that start on round local times (the full hour,
 * local midnight), oldest first. Columns without traffic are left out.
 */
internal fun volumeColumns(buckets: List<Bucket>, filter: NetworkFilter, columnMs: Long, zoneOffsetMs: Long): List<VolumeColumn> =
    buckets
        .groupBy { Math.floorDiv(it.startMs + zoneOffsetMs, columnMs) * columnMs - zoneOffsetMs }
        .map { (start, group) -> VolumeColumn(start, group.sumOf(filter::rx), group.sumOf(filter::tx)) }
        .filter { it.rx > 0 || it.tx > 0 }
        .sortedBy { it.startMs }

/**
 * How much was transferred over time: one column per stretch of the range, download below and
 * upload stacked on top. Follows the range and the network filter of the speed chart above it.
 */
@Composable
fun VolumeChart(state: HistoryState, filter: NetworkFilter, modifier: Modifier = Modifier) {
    val zoneOffsetMs = remember(state.windowStartMs) { TimeZone.getDefault().getOffset(state.windowStartMs).toLong() }
    val columnMs = volumeColumnMs(state.range, state.windowEndMs - state.windowStartMs)
    // The first column is the one the window starts in, so x counts columns from there.
    val firstStart = Math.floorDiv(state.windowStartMs + zoneOffsetMs, columnMs) * columnMs - zoneOffsetMs
    val columnCount = ((state.windowEndMs - firstStart + columnMs - 1) / columnMs).coerceAtLeast(1)
    val columns = remember(state.buckets, filter, columnMs, zoneOffsetMs) {
        volumeColumns(state.buckets, filter, columnMs, zoneOffsetMs).filter { it.startMs >= firstStart }
    }
    fun toTime(x: Double): Long = firstStart + (x * columnMs).toLong()

    val producer = remember { CartesianChartModelProducer() }
    LaunchedEffect(columns, firstStart, columnMs) {
        producer.runTransaction {
            // An empty model is not allowed; a zero column keeps the axes of a quiet range.
            val shown = columns.ifEmpty { listOf(VolumeColumn(firstStart, 0, 0)) }
            val xs = shown.map { (it.startMs - firstStart) / columnMs }
            columnModel {
                series(xs, shown.map { it.rx })
                series(xs, shown.map { it.tx })
            }
        }
    }

    val locale = LocalLocale.current.platformLocale
    val timeFormat = rememberTimeFormat(state.range)
    val axisFormat = rememberTimeFormat(state.range, axis = true)
    val valueFormatter = remember(locale) {
        CartesianValueFormatter { _, value, _ -> Formatters.bytes(value.toLong(), locale).toString() }
    }
    val timeFormatter = remember(axisFormat, firstStart, columnMs) {
        CartesianValueFormatter { _, x, _ -> axisFormat.format(Date(toTime(x))) }
    }
    val byStart = remember(columns) { columns.associateBy { it.startMs } }
    val markerFormatter = remember(timeFormat, byStart, firstStart, columnMs, locale) {
        DefaultCartesianMarker.ValueFormatter { _, targets ->
            val target = targets.firstOrNull() ?: return@ValueFormatter ""
            val time = toTime(target.x)
            val column = byStart[time]
            listOf(
                timeFormat.format(Date(time)),
                "↓ ${Formatters.bytes(column?.rx ?: 0, locale)}",
                "↑ ${Formatters.bytes(column?.tx ?: 0, locale)}",
            ).joinToString("  ")
        }
    }

    val downColor = MaterialTheme.colorScheme.primary
    val upColor = MaterialTheme.colorScheme.tertiary
    val maxValue = columns.maxOfOrNull { it.rx + it.tx }?.toDouble() ?: 0.0
    val labelStyle = TextStyle(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = MaterialTheme.typography.labelSmall.fontSize)
    val markerStyle = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurface)
    val tickMs = axisTickMs(state.range, state.windowEndMs - state.windowStartMs)
    val (spacing, offset) = axisPlacement(firstStart, columnMs, zoneOffsetMs, tickMs)

    val chart = rememberCartesianChart(
        rememberColumnCartesianLayer(
            columnProvider = ColumnCartesianLayer.ColumnProvider.series(
                rememberLineComponent(fill = Fill(downColor), thickness = COLUMN_THICKNESS),
                rememberLineComponent(fill = Fill(upColor), thickness = COLUMN_THICKNESS),
            ),
            columnCollectionSpacing = 2.dp,
            mergeMode = { ColumnCartesianLayer.MergeMode.Stacked },
            rangeProvider = remember(columnCount) {
                CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = (columnCount - 1).toDouble(), minY = 0.0, maxY = null)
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
            itemPlacer = remember(spacing, offset) {
                HorizontalAxis.ItemPlacer.aligned(spacing = { spacing }, offset = { offset })
            },
        ),
        marker = rememberDefaultCartesianMarker(
            label = rememberTextComponent(style = markerStyle),
            valueFormatter = markerFormatter,
        ),
        // Columns without traffic are missing; the x step must stay one column.
        getXStep = { _: CartesianChartModel -> 1.0 },
    )

    CartesianChartHost(
        chart = chart,
        modelProducer = producer,
        modifier = modifier.fillMaxWidth().height(200.dp),
        scrollState = rememberVicoScrollState(scrollEnabled = false),
        zoomState = rememberVicoZoomState(zoomEnabled = false, initialZoom = Zoom.Content),
        animationSpec = null,
    )
}

private val COLUMN_THICKNESS = 6.dp
