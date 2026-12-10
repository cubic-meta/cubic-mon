package de.cubicmeta.mon.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings as SystemSettings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.cubicmeta.mon.Area
import de.cubicmeta.mon.IconContent
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.R
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.sampling.Availability

/**
 * The setup assistant shown on the first start of a fresh install (and again from the settings):
 * notifications, the indicators, the features that need a permission, the status bar icon with
 * the start on boot, and a pointer to the alarms. Every choice is written right away through the
 * same calls the settings use, so skipping keeps whatever was chosen so far.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingScreen(onFinish: () -> Unit, viewModel: MainViewModel = viewModel()) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var index by rememberSaveable { mutableIntStateOf(0) }
    val steps = OnboardingStep.entries
    val step = steps[index]
    val last = index == steps.lastIndex
    LaunchedEffect(Unit) { viewModel.beginOnboarding() }
    BackHandler(index > 0) { index-- }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { BrandTitle() },
                actions = {
                    if (!last) TextButton(onClick = onFinish) { Text(stringResource(R.string.onboarding_skip)) }
                },
            )
        },
        bottomBar = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (index > 0) {
                    TextButton(onClick = { index-- }) { Text(stringResource(R.string.onboarding_back)) }
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = { if (last) onFinish() else index++ }) {
                    Text(stringResource(if (last) R.string.onboarding_done else R.string.onboarding_next))
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            LinearProgressIndicator(
                progress = { (index + 1f) / steps.size },
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
            )
            // Keyed so every step starts at the top.
            key(step) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        stringResource(R.string.onboarding_step, index + 1, steps.size),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(stringResource(step.title), style = MaterialTheme.typography.headlineSmall)
                    when (step) {
                        OnboardingStep.WELCOME -> WelcomeStep()
                        OnboardingStep.INDICATORS -> IndicatorsStep(settings, viewModel::availability, viewModel::setIndicatorEnabled)
                        OnboardingStep.EXTRAS -> ExtrasStep(
                            settings,
                            onIndicatorChange = viewModel::setIndicatorEnabled,
                            onBluetoothGranted = viewModel::enableBluetooth,
                        )
                        OnboardingStep.STATUS_BAR -> StatusBarStep(
                            settings,
                            onLiveNotificationChange = viewModel::setLiveNotification,
                            onIconContentChange = viewModel::setIconContent,
                            onStartOnBootChange = viewModel::setStartOnBoot,
                        )
                        OnboardingStep.ALARMS -> AlarmsStep()
                    }
                }
            }
        }
    }
}

@get:StringRes
private val OnboardingStep.title: Int
    get() = when (this) {
        OnboardingStep.WELCOME -> R.string.onboarding_welcome_title
        OnboardingStep.INDICATORS -> R.string.onboarding_indicators_title
        OnboardingStep.EXTRAS -> R.string.onboarding_extras_title
        OnboardingStep.STATUS_BAR -> R.string.onboarding_status_bar_title
        OnboardingStep.ALARMS -> R.string.onboarding_alarms_title
    }

@Composable
private fun Body(@StringRes text: Int) {
    Text(stringResource(text), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun Hint(@StringRes text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** What the app does and the notification permission, with the reason it is needed. */
@Composable
private fun WelcomeStep() {
    val context = LocalContext.current
    Body(R.string.onboarding_welcome_text)
    var asked by rememberSaveable { mutableStateOf(false) }
    val access = rememberRuntimePermission(Manifest.permission.POST_NOTIFICATIONS) {
        NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.onboarding_notifications_title), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(R.string.onboarding_notifications_text),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when {
                access.granted -> Text(
                    stringResource(R.string.permission_granted),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                // The dialog exists from Android 13 on, and only until the user declined it.
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !asked -> Button(onClick = {
                    asked = true
                    access.request()
                }) { Text(stringResource(R.string.onboarding_notifications_allow)) }
                else -> {
                    Text(
                        stringResource(R.string.notifications_denied),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    OutlinedButton(onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName),
                            )
                        }
                    }) { Text(stringResource(R.string.open_settings)) }
                }
            }
        }
    }
}

/** The indicators that need no permission, grouped like in the settings. */
@Composable
private fun IndicatorsStep(
    settings: Settings,
    availability: (Indicator) -> Availability,
    onIndicatorChange: (Indicator, Boolean) -> Unit,
) {
    Body(R.string.onboarding_indicators_text)
    Column {
        Area.entries.forEach { area ->
            val indicators = Indicator.entries.filter { it.area == area && it !in PERMISSION_INDICATORS }
            if (indicators.isEmpty()) return@forEach
            Text(
                stringResource(area.label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            indicators.forEach { indicator ->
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
    Hint(R.string.onboarding_indicators_pages)
}

/**
 * The features that need a permission or reach the internet. All start off; Bluetooth is only
 * switched on once its permission is granted.
 */
@Composable
private fun ExtrasStep(
    settings: Settings,
    onIndicatorChange: (Indicator, Boolean) -> Unit,
    onBluetoothGranted: () -> Unit,
) {
    val context = LocalContext.current
    Body(R.string.onboarding_extras_text)
    val needsGrant = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    fun granted() = !needsGrant ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    var denied by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        denied = !ok
        if (ok) onBluetoothGranted()
    }
    val bluetoothRow = AccessRow(
        title = stringResource(R.string.indicator_bluetooth),
        explanation = stringResource(
            if (denied) R.string.onboarding_bluetooth_denied else R.string.bluetooth_permission_explanation,
        ),
        satisfied = false,
        action = AccessAction.Toggle(settings.enabledFor(Indicator.BLUETOOTH) && granted()) { on ->
            when {
                !on -> onIndicatorChange(Indicator.BLUETOOTH, false)
                granted() -> onBluetoothGranted()
                else -> launcher.launch(Manifest.permission.BLUETOOTH_CONNECT)
            }
        },
    )
    PermissionCard(
        rows = listOf(
            bluetoothRow,
            usageAccessRow(rememberUsageAccess()),
            latencyProbeRow(settings, onIndicatorChange),
        ),
        showSatisfied = true,
    )
    Hint(R.string.onboarding_extras_later)
}

/**
 * Whether the notification carries live values, what the status bar icon shows, and whether
 * monitoring starts with the phone. The icon choices are greyed out without live values, as in
 * the settings.
 */
@Composable
private fun StatusBarStep(
    settings: Settings,
    onLiveNotificationChange: (Boolean) -> Unit,
    onIconContentChange: (IconContent) -> Unit,
    onStartOnBootChange: (Boolean) -> Unit,
) {
    Body(R.string.onboarding_status_bar_text)
    val live = settings.liveNotification
    SwitchRow(
        R.string.setting_live_notification,
        checked = live,
        hint = if (live) R.string.setting_live_notification_on else R.string.setting_live_notification_off,
        onCheckedChange = onLiveNotificationChange,
    )
    val options = IconContent.entries.filter { settings.enabledFor(it.indicator) }
    if (options.isEmpty()) {
        Hint(R.string.onboarding_status_bar_none)
    } else {
        val shown = settings.iconContentToShow()
        Column {
            options.forEach { Choice(it.label, shown == it, enabled = live) { onIconContentChange(it) } }
        }
    }
    SwitchRow(
        R.string.setting_boot,
        checked = settings.startOnBoot,
        hint = R.string.onboarding_boot_hint,
        onCheckedChange = onStartOnBootChange,
    )
}

/** Where the alarms are, and that everything can be changed later. */
@Composable
private fun AlarmsStep() {
    Body(R.string.onboarding_alarms_text)
    Hint(R.string.onboarding_alarms_example)
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Text(
            stringResource(R.string.onboarding_settings_hint),
            modifier = Modifier.padding(16.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** Indicators that need a permission or network access; the extras step covers them. */
private val PERMISSION_INDICATORS = setOf(Indicator.BLUETOOTH, Indicator.LATENCY)
