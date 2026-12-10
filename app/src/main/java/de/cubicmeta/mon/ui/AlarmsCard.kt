package de.cubicmeta.mon.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.cubicmeta.mon.Area
import de.cubicmeta.mon.R
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.alarm.Alarm
import de.cubicmeta.mon.alarm.AlarmMetric
import de.cubicmeta.mon.sampling.CpuFreqSource

/** The choices of the dialog; a stored alarm always uses one of them. */
private val DURATIONS_MS = listOf(10_000L, 60_000L, 5 * 60_000L, 15 * 60_000L)
private val REPEATS_MS = listOf(null, 5 * 60_000L, 15 * 60_000L, 60 * 60_000L)

/**
 * The alarms of one page: one row per alarm with its condition and an on/off switch, a tap
 * opens the editor. [metrics] are the values of the page an alarm can watch.
 */
@Composable
fun AlarmsCard(
    metrics: List<AlarmMetric>,
    alarms: List<Alarm>,
    settings: Settings,
    onSave: (Alarm) -> Unit,
    onDelete: (Alarm) -> Unit,
    onEnabledChange: (Alarm, Boolean) -> Unit,
) {
    if (metrics.isEmpty()) return
    val mine = alarms.filter { it.metric in metrics }
    var editing by remember { mutableStateOf<Alarm?>(null) }
    var adding by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(top = 16.dp, start = 16.dp, end = 16.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.alarms_title), style = MaterialTheme.typography.labelLarge)
            if (mine.isEmpty()) {
                Text(
                    stringResource(R.string.alarms_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            mine.forEach { alarm ->
                AlarmRow(alarm, settings, onClick = { editing = alarm }, onEnabledChange = { onEnabledChange(alarm, it) })
            }
            TextButton(onClick = { adding = true }, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.alarm_add))
            }
        }
    }
    if (adding || editing != null) {
        AlarmDialog(
            metrics = metrics,
            initial = editing,
            settings = settings,
            onDismiss = {
                adding = false
                editing = null
            },
            onSave = {
                onSave(it)
                adding = false
                editing = null
            },
            onDelete = editing?.let { alarm ->
                {
                    onDelete(alarm)
                    editing = null
                }
            },
        )
    }
}

@Composable
private fun AlarmRow(alarm: Alarm, settings: Settings, onClick: () -> Unit, onEnabledChange: (Boolean) -> Unit) {
    val indicatorOn = settings.enabledFor(alarm.metric.indicator)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(stringResource(alarm.metric.label), style = MaterialTheme.typography.titleSmall)
            Text(
                alarmSummary(alarm, settings),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when {
                alarm.enabled && !indicatorOn -> Text(
                    stringResource(R.string.alarm_indicator_off),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                alarm.enabled && alarm.firing -> Text(
                    stringResource(R.string.alarm_firing),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Switch(checked = alarm.enabled, onCheckedChange = onEnabledChange)
    }
}

/** "Below 20 % · for 1 min · once". */
@Composable
private fun alarmSummary(alarm: Alarm, settings: Settings): String {
    val metric = alarm.metric
    fun v(stored: Long) = AlarmFormat.value(metric, stored, settings.unit)
    val condition = when {
        metric.isFlag -> stringResource(if (alarm.upper != null) R.string.alarm_cond_on else R.string.alarm_cond_off)
        alarm.lower != null && alarm.upper != null -> stringResource(R.string.alarm_cond_outside, v(alarm.lower), v(alarm.upper))
        alarm.lower != null -> stringResource(R.string.alarm_cond_below, v(alarm.lower))
        else -> stringResource(R.string.alarm_cond_above, v(alarm.upper ?: 0))
    }
    val duration = stringResource(R.string.alarm_cond_duration, AlarmFormat.duration(alarm.minDurationMs))
    val repeat = alarm.repeatEveryMs?.let { stringResource(R.string.alarm_repeat_every, AlarmFormat.duration(it)) }
        ?: stringResource(R.string.alarm_repeat_once)
    return listOf(condition, duration, repeat.lowercase()).joinToString(SeriesFormat.SEPARATOR)
}

@Composable
private fun AlarmDialog(
    metrics: List<AlarmMetric>,
    initial: Alarm?,
    settings: Settings,
    onDismiss: () -> Unit,
    onSave: (Alarm) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val speedUnit = settings.unit
    var metric by remember { mutableStateOf(initial?.metric ?: metrics.first()) }
    var lowerText by remember { mutableStateOf(initial?.lower?.takeIf { !metric.isFlag }?.let { AlarmFormat.field(metric, it, speedUnit) }.orEmpty()) }
    var upperText by remember { mutableStateOf(initial?.upper?.takeIf { !metric.isFlag }?.let { AlarmFormat.field(metric, it, speedUnit) }.orEmpty()) }
    var whenOn by remember { mutableStateOf(initial?.let { it.upper != null } ?: true) }
    var duration by remember { mutableLongStateOf(initial?.minDurationMs ?: Alarm.DEFAULT_DURATION_MS) }
    var repeat by remember { mutableStateOf(initial?.repeatEveryMs) }

    val lowerValue = AlarmFormat.parse(lowerText)
    val upperValue = AlarmFormat.parse(upperText)
    val (lower, upper) = if (metric.isFlag) {
        Alarm.flagLimits(whenOn)
    } else {
        lowerValue?.let { metric.toStored(it, speedUnit) } to upperValue?.let { metric.toStored(it, speedUnit) }
    }
    val candidate = (initial ?: Alarm(metric = metric)).copy(
        metric = metric, lower = lower, upper = upper, minDurationMs = duration, repeatEveryMs = repeat,
    )
    val unparsable = (lowerText.isNotBlank() && lowerValue == null) || (upperText.isNotBlank() && upperValue == null)
    val error = when {
        metric.isFlag -> null
        unparsable -> R.string.alarm_invalid_number
        lower == null && upper == null -> R.string.alarm_invalid_empty
        !candidate.isValid -> R.string.alarm_invalid_order
        else -> null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (initial == null) R.string.alarm_new else R.string.alarm_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricPicker(metrics, metric) {
                    if (it != metric) {
                        metric = it
                        lowerText = ""
                        upperText = ""
                    }
                }
                if (metric.isFlag) {
                    Text(stringResource(R.string.alarm_when), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = whenOn, onClick = { whenOn = true }, label = { Text(stringResource(R.string.alarm_cond_on)) })
                        FilterChip(selected = !whenOn, onClick = { whenOn = false }, label = { Text(stringResource(R.string.alarm_cond_off)) })
                    }
                } else {
                    val unit = metric.displayUnit(speedUnit)
                    LimitField(R.string.alarm_lower, lowerText, unit) { lowerText = it }
                    LimitField(R.string.alarm_upper, upperText, unit) { upperText = it }
                    // Both fields empty is the starting point, not a mistake: the hint explains it.
                    val shown = error.takeIf { lowerText.isNotBlank() || upperText.isNotBlank() }
                    Text(
                        stringResource(shown ?: R.string.alarm_limits_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (shown != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(stringResource(if (metric.isFlag) R.string.alarm_duration_flag else R.string.alarm_duration), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DURATIONS_MS.forEach {
                        FilterChip(selected = it == duration, onClick = { duration = it }, label = { Text(AlarmFormat.duration(it)) })
                    }
                }
                Text(stringResource(R.string.alarm_repeat), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    REPEATS_MS.forEach {
                        FilterChip(
                            selected = it == repeat,
                            onClick = { repeat = it },
                            label = {
                                Text(
                                    if (it == null) {
                                        stringResource(R.string.alarm_repeat_once)
                                    } else {
                                        stringResource(R.string.alarm_repeat_every, AlarmFormat.duration(it))
                                    },
                                )
                            },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(candidate) }, enabled = error == null) { Text(stringResource(R.string.alarm_save)) }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) { Text(stringResource(R.string.alarm_delete), color = MaterialTheme.colorScheme.error) }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

@Composable
private fun MetricPicker(metrics: List<AlarmMetric>, selected: AlarmMetric, onSelect: (AlarmMetric) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        Text(stringResource(R.string.alarm_value), style = MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Text(stringResource(selected.label), Modifier.weight(1f))
                Text("▾")
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                metrics.forEach {
                    DropdownMenuItem(
                        text = { Text(stringResource(it.label)) },
                        onClick = {
                            onSelect(it)
                            open = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun LimitField(label: Int, text: String, unit: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = text,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        suffix = if (unit.isNotEmpty()) {
            { Text(unit) }
        } else {
            null
        },
        singleLine = true,
        // Text, not Decimal: several values (dBm, the discharge current) are negative, and not
        // every number pad offers a minus sign.
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * The values of [area] an alarm can watch. Clusters the CPU does not have are left out once the
 * frequency source has found the real ones.
 */
internal fun alarmMetrics(area: Area, clusterCount: Int): List<AlarmMetric> =
    AlarmMetric.entries.filter { metric ->
        val cluster = CpuFreqSource.CLUSTER_SERIES.indexOf(metric.series)
        metric.indicator.area == area && (cluster < 0 || clusterCount == 0 || cluster < clusterCount)
    }
