package de.cubicmeta.mon.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.cubicmeta.mon.HeaderValue
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.R
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.sampling.GaugeReading
import de.cubicmeta.mon.sampling.LiveSeries
import de.cubicmeta.mon.sampling.LiveSpeed
import de.cubicmeta.mon.sampling.Transport
import de.cubicmeta.mon.service.NotificationFactory
import de.cubicmeta.mon.util.Formatters
import de.cubicmeta.mon.util.SpeedUnit

/**
 * The string res id of the network page's header label. Derived from the indicator switches and
 * the tracked transport, never from speed == null: with the network indicator off there is
 * never a speed, yet monitoring runs on the memory indicator alone.
 */
@StringRes
fun headerLabel(networkEnabled: Boolean, memoryEnabled: Boolean, transport: Transport?): Int = when {
    !networkEnabled && !memoryEnabled -> R.string.service_stopped
    !networkEnabled -> R.string.service_memory_only
    transport == null -> R.string.notification_starting
    else -> NotificationFactory.transportLabel(transport)
}

/** The header values that are both selected and backed by a switched-on indicator. */
internal fun shownHeaderValues(settings: Settings, values: Set<HeaderValue>): List<HeaderValue> =
    HeaderValue.entries.filter { it in values && settings.enabledFor(it.indicator) }

/**
 * The live values card. [values] picks what it shows (the overview lets the user choose in the
 * settings; the network page shows the speed alone); [label] is the line above the numbers.
 */
@Composable
fun LiveHeader(
    speed: LiveSpeed?,
    gauge: GaugeReading?,
    series: LiveSeries?,
    settings: Settings,
    values: Set<HeaderValue>,
    @StringRes label: Int,
    modifier: Modifier = Modifier,
    /** Show the values of switched-off indicators as "N/A" instead of leaving them out (detail pages). */
    showOff: Boolean = false,
) {
    val shown = if (showOff) HeaderValue.entries.filter { it in values } else shownHeaderValues(settings, values)
    val text = when {
        showOff -> label
        !settings.anyIndicatorEnabled -> R.string.service_stopped
        shown.isEmpty() -> R.string.header_empty
        else -> label
    }
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(
                text = stringResource(text),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (shown.isEmpty()) return@Column
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                shown.forEach { value ->
                    when (value) {
                        HeaderValue.NETWORK -> {
                            val off = !settings.enabledFor(value.indicator)
                            SpeedValue("↓ " + stringResource(R.string.download), speed?.rxBps, settings.unit, MaterialTheme.colorScheme.primary, off)
                            SpeedValue("↑ " + stringResource(R.string.upload), speed?.txBps, settings.unit, MaterialTheme.colorScheme.tertiary, off)
                        }
                        HeaderValue.MEMORY -> PercentValue(
                            stringResource(R.string.memory),
                            gauge?.permille(settings.memoryView),
                            MaterialTheme.colorScheme.tertiary,
                            off = !settings.enabledFor(value.indicator),
                        )
                        HeaderValue.CPU -> PercentValue(
                            stringResource(R.string.page_cpu),
                            series?.get(SeriesId.CPU_FREQ_PERMILLE),
                            chartColor(0),
                            off = !settings.enabledFor(value.indicator),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun PercentValue(label: String, permille: Long?, color: Color, off: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = color)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                if (off) stringResource(R.string.not_available) else permille?.let { "${(it + 5) / 10}" } ?: "–",
                style = MaterialTheme.typography.displayMedium,
                color = if (off) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
            )
            Text(
                if (off) "" else "%",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
            )
        }
    }
}

@Composable
private fun SpeedValue(label: String, bps: Long?, unit: SpeedUnit, color: Color, off: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = color)
        val value = bps?.takeIf { !off }?.let { Formatters.rate(it.toDouble(), unit) }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                if (off) stringResource(R.string.not_available) else value?.value ?: "–",
                style = MaterialTheme.typography.displayMedium,
                color = if (off) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
            )
            Text(
                value?.unit ?: "",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
            )
        }
    }
}
