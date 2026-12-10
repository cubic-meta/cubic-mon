package de.cubicmeta.mon.usage

import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.ConnectivityManager
import android.os.Build
import android.os.Process
import androidx.annotation.StringRes
import de.cubicmeta.mon.R
import de.cubicmeta.mon.budget.BudgetEvaluator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.ZoneId

enum class UsagePeriod(@param:StringRes val label: Int) {
    TODAY(R.string.usage_today),
    THIRTY_DAYS(R.string.usage_30d),
    BILLING_MONTH(R.string.usage_month),
}

enum class UsageTransport(@param:StringRes val label: Int) {
    WIFI(R.string.usage_wifi),
    MOBILE(R.string.usage_mobile),
}

data class AppUsage(val uid: Int, val label: String, val icon: Drawable?, val rxBytes: Long, val txBytes: Long) {
    val totalBytes: Long get() = rxBytes + txBytes
}

sealed interface AppUsageResult {
    data class Loaded(val apps: List<AppUsage>, val fromMs: Long, val toMs: Long) : AppUsageResult
    data object NeedsPermission : AppUsageResult
    data object Unsupported : AppUsageResult
}

/**
 * Per-app traffic from the system's network statistics, which group it into blocks of about
 * two hours; nothing is stored here, the system keeps the history. Mobile traffic needs
 * API 29 (a null subscriber id means "all SIMs" there; before, it needed READ_PHONE_STATE).
 */
class AppUsageRepository(context: Context) {
    private val app = context.applicationContext
    private val packageManager: PackageManager = app.packageManager

    suspend fun topApps(
        period: UsagePeriod,
        transport: UsageTransport,
        billingDay: Int,
        nowMs: Long,
        zone: ZoneId,
        limit: Int = LIMIT,
    ): AppUsageResult = withContext(Dispatchers.IO) {
        val stats = app.getSystemService(NetworkStatsManager::class.java) ?: return@withContext AppUsageResult.Unsupported
        if (transport == UsageTransport.MOBILE && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return@withContext AppUsageResult.Unsupported
        }
        val (from, to) = periodBounds(period, billingDay, nowMs, zone)
        @Suppress("DEPRECATION")
        val type = if (transport == UsageTransport.MOBILE) ConnectivityManager.TYPE_MOBILE else ConnectivityManager.TYPE_WIFI
        val summary = try {
            @Suppress("DEPRECATION")
            stats.querySummary(type, null, from, to)
        } catch (e: SecurityException) {
            return@withContext AppUsageResult.NeedsPermission
        } catch (e: Exception) {
            return@withContext AppUsageResult.Unsupported
        }
        val entries = ArrayList<Triple<Int, Long, Long>>()
        summary.use {
            val bucket = NetworkStats.Bucket()
            while (it.hasNextBucket()) {
                it.getNextBucket(bucket)
                entries += Triple(bucket.uid, bucket.rxBytes, bucket.txBytes)
            }
        }
        val apps = sumByUid(entries.asSequence())
            .map { (uid, bytes) -> AppUsage(uid, label(uid), icon(uid), bytes.first, bytes.second) }
            .sortedByDescending { it.totalBytes }
            .take(limit)
        AppUsageResult.Loaded(apps, from, to)
    }

    private fun label(uid: Int): String = when (uid) {
        NetworkStats.Bucket.UID_TETHERING -> app.getString(R.string.uid_tethering)
        NetworkStats.Bucket.UID_REMOVED -> app.getString(R.string.uid_removed)
        Process.ROOT_UID -> app.getString(R.string.uid_root)
        Process.SYSTEM_UID -> app.getString(R.string.uid_system)
        else -> packageManager.getPackagesForUid(uid)?.firstOrNull()?.let { pkg ->
            runCatching { packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString() }.getOrNull()
        }
            // A shared system uid (mDNS, media, …) has no single package; its AOSP name
            // ("android.uid.mdns") still beats a bare number.
            ?: packageManager.getNameForUid(uid)?.substringBefore(':')?.removePrefix("android.uid.")?.takeIf { it.isNotBlank() && it != uid.toString() }
            ?: app.getString(R.string.uid_unknown, uid)
    }

    private fun icon(uid: Int): Drawable? = packageManager.getPackagesForUid(uid)?.firstOrNull()?.let { pkg ->
        runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull()
    }

    companion object {
        const val LIMIT = 25

        /** Totals per uid; the all-uids summary row is dropped, since it duplicates the rest. */
        internal fun sumByUid(entries: Sequence<Triple<Int, Long, Long>>): Map<Int, Pair<Long, Long>> {
            val out = LinkedHashMap<Int, Pair<Long, Long>>()
            for ((uid, rx, tx) in entries) {
                if (uid == NetworkStats.Bucket.UID_ALL) continue
                val prev = out[uid] ?: (0L to 0L)
                out[uid] = (prev.first + rx) to (prev.second + tx)
            }
            return out.filterValues { it.first + it.second > 0 }
        }

        /** `[from, to)` of a period in the device's zone; "today" and the billing month match the budgets. */
        internal fun periodBounds(period: UsagePeriod, billingDay: Int, nowMs: Long, zone: ZoneId): Pair<Long, Long> = when (period) {
            UsagePeriod.TODAY -> BudgetEvaluator.dayStart(nowMs, zone) to nowMs
            UsagePeriod.THIRTY_DAYS -> (BudgetEvaluator.dayStart(nowMs, zone) - 29 * DAY_MS) to nowMs
            UsagePeriod.BILLING_MONTH -> BudgetEvaluator.billingPeriodStart(nowMs, billingDay, zone) to nowMs
        }

        private const val DAY_MS = 86_400_000L
    }
}
