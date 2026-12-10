package de.cubicmeta.mon.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.core.content.ContextCompat
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.R
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.usage.UsageAccess

/** The Usage Access state, re-checked whenever the app comes back from the system settings. */
@Composable
fun rememberUsageAccess(): AccessState {
    val context = LocalContext.current
    return rememberSpecialAccess(check = { UsageAccess.isGranted(context) }, intent = { UsageAccess.settingsIntent() })
}

/**
 * The location permission, which Android demands before it tells the name of the connected
 * Wi-Fi. Fine and coarse are asked for together, as Android 12 requires; only the fine one
 * counts, since an approximate grant does not unlock the name.
 */
@Composable
fun rememberWifiNameAccess(): AccessState {
    val context = LocalContext.current
    return rememberRuntimePermissions(
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
    ) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
}

/** The permission card row for the Wi-Fi name in the speed test results. */
@Composable
fun wifiNameRow(access: AccessState): AccessRow = AccessRow(
    title = stringResource(R.string.wifi_name_title),
    explanation = stringResource(R.string.wifi_name_explanation),
    satisfied = access.granted,
    action = AccessAction.Button(stringResource(R.string.allow), access.request),
    revoke = access.revoke,
)

/** The opt-in row for the latency probe: a switch, with the target named in the explanation. */
@Composable
fun latencyProbeRow(settings: Settings, onIndicatorChange: (Indicator, Boolean) -> Unit): AccessRow = AccessRow(
    title = stringResource(R.string.latency_probe_title),
    explanation = stringResource(R.string.latency_probe_explanation, "${settings.latencyHost}:${settings.latencyPort}"),
    // A switch is always worth showing; "satisfied" would hide it from the detail page.
    satisfied = false,
    action = AccessAction.Toggle(settings.enabledFor(Indicator.LATENCY)) { onIndicatorChange(Indicator.LATENCY, it) },
)

/** The permission card row for Usage Access: what it is, why, and the button to the system list. */
@Composable
fun usageAccessRow(access: AccessState): AccessRow = AccessRow(
    title = stringResource(R.string.usage_access_title),
    explanation = stringResource(R.string.usage_access_explanation),
    satisfied = access.granted,
    action = AccessAction.Button(stringResource(R.string.open_settings), access.request),
    revoke = access.revoke,
)
