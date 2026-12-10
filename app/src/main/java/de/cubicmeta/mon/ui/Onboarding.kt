package de.cubicmeta.mon.ui

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** The steps of the setup assistant; at most five, so it stays short. */
enum class OnboardingStep {
    WELCOME,
    INDICATORS,
    EXTRAS,
    STATUS_BAR,
    ALARMS,
}

/**
 * Whether the setup assistant has to be shown. [stored] is the saved decision (null when there is
 * none), [updatedInstall] whether the app was updated rather than freshly installed: an update
 * from a version without the assistant counts as set up, since that user has been using the app.
 */
internal fun needsOnboarding(stored: Boolean?, updatedInstall: Boolean): Boolean =
    stored == false || (stored == null && !updatedInstall)

/**
 * True when the installed package has been updated since it was first installed. A fresh install
 * has both times equal; reinstalling over an existing install (an update, or `adb install -r`)
 * moves only the update time.
 */
internal fun isUpdatedInstall(context: Context): Boolean = runCatching {
    val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0)
    }
    info.firstInstallTime != info.lastUpdateTime
}.getOrDefault(false)
