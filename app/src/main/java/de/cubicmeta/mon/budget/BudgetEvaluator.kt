package de.cubicmeta.mon.budget

import de.cubicmeta.mon.Budgets
import de.cubicmeta.mon.history.Bucket
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class BudgetScope { MOBILE, WIFI }

enum class BudgetPeriod { DAY, MONTH }

/** How much of one budget is used in its current period. */
data class BudgetStatus(
    val scope: BudgetScope,
    val period: BudgetPeriod,
    val periodStartMs: Long,
    val periodEndMs: Long,
    val usedBytes: Long,
    val limitBytes: Long,
) {
    val fraction: Double get() = if (limitBytes > 0) usedBytes.toDouble() / limitBytes else 0.0
    val percent: Int get() = (fraction * 100).toInt()

    /** Identifies the budget and its period; a new period gets a new key, which re-arms the warnings. */
    val periodKey: String get() = "$scope:$period:$periodStartMs"
}

/** Pure budget arithmetic over the DAY tier, in the device's zone. */
object BudgetEvaluator {
    val THRESHOLDS = listOf(80, 100)

    private fun localDate(nowMs: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()

    private fun LocalDate.startMs(zone: ZoneId): Long = atStartOfDay(zone).toInstant().toEpochMilli()

    fun dayStart(nowMs: Long, zone: ZoneId): Long = localDate(nowMs, zone).startMs(zone)

    fun dayEnd(nowMs: Long, zone: ZoneId): Long = localDate(nowMs, zone).plusDays(1).startMs(zone)

    /** Local midnight of the most recent [billingDay] (clamped to 1–28, so every month has it). */
    fun billingPeriodStart(nowMs: Long, billingDay: Int, zone: ZoneId): Long {
        val day = billingDay.coerceIn(1, 28)
        val today = localDate(nowMs, zone)
        val start = if (today.dayOfMonth >= day) today.withDayOfMonth(day) else today.minusMonths(1).withDayOfMonth(day)
        return start.startMs(zone)
    }

    fun billingPeriodEnd(nowMs: Long, billingDay: Int, zone: ZoneId): Long {
        val start = Instant.ofEpochMilli(billingPeriodStart(nowMs, billingDay, zone)).atZone(zone).toLocalDate()
        return start.plusMonths(1).startMs(zone)
    }

    /** One status per configured budget, from the day buckets that fall into its period. */
    fun evaluate(dayBuckets: List<Bucket>, nowMs: Long, budgets: Budgets, zone: ZoneId): List<BudgetStatus> {
        fun used(scope: BudgetScope, fromMs: Long, toMs: Long): Long =
            dayBuckets.filter { it.startMs >= fromMs && it.startMs < toMs }.sumOf {
                when (scope) {
                    BudgetScope.MOBILE -> it.rxMobile + it.txMobile
                    BudgetScope.WIFI -> it.rxOther + it.txOther
                }
            }
        val monthStart = billingPeriodStart(nowMs, budgets.billingDay, zone)
        val monthEnd = billingPeriodEnd(nowMs, budgets.billingDay, zone)
        val dayStart = dayStart(nowMs, zone)
        val dayEnd = dayEnd(nowMs, zone)
        return buildList {
            for (scope in BudgetScope.entries) {
                budgets.limit(scope, BudgetPeriod.MONTH)?.let {
                    add(BudgetStatus(scope, BudgetPeriod.MONTH, monthStart, monthEnd, used(scope, monthStart, monthEnd), it))
                }
                budgets.limit(scope, BudgetPeriod.DAY)?.let {
                    add(BudgetStatus(scope, BudgetPeriod.DAY, dayStart, dayEnd, used(scope, dayStart, dayEnd), it))
                }
            }
        }
    }

    /** The thresholds [status] has reached that were not warned about in this period yet. */
    fun thresholdsCrossed(status: BudgetStatus, warned: Set<String>): List<Int> =
        THRESHOLDS.filter { status.percent >= it && warnKey(status, it) !in warned }

    fun warnKey(status: BudgetStatus, threshold: Int): String = "${status.periodKey}:$threshold"
}
