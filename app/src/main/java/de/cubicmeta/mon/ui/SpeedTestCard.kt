package de.cubicmeta.mon.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.cubicmeta.mon.R
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.history.db.SpeedTestEntity
import de.cubicmeta.mon.sampling.Transport
import de.cubicmeta.mon.sampling.WifiNameSource
import de.cubicmeta.mon.service.NotificationFactory
import de.cubicmeta.mon.speedtest.LibreSpeedServer
import de.cubicmeta.mon.speedtest.SpeedTestPhase
import de.cubicmeta.mon.speedtest.SpeedTestProvider
import de.cubicmeta.mon.speedtest.SpeedTestTarget
import de.cubicmeta.mon.speedtest.SpeedTestTransport
import de.cubicmeta.mon.util.Formatters
import de.cubicmeta.mon.util.SpeedUnit
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * The manual speed test: provider choice, start/cancel, the values of the running or last test
 * and the recent results. Nothing here touches the network until Start is tapped (or the
 * LibreSpeed server picker is opened, which fetches the server list).
 */
@Composable
fun SpeedTestCard(
    settings: Settings,
    target: SpeedTestTarget?,
    state: SpeedTestState,
    /** The results of the current page, newest first. */
    results: List<SpeedTestEntity>,
    /** The newest result of all, for the big values while no test runs. */
    latest: SpeedTestEntity?,
    pages: ResultPages,
    onPageChange: (Int) -> Unit,
    onManageProviders: () -> Unit,
    servers: ServerListState,
    currentTransport: () -> Transport,
    onProviderChange: (SpeedTestProvider) -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onLoadServers: () -> Unit,
    onPickServer: (LibreSpeedServer) -> Unit,
    onClear: () -> Unit,
    onNameNetwork: (timeMs: Long, name: String) -> Unit,
) {
    val running = state is SpeedTestState.Running
    var pickServer by rememberSaveable { mutableStateOf(false) }
    var confirmMobile by rememberSaveable { mutableStateOf(false) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    // The result whose network name is being edited, by its time; null while no dialog is open.
    var naming by rememberSaveable { mutableStateOf<Long?>(null) }
    val provider = settings.activeSpeedTestProvider

    fun start() {
        when {
            target == null && provider == SpeedTestProvider.LIBRESPEED -> {
                onLoadServers()
                pickServer = true
            }
            target == null -> Unit
            currentTransport() == Transport.MOBILE -> confirmMobile = true
            else -> onStart()
        }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.speed_test_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ProviderDropdown(provider, settings.speedTestProviders, enabled = !running, onProviderChange, onManageProviders)
            TargetLine(provider, target, running) {
                onLoadServers()
                pickServer = true
            }

            val values = displayedValues(state, latest)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                val unit = settings.unit
                val down = values.downloadBps?.let { rate(it, unit) }
                val up = values.uploadBps?.let { rate(it, unit) }
                BigValue(stringResource(R.string.speed_test_download), down?.value, down?.unit.orEmpty(), MaterialTheme.colorScheme.primary)
                BigValue(stringResource(R.string.speed_test_upload), up?.value, up?.unit.orEmpty(), MaterialTheme.colorScheme.tertiary)
                BigValue(stringResource(R.string.speed_test_ping), values.pingUs?.let(::milliseconds), "ms", chartColor(2))
            }

            when (state) {
                is SpeedTestState.Running -> {
                    val p = state.progress
                    Text(
                        stringResource(
                            when (p.phase) {
                                SpeedTestPhase.PING -> R.string.speed_test_phase_ping
                                SpeedTestPhase.DOWNLOAD -> R.string.speed_test_phase_download
                                SpeedTestPhase.UPLOAD -> R.string.speed_test_phase_upload
                            },
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    LinearProgressIndicator(progress = { overallProgress(p.phase, p.fraction, target?.uploadUrl != null) }, modifier = Modifier.fillMaxWidth())
                }
                is SpeedTestState.Done -> Text(
                    resultFacts(state.result),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                is SpeedTestState.Failed -> Text(
                    if (state.reason == SpeedTestState.Failed.Reason.OFFLINE) {
                        stringResource(R.string.speed_test_offline)
                    } else {
                        stringResource(R.string.speed_test_failed, state.message.orEmpty())
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                SpeedTestState.Idle -> Unit
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (running) {
                    OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.speed_test_cancel)) }
                } else {
                    val canStart = target != null || provider == SpeedTestProvider.LIBRESPEED
                    Button(onClick = ::start, enabled = canStart) { Text(stringResource(R.string.speed_test_start)) }
                }
            }
            target?.let {
                Text(
                    stringResource(R.string.speed_test_hint, SpeedTestTarget.hostOf(it.downloadUrl)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (pages.count > 0) {
                HorizontalDivider()
                Text(
                    stringResource(R.string.speed_test_results),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                results.forEach { result -> ResultRow(result, settings.unit, onEditName = { naming = result.timeMs }) }
                if (pages.hasNewer || pages.hasOlder) ResultPager(pages, onPageChange)
                TextButton(onClick = { confirmClear = true }, enabled = !running) {
                    Text(stringResource(R.string.speed_test_clear))
                }
            }
        }
    }

    if (pickServer) {
        ServerPicker(
            servers = servers,
            selected = settings.libreSpeedServer,
            onRetry = onLoadServers,
            onPick = {
                pickServer = false
                onPickServer(it)
            },
            onDismiss = { pickServer = false },
        )
    }
    if (confirmMobile) {
        AlertDialog(
            onDismissRequest = { confirmMobile = false },
            title = { Text(stringResource(R.string.speed_test_mobile_title)) },
            text = { Text(stringResource(R.string.speed_test_mobile_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmMobile = false
                    onStart()
                }) { Text(stringResource(R.string.speed_test_mobile_ok)) }
            },
            dismissButton = { TextButton(onClick = { confirmMobile = false }) { Text(stringResource(R.string.speed_test_cancel)) } },
        )
    }
    results.firstOrNull { it.timeMs == naming }?.let { result ->
        NetworkNameDialog(
            current = result.networkName.orEmpty(),
            onSave = {
                naming = null
                onNameNetwork(result.timeMs, it)
            },
            onDismiss = { naming = null },
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.speed_test_clear_title)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClear()
                }) { Text(stringResource(R.string.speed_test_clear_ok)) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.speed_test_cancel)) } },
        )
    }
}

internal val SpeedTestProvider.label: Int
    get() = when (this) {
        SpeedTestProvider.LIBRESPEED -> R.string.speed_test_provider_librespeed
        SpeedTestProvider.CUSTOM -> R.string.speed_test_provider_custom
    }

/** The provider the next test runs against, with the way to the settings where another one is set up. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProviderDropdown(
    selected: SpeedTestProvider,
    offered: List<SpeedTestProvider>,
    enabled: Boolean,
    onSelect: (SpeedTestProvider) -> Unit,
    onManage: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded && enabled, onExpandedChange = { if (enabled) expanded = it }) {
        OutlinedTextField(
            value = stringResource(selected.label),
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            singleLine = true,
            label = { Text(stringResource(R.string.speed_test_provider)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded && enabled) },
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            offered.forEach { provider ->
                DropdownMenuItem(
                    text = { Text(stringResource(provider.label)) },
                    onClick = {
                        expanded = false
                        onSelect(provider)
                    },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.speed_test_manage_providers), color = MaterialTheme.colorScheme.primary) },
                onClick = {
                    expanded = false
                    onManage()
                },
            )
        }
    }
}

/** Newer and older results, with the positions the page shows. */
@Composable
private fun ResultPager(pages: ResultPages, onPageChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { onPageChange(pages.page - 1) }, enabled = pages.hasNewer) {
            Text(stringResource(R.string.speed_test_newer))
        }
        Text(
            stringResource(R.string.speed_test_page, pages.first, pages.last, pages.count),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { onPageChange(pages.page + 1) }, enabled = pages.hasOlder) {
            Text(stringResource(R.string.speed_test_older))
        }
    }
}

/** The server line under the provider choice; LibreSpeed's can be changed. */
@Composable
private fun TargetLine(provider: SpeedTestProvider, target: SpeedTestTarget?, running: Boolean, onChangeServer: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val text = when {
            target != null -> stringResource(R.string.speed_test_server, target.label)
            provider == SpeedTestProvider.LIBRESPEED -> stringResource(R.string.speed_test_no_server)
            else -> stringResource(R.string.speed_test_custom_missing)
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        if (provider == SpeedTestProvider.LIBRESPEED) {
            TextButton(onClick = onChangeServer, enabled = !running) {
                Text(stringResource(if (target == null) R.string.speed_test_choose_server else R.string.speed_test_change_server))
            }
        }
    }
}

private class Shown(val pingUs: Long?, val downloadBps: Long?, val uploadBps: Long?)

/** The running test's values so far, else the finished one's, else the latest stored result. */
private fun displayedValues(state: SpeedTestState, latest: SpeedTestEntity?): Shown = when (state) {
    is SpeedTestState.Running -> Shown(state.pingUs, state.downloadBps, state.uploadBps)
    is SpeedTestState.Done -> Shown(state.result.pingUs, state.result.downBps, state.result.upBps)
    else -> latest?.let { Shown(it.pingUs, it.downBps, it.upBps) } ?: Shown(null, null, null)
}

/** Ping takes a tenth of the bar, download and upload share the rest. */
internal fun overallProgress(phase: SpeedTestPhase, fraction: Float, withUpload: Boolean): Float {
    val transfer = if (withUpload) 0.45f else 0.9f
    return when (phase) {
        SpeedTestPhase.PING -> 0.1f * fraction
        SpeedTestPhase.DOWNLOAD -> 0.1f + transfer * fraction
        SpeedTestPhase.UPLOAD -> 0.55f + 0.45f * fraction
    }.coerceIn(0f, 1f)
}

private fun rate(bitsPerSecond: Long, unit: SpeedUnit) = Formatters.rate(bitsPerSecond / 8.0, unit)

/** "8.4" below 10 ms, "23" above. */
internal fun milliseconds(us: Long, locale: Locale = Locale.getDefault()): String =
    if (us < 9_950) String.format(locale, "%.1f", us / 1000.0) else ((us + 500) / 1000).toString()

@Composable
private fun resultFacts(result: SpeedTestEntity): String = listOfNotNull(
    result.jitterUs?.let { "${stringResource(R.string.speed_test_jitter)} ${milliseconds(it)} ms" },
    stringResource(R.string.speed_test_data_used, Formatters.bytes(result.downBytes + result.upBytes).toString()),
).joinToString(" · ")

/** Sets, changes or (left empty) removes the network name of one result. */
@Composable
private fun NetworkNameDialog(current: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    // Opens ready to type, with the cursor behind the present name.
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(current, TextRange(current.length)))
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.speed_test_network_name_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.speed_test_network_name_text), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = field,
                    onValueChange = { if (it.text.length <= WifiNameSource.MAX_NAME_LENGTH) field = it },
                    label = { Text(stringResource(R.string.speed_test_network_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(field.text) }) { Text(stringResource(R.string.speed_test_network_name_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.speed_test_cancel)) } },
    )
}

/** "12.11.26, 14:03 · Wi-Fi · MyNetwork · LibreSpeed": when, on which network, against whom. */
internal fun resultHeadline(time: String, transport: String, networkName: String?, provider: String?): String =
    listOfNotNull(time, transport, networkName?.takeIf { it.isNotBlank() }, provider).joinToString(" · ")

@Composable
private fun ResultRow(result: SpeedTestEntity, unit: SpeedUnit, onEditName: () -> Unit) {
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    val transport = stringResource(NotificationFactory.transportLabel(SpeedTestTransport.fromId(result.transport)))
    val provider = SpeedTestProvider.fromId(result.provider)?.let { stringResource(it.label) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                resultHeadline(format.format(Date(result.timeMs)), transport, result.networkName, provider),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                listOfNotNull(
                    result.downBps?.let { "↓ ${rate(it, unit)}" },
                    result.upBps?.let { "↑ ${rate(it, unit)}" },
                    // A no-break space: on a narrow screen the unit must not wrap away from its number.
                    result.pingUs?.let { "${milliseconds(it)}\u00A0ms" },
                ).joinToString("  "),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                result.server,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onEditName) {
            Icon(
                painterResource(R.drawable.ic_edit),
                contentDescription = stringResource(R.string.speed_test_network_name_title),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun ServerPicker(
    servers: ServerListState,
    selected: LibreSpeedServer?,
    onRetry: () -> Unit,
    onPick: (LibreSpeedServer) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.speed_test_servers_title)) },
        text = {
            when (servers) {
                ServerListState.Idle, ServerListState.Loading -> Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.speed_test_servers_loading))
                }
                is ServerListState.Failed -> Text(
                    stringResource(R.string.speed_test_servers_failed, servers.message),
                    color = MaterialTheme.colorScheme.error,
                )
                is ServerListState.Loaded -> Box(Modifier.heightIn(max = 420.dp)) {
                    LazyColumn {
                        items(servers.servers) { server ->
                            val isSelected = server.server == selected?.server
                            Text(
                                server.name,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPick(server) }
                                    .padding(vertical = 12.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (servers is ServerListState.Failed) {
                TextButton(onClick = onRetry) { Text(stringResource(R.string.speed_test_servers_retry)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.speed_test_cancel)) } },
    )
}
