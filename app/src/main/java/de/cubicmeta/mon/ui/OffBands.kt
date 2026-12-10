package de.cubicmeta.mon.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.decoration.Decoration
import de.cubicmeta.mon.R

/** The fill of the time in which an indicator was off, behind the chart lines. */
@Composable
fun offBandColor(): Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)

/**
 * Grey bands over the plot area for the spans in which the indicator was off. [spans] are in
 * chart x units (slots of the [ChartGrid]), so they line up with the points of the lines.
 */
internal class OffBandsDecoration(private val spans: List<ClosedFloatingPointRange<Double>>, color: Color) : Decoration {
    private val paint = Paint().apply { this.color = color }

    override fun drawUnderLayers(context: CartesianDrawingContext) {
        val bounds = context.layerBounds
        val ranges = context.ranges
        val dims = context.layerDimensions
        val dir = context.layoutDirectionMultiplier
        fun px(x: Double): Float {
            val offset = dims.startPadding + ((x - ranges.minX) / ranges.xStep).toFloat() * dims.xSpacing - context.scroll
            return if (dir > 0) bounds.left + offset else bounds.right - offset
        }
        for (span in spans) {
            val a = px(span.start)
            val b = px(span.endInclusive)
            val left = minOf(a, b).coerceIn(bounds.left, bounds.right)
            val right = maxOf(a, b).coerceIn(bounds.left, bounds.right)
            if (right > left) context.canvas.drawRect(left, bounds.top, right, bounds.bottom, paint)
        }
    }
}

/** The off spans of the window as a chart decoration; empty when there are none. */
@Composable
internal fun rememberOffBands(grid: ChartGrid, off: List<LongRange>): List<Decoration> {
    val color = offBandColor()
    return remember(grid, off, color) {
        if (off.isEmpty()) {
            emptyList()
        } else {
            listOf(OffBandsDecoration(off.map { grid.toXExact(it.first)..grid.toXExact(it.last) }, color))
        }
    }
}

/**
 * Stands in for a chart without data. When the indicator was off for part of the window the
 * spans are drawn as grey bands across the same width the chart would use, with a note; otherwise
 * it just says "No data".
 */
@Composable
fun NoDataPlaceholder(state: HistoryState?, off: List<LongRange>, height: Dp) {
    Box(Modifier.fillMaxWidth().height(height).padding(8.dp), contentAlignment = Alignment.Center) {
        if (state != null && off.isNotEmpty()) {
            val color = offBandColor()
            val span = (state.windowEndMs - state.windowStartMs).coerceAtLeast(1).toFloat()
            Canvas(Modifier.fillMaxSize()) {
                for (r in off) {
                    val left = (r.first - state.windowStartMs) / span * size.width
                    val right = (r.last - state.windowStartMs) / span * size.width
                    drawRect(color, Offset(left, 0f), Size(right - left, size.height))
                }
            }
        }
        val allOff = state != null && off.sumOf { it.last - it.first } >= (state.windowEndMs - state.windowStartMs) * 0.98
        Text(
            stringResource(if (allOff) R.string.chart_indicator_off else R.string.no_data),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The legend line under a chart with off spans: a grey swatch and "Indicator off". */
@Composable
fun OffBandsLegend(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).background(offBandColor(), RoundedCornerShape(2.dp)))
        Text(
            stringResource(R.string.chart_indicator_off),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}
