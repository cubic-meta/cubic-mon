package de.cubicmeta.mon.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import java.time.LocalDate
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import de.cubicmeta.mon.AppPage
import de.cubicmeta.mon.Budgets
import de.cubicmeta.mon.HeaderValue
import de.cubicmeta.mon.NotificationValue
import java.util.Locale
import de.cubicmeta.mon.Area
import de.cubicmeta.mon.sampling.Availability
import de.cubicmeta.mon.IconContent
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.MemoryView
import de.cubicmeta.mon.R
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.ThemeMode
import de.cubicmeta.mon.util.SpeedUnit
import de.cubicmeta.mon.speedtest.KnownProvider
import de.cubicmeta.mon.speedtest.SpeedTestDirectory
import de.cubicmeta.mon.speedtest.SpeedTestTarget

@Composable
fun SettingsScreen(
    settings: Settings,
    onUnitChange: (SpeedUnit) -> Unit,
    onIconContentChange: (IconContent) -> Unit,
    onStartOnBootChange: (Boolean) -> Unit,
    onIndicatorChange: (Indicator, Boolean) -> Unit,
    onMemoryViewChange: (MemoryView) -> Unit,
    availability: (Indicator) -> Availability = { Availability.OK },
    onStartPageChange: (AppPage) -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit = {},
    onLiveNotificationChange: (Boolean) -> Unit = {},
    onLockScreenValuesChange: (Boolean) -> Unit = {},
    onBudgetsChange: (Budgets) -> Unit = {},
    onLatencyTargetChange: (String, Int) -> Unit = { _, _ -> },
    onSpeedTestUrlsChange: (String, String) -> Unit = { _, _ -> },
    onHeaderValueChange: (HeaderValue, Boolean) -> Unit = { _, _ -> },
    onNotificationValueChange: (NotificationValue, Boolean) -> Unit = { _, _ -> },
    backupState: BackupState = BackupState.Idle,
    onExportHistory: (Uri) -> Unit = {},
    onImportHistory: (Uri) -> Unit = {},
    onRestartOnboarding: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // General
        Section(R.string.setting_start_page, first = true)
        AppPage.entries.forEach {
            Choice(it.label, settings.startPage == it) { onStartPageChange(it) }
        }

        Section(R.string.setting_theme)
        ThemeMode.entries.forEach {
            Choice(it.label, settings.themeMode == it) { onThemeModeChange(it) }
        }

        Section(R.string.setting_startup)
        SwitchRow(R.string.setting_boot, checked = settings.startOnBoot, onCheckedChange = onStartOnBootChange)

        // Display
        Section(R.string.setting_header)
        HeaderValue.entries.forEach { value ->
            CheckRow(value.label, value in settings.headerValues) { onHeaderValueChange(value, it) }
        }

        Section(R.string.setting_unit)
        Choice(R.string.unit_bytes, settings.unit == SpeedUnit.BYTES) { onUnitChange(SpeedUnit.BYTES) }
        Choice(R.string.unit_bits, settings.unit == SpeedUnit.BITS) { onUnitChange(SpeedUnit.BITS) }

        Section(R.string.setting_memory_view)
        Choice(R.string.memory_view_android_choice, settings.memoryView == MemoryView.ANDROID) {
            onMemoryViewChange(MemoryView.ANDROID)
        }
        Choice(R.string.memory_view_kernel_choice, settings.memoryView == MemoryView.KERNEL) {
            onMemoryViewChange(MemoryView.KERNEL)
        }

        // Notification, with the status bar icon it drives right after it
        Section(R.string.setting_notification)
        val live = settings.liveNotification
        SwitchRow(
            R.string.setting_live_notification,
            checked = live,
            hint = if (live) R.string.setting_live_notification_on else R.string.setting_live_notification_off,
            onCheckedChange = onLiveNotificationChange,
        )
        SwitchRow(
            R.string.setting_lock_screen_values,
            checked = settings.lockScreenValues,
            enabled = live,
            hint = if (settings.lockScreenValues) R.string.setting_lock_screen_values_on else R.string.setting_lock_screen_values_off,
            onCheckedChange = onLockScreenValuesChange,
        )
        Text(
            stringResource(R.string.setting_notification_hint, NotificationValue.MAX),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val full = settings.notificationValues.size >= NotificationValue.MAX
        NotificationValue.entries.forEach { value ->
            val checked = value in settings.notificationValues
            CheckRow(value.label, checked, enabled = live && (checked || !full)) { onNotificationValueChange(value, it) }
        }

        Section(R.string.setting_icon)
        IconContent.entries.forEach {
            Choice(it.label, settings.iconContent == it, enabled = live) { onIconContentChange(it) }
        }

        // Indicators, each area grouped in its own card so the area name never
        // competes with the switch rows below it.
        Section(R.string.setting_indicators)
        Area.entries.forEach { area ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Text(
                        stringResource(area.label),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                    )
                    Indicator.entries.filter { it.area == area }.forEach { indicator ->
                        val supported = availability(indicator) != Availability.UNSUPPORTED
                        SwitchRow(
                            indicator.label,
                            checked = supported && settings.enabledFor(indicator),
                            enabled = supported,
                            hint = if (supported) null else R.string.indicator_unsupported,
                            onCheckedChange = { onIndicatorChange(indicator, it) },
                        )
                    }
                }
            }
        }

        // Network
        Section(R.string.setting_budgets)
        Text(
            stringResource(R.string.budget_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val budgets = settings.budgets
        BudgetField(R.string.budget_mobile_month, budgets.mobileMonthlyBytes) { onBudgetsChange(budgets.copy(mobileMonthlyBytes = it)) }
        BudgetField(R.string.budget_mobile_day, budgets.mobileDailyBytes) { onBudgetsChange(budgets.copy(mobileDailyBytes = it)) }
        BudgetField(R.string.budget_wifi_month, budgets.wifiMonthlyBytes) { onBudgetsChange(budgets.copy(wifiMonthlyBytes = it)) }
        BudgetField(R.string.budget_wifi_day, budgets.wifiDailyBytes) { onBudgetsChange(budgets.copy(wifiDailyBytes = it)) }
        BillingDayField(budgets.billingDay) { onBudgetsChange(budgets.copy(billingDay = it)) }

        Section(R.string.setting_latency)
        LatencyTargetFields(settings.latencyHost, settings.latencyPort, onLatencyTargetChange)

        Section(R.string.setting_speed_test)
        SpeedTestProviders()
        Text(
            stringResource(R.string.speed_test_custom_title),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(top = 12.dp),
        )
        SpeedTestUrlFields(settings.speedTestDownloadUrl, settings.speedTestUploadUrl, onSpeedTestUrlsChange)

        // Data & permissions; the card carries its own "Permissions" title.
        Section(R.string.setting_history_data)
        HistoryDataSection(backupState, onExportHistory, onImportHistory)

        Section(R.string.permissions_title)
        PermissionCard(
            rows = listOfNotNull(
                usageAccessRow(rememberUsageAccess()),
                bluetoothAccessRow(rememberBluetoothAccess()),
                wifiNameRow(rememberWifiNameAccess()),
                latencyProbeRow(settings, onIndicatorChange),
            ),
            showSatisfied = true,
            showTitle = false,
        )

        Section(R.string.setting_onboarding)
        Text(
            stringResource(R.string.setting_onboarding_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = onRestartOnboarding) { Text(stringResource(R.string.setting_onboarding_run)) }

        Section(R.string.about_title)
        AboutSection()
    }
}

/** Version, who made the app with the link to their website, and the license. */
@Composable
private fun AboutSection() {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull().orEmpty()
    }
    val url = stringResource(R.string.about_website_url)
    Text(
        stringResource(R.string.about_version, stringResource(R.string.app_name), version).trim(),
        style = MaterialTheme.typography.bodyLarge,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.about_made_by), style = MaterialTheme.typography.bodyMedium)
        // A device without a browser has nothing to open the link with; the text still names the site.
        TextButton(onClick = { runCatching { uriHandler.openUri(url) } }) {
            Text(stringResource(R.string.about_website))
        }
    }
    Text(
        stringResource(R.string.about_license),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    var showLicense by rememberSaveable { mutableStateOf(false) }
    OutlinedButton(onClick = { showLicense = true }) { Text(stringResource(R.string.about_license_show)) }
    if (showLicense) LicenseDialog(onDismiss = { showLicense = false })
}

/** Export and import of the stored history through the system file picker; import asks first. */
@Composable
private fun HistoryDataSection(state: BackupState, onExport: (Uri) -> Unit, onImport: (Uri) -> Unit) {
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let(onExport)
    }
    var pendingImport by rememberSaveable { mutableStateOf<Uri?>(null) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        pendingImport = uri
    }
    Text(
        stringResource(R.string.history_data_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val idle = state !is BackupState.Running
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { exportLauncher.launch("cubic-mon-history-${LocalDate.now()}.json") }, enabled = idle) {
            Text(stringResource(R.string.history_export))
        }
        // File managers label .json files inconsistently, so accept anything and let the parser decide.
        OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*")) }, enabled = idle) {
            Text(stringResource(R.string.history_import))
        }
    }
    val status = when (state) {
        BackupState.Idle -> null
        is BackupState.Running -> stringResource(
            if (state.kind == BackupState.Kind.EXPORT) R.string.history_exporting else R.string.history_importing,
        )
        is BackupState.Done -> pluralStringResource(
            if (state.kind == BackupState.Kind.EXPORT) R.plurals.history_exported else R.plurals.history_imported,
            state.counts.total,
            state.counts.total,
        )
        is BackupState.Failed -> stringResource(
            if (state.kind == BackupState.Kind.EXPORT) R.string.history_export_failed else R.string.history_import_failed,
            state.message,
        )
    }
    if (status != null) {
        Text(
            status,
            style = MaterialTheme.typography.bodySmall,
            color = if (state is BackupState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    pendingImport?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text(stringResource(R.string.history_import_confirm_title)) },
            text = { Text(stringResource(R.string.history_import_confirm_text)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingImport = null
                    onImport(uri)
                }) { Text(stringResource(R.string.history_import_confirm_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) { Text(stringResource(R.string.history_cancel)) }
            },
        )
    }
}

/**
 * The providers of the speed test. LibreSpeed is built in. The others are only described: each
 * with its URLs to copy into the custom provider below, a link to the operator's page and the
 * note that the data can change.
 */
@Composable
private fun SpeedTestProviders() {
    Text(
        stringResource(R.string.speed_test_providers_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    ProviderHeader(
        name = stringResource(R.string.speed_test_provider_librespeed),
        facts = providerFacts(proprietary = false, tracks = false, uploads = true),
        description = stringResource(R.string.speed_test_provider_librespeed_text),
    ) {
        Text(
            stringResource(R.string.speed_test_provider_default),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Text(
        stringResource(R.string.speed_test_known_title),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 12.dp),
    )
    Text(
        stringResource(R.string.speed_test_known_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    SpeedTestDirectory.entries.forEach { KnownProviderCard(it) }
    Text(
        stringResource(R.string.speed_test_known_as_of),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** One described provider: what it is, its URLs with a copy button each, and its website. */
@Composable
private fun KnownProviderCard(entry: KnownProvider) {
    val uriHandler = LocalUriHandler.current
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ProviderHeader(
                name = entry.name,
                facts = providerFacts(entry.proprietary, entry.tracks, uploads = entry.uploadUrl != null),
                description = stringResource(entry.description),
            ) {}
            CopyableUrl(R.string.speed_test_download, entry.downloadUrl)
            entry.uploadUrl?.let { CopyableUrl(R.string.speed_test_upload, it) }
            TextButton(
                onClick = { runCatching { uriHandler.openUri(entry.website) } },
                contentPadding = PaddingValues(0.dp),
            ) {
                Text(stringResource(R.string.speed_test_known_website, entry.website.removePrefix("https://").trimEnd('/')))
            }
        }
    }
}

/** A URL to read, select or copy as a whole. */
@Composable
private fun CopyableUrl(@StringRes label: Int, url: String) {
    val context = LocalContext.current
    val name = stringResource(label)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SelectionContainer { Text(url, style = MaterialTheme.typography.bodySmall) }
        }
        TextButton(
            onClick = {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText(name, url))
                // Android 13 and later confirm a copy themselves.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    Toast.makeText(context, R.string.speed_test_known_copied, Toast.LENGTH_SHORT).show()
                }
            },
        ) {
            Text(stringResource(R.string.speed_test_known_copy))
        }
    }
}

/** A provider with what the user should know before using it, and something on the right. */
@Composable
private fun ProviderHeader(name: String, facts: String, description: String, trailing: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(facts, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}

/** "Proprietary: no · Tracks data: no", plus "Download only" where the provider takes no upload. */
@Composable
private fun providerFacts(proprietary: Boolean, tracks: Boolean, uploads: Boolean): String {
    val yes = stringResource(R.string.yes)
    val no = stringResource(R.string.no)
    return listOfNotNull(
        stringResource(R.string.speed_test_fact_proprietary, if (proprietary) yes else no),
        stringResource(R.string.speed_test_fact_tracks, if (tracks) yes else no),
        stringResource(R.string.speed_test_fact_download_only).takeIf { !uploads },
    ).joinToString(" · ")
}

private val KnownProvider.description: Int
    get() = when (name) {
        "wilhelm.tel" -> R.string.speed_test_provider_wilhelm_tel_text
        else -> R.string.speed_test_provider_testdebit_text
    }

/** The custom speed test target; stored as typed, the card only uses https URLs. */
@Composable
private fun SpeedTestUrlFields(download: String, upload: String, onChange: (String, String) -> Unit) {
    var downloadText by rememberSaveable { mutableStateOf(download) }
    var uploadText by rememberSaveable { mutableStateOf(upload) }
    Text(
        stringResource(R.string.speed_test_custom_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    @Composable
    fun UrlField(value: String, @StringRes label: Int, onValue: (String) -> Unit) {
        val invalid = value.isNotBlank() && !SpeedTestTarget.isHttps(value.trim())
        OutlinedTextField(
            value = value,
            onValueChange = onValue,
            label = { Text(stringResource(label)) },
            singleLine = true,
            isError = invalid,
            supportingText = if (invalid) {
                { Text(stringResource(R.string.speed_test_url_invalid)) }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    UrlField(downloadText, R.string.speed_test_download_url) {
        downloadText = it
        onChange(it, uploadText)
    }
    UrlField(uploadText, R.string.speed_test_upload_url) {
        uploadText = it
        onChange(downloadText, it)
    }
}

@Composable
private fun LatencyTargetFields(host: String, port: Int, onChange: (String, Int) -> Unit) {
    var hostText by rememberSaveable { mutableStateOf(host) }
    var portText by rememberSaveable { mutableStateOf(port.toString()) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = hostText,
            onValueChange = { value ->
                hostText = value
                val p = portText.trim().toIntOrNull()
                if (value.isNotBlank() && p != null && p in 1..65535) onChange(value.trim(), p)
            },
            label = { Text(stringResource(R.string.latency_host)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.weight(2f),
        )
        OutlinedTextField(
            value = portText,
            onValueChange = { value ->
                portText = value
                val p = value.trim().toIntOrNull()
                if (hostText.isNotBlank() && p != null && p in 1..65535) onChange(hostText.trim(), p)
            },
            label = { Text(stringResource(R.string.latency_port)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f),
        )
    }
}

/** A labelled switch row; the label reads as an item, not as a heading. */
@Composable
internal fun SwitchRow(
    @StringRes label: Int,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    @StringRes hint: Int? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                stringResource(label),
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (hint != null) {
                Text(
                    stringResource(hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** A budget in gigabytes; empty switches it off. The text is kept while typing, the bytes follow. */
@Composable
private fun BudgetField(@StringRes label: Int, bytes: Long?, onChange: (Long?) -> Unit) {
    var text by rememberSaveable { mutableStateOf(bytes?.let { gigabytesText(it) } ?: "") }
    OutlinedTextField(
        value = text,
        onValueChange = { value ->
            text = value
            val parsed = parseGigabytes(value)
            if (parsed != INVALID_INPUT) onChange(parsed)
        },
        label = { Text(stringResource(label)) },
        suffix = { Text("GB") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun BillingDayField(day: Int, onChange: (Int) -> Unit) {
    var text by rememberSaveable { mutableStateOf(day.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { value ->
            text = value
            value.trim().toIntOrNull()?.takeIf { it in 1..28 }?.let(onChange)
        },
        label = { Text(stringResource(R.string.budget_billing_day)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Marker for text that is neither empty nor a number; the stored value is left alone then. */
private const val INVALID_INPUT = -1L

/** Gigabytes (decimal, as carriers count) to bytes: empty → null (off), garbage → [INVALID_INPUT]. */
internal fun parseGigabytes(text: String): Long? {
    val trimmed = text.trim().replace(',', '.')
    if (trimmed.isEmpty()) return null
    val gb = trimmed.toDoubleOrNull() ?: return INVALID_INPUT
    if (gb <= 0 || gb.isNaN() || gb > 1_000_000) return INVALID_INPUT
    return (gb * 1_000_000_000).toLong()
}

internal fun gigabytesText(bytes: Long): String =
    String.format(Locale.US, "%.2f", bytes / 1_000_000_000.0).trimEnd('0').trimEnd('.')

@Composable
private fun CheckRow(@StringRes label: Int, checked: Boolean, enabled: Boolean = true, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(
            stringResource(label),
            Modifier.padding(start = 12.dp),
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * A section header: bold, in the primary colour and preceded by a divider so it clearly
 * dominates the rows beneath it instead of blending in with them.
 */
@Composable
internal fun Section(@StringRes title: Int, first: Boolean = false) {
    if (!first) HorizontalDivider(Modifier.padding(top = 20.dp, bottom = 4.dp))
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = if (first) 8.dp else 0.dp, bottom = 4.dp),
    )
}

@Composable
internal fun Choice(@StringRes label: Int, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Text(
            stringResource(label),
            Modifier.padding(start = 12.dp),
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@get:StringRes
private val ThemeMode.label: Int
    get() = when (this) {
        ThemeMode.SYSTEM -> R.string.theme_system
        ThemeMode.LIGHT -> R.string.theme_light
        ThemeMode.DARK -> R.string.theme_dark
    }
