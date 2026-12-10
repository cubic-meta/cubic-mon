package de.cubicmeta.mon.ui

import android.text.format.DateFormat
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.cubicmeta.mon.history.Tier
import de.cubicmeta.mon.util.Formatters
import java.text.SimpleDateFormat
import java.util.Locale
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import java.util.TimeZone
import kotlin.math.roundToLong

/** Maps bucket start times to chart slots and back for one history window. */
internal class ChartGrid(state: HistoryState) {
    val bucketMs = state.range.tier.bucketMs
    val zoneOffsetMs = TimeZone.getDefault().getOffset(state.windowStartMs).toLong()
    val windowStart = chartWindowStart(state.windowStartMs, state.range.tier, zoneOffsetMs)
    val slotCount = ((state.windowEndMs - windowStart) / bucketMs).coerceAtLeast(1)

    fun toX(startMs: Long): Long = ((startMs - windowStart).toDouble() / bucketMs).roundToLong().coerceAtLeast(0)
    fun toTime(x: Double): Long = windowStart + (x * bucketMs).toLong()

    /** [toX] without rounding to a slot, for spans that start and end between buckets. */
    fun toXExact(timeMs: Long): Double = ((timeMs - windowStart).toDouble() / bucketMs).coerceIn(0.0, slotCount.toDouble())
}

@Composable
internal fun rememberTimeFormat(range: HistoryRange, axis: Boolean = false): SimpleDateFormat {
    val locale = LocalLocale.current.platformLocale
    val skeleton = if (axis) range.axisSkeleton else range.timeSkeleton
    return remember(skeleton, locale) {
        SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
    }
}

/**
 * Axis labels anchored to round clock times. With labels at fixed slot indices the window slides
 * one slot per tick, so every label changes its text each second and the extreme ones blink in
 * and out at the edges. Anchoring to whole minutes/hours/days keeps the same labels on screen;
 * they glide left as time passes and a new one enters on the right.
 */
@Composable
internal fun rememberTimeAxisPlacer(grid: ChartGrid, range: HistoryRange): HorizontalAxis.ItemPlacer {
    val tickMs = axisTickMs(range, grid.slotCount * grid.bucketMs)
    val (spacing, offset) = axisPlacement(grid.windowStart, grid.bucketMs, grid.zoneOffsetMs, tickMs)
    return remember(spacing, offset) {
        EdgeSafePlacer(HorizontalAxis.ItemPlacer.aligned(spacing = { spacing }, offset = { offset }))
    }
}

/**
 * Drops the labels that would be cut off at the chart's edges. Vico ellipsizes a label whose
 * centre is closer to an edge than half its width ("23…"), which looks like a glitch while the
 * window slides; without it the label simply leaves the chart.
 */
private class EdgeSafePlacer(private val inner: HorizontalAxis.ItemPlacer) : HorizontalAxis.ItemPlacer by inner {
    override fun getLabelValues(
        context: CartesianDrawingContext,
        visibleXRange: ClosedFloatingPointRange<Double>,
        fullXRange: ClosedFloatingPointRange<Double>,
        maxLabelWidth: Float,
    ): List<Double> {
        val layerWidth = context.layerBounds.width
        if (layerWidth <= 0f) return inner.getLabelValues(context, visibleXRange, fullXRange, maxLabelWidth)
        val halfLabelX = (maxLabelWidth / 2) / layerWidth * (visibleXRange.endInclusive - visibleXRange.start)
        return inner.getLabelValues(context, visibleXRange, fullXRange, maxLabelWidth)
            .filter { it >= visibleXRange.start + halfLabelX && it <= visibleXRange.endInclusive - halfLabelX }
    }
}

/** The label distance of a range; ALL picks whole days so that about four labels fit. */
internal fun axisTickMs(range: HistoryRange, windowMs: Long): Long {
    range.axisTickMs?.let { return it }
    val day = Tier.DAY.bucketMs
    return ((windowMs / 4 + day - 1) / day).coerceAtLeast(1) * day
}

/**
 * Label spacing and the first label's slot for a window starting at [windowStartMs]: the first
 * label is the first local time at or after the window start that is a multiple of [tickMs].
 */
internal fun axisPlacement(windowStartMs: Long, bucketMs: Long, zoneOffsetMs: Long, tickMs: Long): Pair<Int, Int> {
    val local = windowStartMs + zoneOffsetMs
    val firstLocal = Math.floorDiv(local + tickMs - 1, tickMs) * tickMs
    val offset = ((firstLocal - local) / bucketMs).toInt().coerceAtLeast(0)
    val spacing = (tickMs / bucketMs).toInt().coerceAtLeast(1)
    return spacing to offset
}

@Composable
fun RangeChips(range: HistoryRange, onRangeChange: (HistoryRange) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        HistoryRange.entries.forEach {
            FilterChip(selected = it == range, onClick = { onRangeChange(it) }, label = { Text(stringResource(it.label)) })
        }
    }
}

/**
 * Window start snapped to the tier grid in the device zone. The buckets are
 * aligned with the zone offset, so the axis must use the same offset — aligning to UTC puts
 * the first tick at the wrong clock time in every non-UTC zone.
 */
internal fun chartWindowStart(windowStartMs: Long, tier: Tier, zoneOffsetMs: Long): Long =
    tier.bucketStart(windowStartMs, zoneOffsetMs)

/**
 * Number of Y-axis ticks whose labels are all distinct. Vico's `count` placer
 * forces a fixed number of ticks, so a fixed 5 repeats labels — "1 B/s" five times — whenever
 * the value range is smaller than the number of distinguishable labels.
 */
internal fun verticalTickCount(maxValue: Double): Int =
    verticalTickCount(0.0, maxValue) { Formatters.bytes(it.toLong(), Locale.US).toString() }

/** [verticalTickCount] for any value range and label format. */
internal fun verticalTickCount(minValue: Double, maxValue: Double, format: (Double) -> String): Int {
    for (count in 5 downTo 2) {
        val labels = (0 until count).map { format(minValue + it * (maxValue - minValue) / (count - 1)) }
        if (labels.size == labels.toSet().size) return count
    }
    return 1
}
