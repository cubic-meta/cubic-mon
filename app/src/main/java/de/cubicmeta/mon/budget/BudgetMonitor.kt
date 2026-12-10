package de.cubicmeta.mon.budget

import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.history.Bucket
import de.cubicmeta.mon.service.BudgetSink
import java.time.ZoneId

/**
 * Checks the budgets once a minute from the loop and warns once per threshold and period.
 * The warned keys are persisted so a restart does not repeat a warning, and pruned to the
 * current periods so the set cannot grow forever. When several thresholds are crossed at once
 * (the app was off for a while) only the highest is announced.
 */
class BudgetMonitor(
    private val days: suspend (fromMs: Long) -> List<Bucket>,
    private val warnedKeys: suspend () -> Set<String>,
    private val saveWarned: suspend (Set<String>) -> Unit,
    private val notify: (BudgetStatus, Int) -> Unit,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) : BudgetSink {
    override suspend fun check(nowMs: Long, settings: Settings) {
        val budgets = settings.budgets
        if (!budgets.any) return
        val z = zone()
        val from = minOf(BudgetEvaluator.billingPeriodStart(nowMs, budgets.billingDay, z), BudgetEvaluator.dayStart(nowMs, z))
        val statuses = BudgetEvaluator.evaluate(days(from), nowMs, budgets, z)
        val warned = warnedKeys()
        val valid = statuses.flatMapTo(HashSet()) { s -> BudgetEvaluator.THRESHOLDS.map { BudgetEvaluator.warnKey(s, it) } }
        var kept = warned.filterTo(LinkedHashSet()) { it in valid } as Set<String>
        for (status in statuses) {
            val crossed = BudgetEvaluator.thresholdsCrossed(status, kept)
            if (crossed.isEmpty()) continue
            notify(status, crossed.max())
            kept = kept + crossed.map { BudgetEvaluator.warnKey(status, it) }
        }
        if (kept != warned) saveWarned(kept)
    }
}
