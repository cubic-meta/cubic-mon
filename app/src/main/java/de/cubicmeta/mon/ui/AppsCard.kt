package de.cubicmeta.mon.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import de.cubicmeta.mon.R
import de.cubicmeta.mon.usage.AppUsage
import de.cubicmeta.mon.usage.AppUsageResult
import de.cubicmeta.mon.usage.UsagePeriod
import de.cubicmeta.mon.usage.UsageTransport
import de.cubicmeta.mon.util.Formatters

/** The top apps by traffic for a period and transport, from the system's network statistics. */
@Composable
fun AppsCard(
    usage: AppUsageResult?,
    period: UsagePeriod,
    transport: UsageTransport,
    onPeriodChange: (UsagePeriod) -> Unit,
    onTransportChange: (UsageTransport) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.apps_title), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                UsagePeriod.entries.forEach {
                    FilterChip(selected = it == period, onClick = { onPeriodChange(it) }, label = { Text(stringResource(it.label)) })
                }
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                UsageTransport.entries.forEachIndexed { index, it ->
                    SegmentedButton(
                        selected = it == transport,
                        onClick = { onTransportChange(it) },
                        shape = SegmentedButtonDefaults.itemShape(index, UsageTransport.entries.size),
                        label = { Text(stringResource(it.label), maxLines = 1) },
                    )
                }
            }
            when (usage) {
                null -> Text(stringResource(R.string.notification_starting), color = MaterialTheme.colorScheme.onSurfaceVariant)
                AppUsageResult.Unsupported -> Text(stringResource(R.string.usage_unsupported), color = MaterialTheme.colorScheme.onSurfaceVariant)
                AppUsageResult.NeedsPermission -> Unit
                is AppUsageResult.Loaded -> {
                    if (usage.apps.isEmpty()) {
                        Text(stringResource(R.string.usage_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val max = usage.apps.maxOfOrNull { it.totalBytes }?.coerceAtLeast(1) ?: 1
                    usage.apps.forEach { AppRow(it, max) }
                }
            }
            Text(
                stringResource(R.string.usage_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AppRow(app: AppUsage, maxBytes: Long) {
    val bitmap = remember(app.uid) { runCatching { app.icon?.toBitmap(96, 96)?.asImageBitmap() }.getOrNull() }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, modifier = Modifier.size(32.dp))
        } else {
            Spacer(Modifier.size(32.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(app.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, modifier = Modifier.weight(1f))
                Text(
                    "↓ ${Formatters.bytes(app.rxBytes)}  ↑ ${Formatters.bytes(app.txBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LinearProgressIndicator(
                progress = { (app.totalBytes.toDouble() / maxBytes).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
