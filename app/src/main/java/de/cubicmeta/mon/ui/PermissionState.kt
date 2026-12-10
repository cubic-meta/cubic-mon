package de.cubicmeta.mon.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as SystemSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import de.cubicmeta.mon.R

/**
 * Whether an access is granted right now, how to ask for it, and how to take it back. An app
 * cannot drop a granted access itself, so [revoke] opens the system page where the user does.
 */
class AccessState(val granted: Boolean, val revoke: () -> Unit = {}, val request: () -> Unit)

/**
 * A special access (Usage Access, …) that only the system settings can grant: [check] runs on
 * every resume, so coming back from the settings screen updates the UI, and [request] opens
 * the settings page from [intent].
 */
@Composable
fun rememberSpecialAccess(check: () -> Boolean, intent: () -> Intent): AccessState {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(check()) }
    LifecycleResumeEffect(Unit) {
        granted = check()
        onPauseOrDispose { }
    }
    val open = { runCatching { context.startActivity(intent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }; Unit }
    return AccessState(granted, revoke = open, request = open)
}

/** A runtime permission with its dialog; [check] is re-run on resume (the dialog may be bypassed). */
@Composable
fun rememberRuntimePermission(permission: String, onResult: (Boolean) -> Unit = {}, check: () -> Boolean): AccessState {
    val context = LocalContext.current
    var granted by rememberSaveable { mutableStateOf(check()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        onResult(it)
    }
    LifecycleResumeEffect(Unit) {
        granted = check()
        onPauseOrDispose { }
    }
    return AccessState(granted, revoke = { openAppDetails(context) }) { launcher.launch(permission) }
}

/**
 * Several runtime permissions that one dialog asks for together; [check] decides whether the
 * outcome is enough and is re-run on resume.
 */
@Composable
fun rememberRuntimePermissions(permissions: Array<String>, check: () -> Boolean): AccessState {
    val context = LocalContext.current
    var granted by rememberSaveable { mutableStateOf(check()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted = check() }
    LifecycleResumeEffect(Unit) {
        granted = check()
        onPauseOrDispose { }
    }
    return AccessState(granted, revoke = { openAppDetails(context) }) { launcher.launch(permissions) }
}

/** The app's page in the system settings, where runtime permissions are switched off. */
private fun openAppDetails(context: Context) {
    runCatching {
        context.startActivity(
            Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

/** What a [PermissionCard] row offers: a button that asks, or a switch that opts in. */
sealed interface AccessAction {
    class Button(val label: String, val onClick: () -> Unit) : AccessAction
    class Toggle(val checked: Boolean, val onChange: (Boolean) -> Unit) : AccessAction
}

/**
 * One optional thing: its name, why it is needed, whether it is already there, and the action.
 * A satisfied row with [revoke] offers to take the access back where satisfied rows are shown.
 */
data class AccessRow(
    val title: String,
    val explanation: String,
    val satisfied: Boolean,
    val action: AccessAction,
    val revoke: (() -> Unit)? = null,
)

/**
 * The card at the end of a detail page and in the settings: every access the page's indicators
 * need, each with a one-line explanation and its button or switch. Satisfied rows are hidden
 * unless [showSatisfied]; with nothing to show, the card says so.
 */
@Composable
fun PermissionCard(rows: List<AccessRow>, showSatisfied: Boolean = false, showTitle: Boolean = true) {
    val visible = if (showSatisfied) rows else rows.filter { !it.satisfied }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (showTitle) Text(stringResource(R.string.permissions_title), style = MaterialTheme.typography.labelLarge)
            if (visible.isEmpty()) {
                Text(
                    stringResource(if (rows.isEmpty()) R.string.permissions_none else R.string.permissions_all_granted),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            visible.forEach { row ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(row.title, style = MaterialTheme.typography.titleSmall)
                        Text(
                            row.explanation,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    when (val action = row.action) {
                        is AccessAction.Button ->
                            // Granting is the likely action, so it gets the prominent button;
                            // revoking is a quiet text button, not a bordered red one.
                            if (row.satisfied && row.revoke != null) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(stringResource(R.string.permission_granted), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                    TextButton(
                                        onClick = row.revoke,
                                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                    ) { Text(stringResource(R.string.permission_revoke)) }
                                }
                            } else if (row.satisfied) {
                                Text(stringResource(R.string.permission_granted), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            } else {
                                FilledTonalButton(onClick = action.onClick) { Text(action.label) }
                            }
                        is AccessAction.Toggle -> Switch(checked = action.checked, onCheckedChange = action.onChange)
                    }
                }
            }
        }
    }
}

/**
 * Asks for the notification permission once (unless [askOnStart] is false, e.g. right after the
 * setup assistant asked) and reports whether the "notifications are off" card should be shown.
 *
 * This must be called from a stable scope, not from per-page content that is remounted: the
 * launcher and the "answered" flag have to survive page changes, otherwise the request fires
 * twice and the card flashes behind the system dialog. The "requested" flag survives a
 * recreation (rotation, theme change) too: asking again after a denial would show the dialog a
 * second time, and a second denial blocks the permission for good.
 */
@Composable
fun rememberNotificationCardVisible(askOnStart: Boolean): Boolean {
    val context = LocalContext.current
    var answered by rememberSaveable { mutableStateOf(!askOnStart) }
    var requested by rememberSaveable { mutableStateOf(false) }
    val access = rememberRuntimePermission(
        Manifest.permission.POST_NOTIFICATIONS,
        onResult = { answered = true },
    ) {
        NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
    LaunchedEffect(Unit) {
        when {
            requested -> Unit
            askOnStart && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !access.granted -> {
                requested = true
                access.request()
            }
            else -> answered = true
        }
    }
    return !access.granted && answered
}

/** The card shown on the overview while notifications are off; links to the system settings. */
@Composable
fun NotificationOffCard() {
    val context = LocalContext.current
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.notifications_denied))
            TextButton(
                onClick = {
                    context.startActivity(
                        Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName),
                    )
                },
                modifier = Modifier.align(Alignment.End),
            ) { Text(stringResource(R.string.open_settings)) }
        }
    }
}
