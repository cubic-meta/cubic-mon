package de.cubicmeta.mon.budget

import de.cubicmeta.mon.Budgets
import de.cubicmeta.mon.history.Bucket
import de.cubicmeta.mon.history.Tier
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class BudgetEvaluatorTest {
    private val utc: ZoneId = ZoneOffset.UTC
    private val berlin: ZoneId = ZoneId.of("Europe/Berlin")

    private fun at(date: String, time: String = "12:00", zone: ZoneId = utc): Long =
        LocalDateTime.parse("${date}T$time").atZone(zone).toInstant().toEpochMilli()

    private fun day(date: String, zone: ZoneId = utc): Long = LocalDate.parse(date).atStartOfDay(zone).toInstant().toEpochMilli()

    @Test
    fun `the billing period starts on the most recent billing day`() {
        assertEquals(day("2026-10-15"), BudgetEvaluator.billingPeriodStart(at("2026-11-10"), 15, utc))
        assertEquals(day("2026-11-15"), BudgetEvaluator.billingPeriodStart(at("2026-11-20"), 15, utc))
        assertEquals(day("2026-11-15"), BudgetEvaluator.billingPeriodStart(at("2026-11-15", "00:00"), 15, utc))
        assertEquals(day("2026-12-15"), BudgetEvaluator.billingPeriodEnd(at("2026-11-20"), 15, utc))
    }

    @Test
    fun `the period crosses the year and the billing day is clamped to 28`() {
        assertEquals(day("2025-12-15"), BudgetEvaluator.billingPeriodStart(at("2026-01-05"), 15, utc))
        assertEquals(day("2026-01-28"), BudgetEvaluator.billingPeriodStart(at("2026-02-10"), 31, utc))
        assertEquals(day("2026-02-28"), BudgetEvaluator.billingPeriodEnd(at("2026-02-10"), 31, utc))
    }

    @Test
    fun `periods follow the zone's midnight`() {
        assertEquals(day("2026-11-07", berlin), BudgetEvaluator.dayStart(at("2026-11-07", "00:30", berlin), berlin))
        assertEquals(day("2026-11-01", berlin), BudgetEvaluator.billingPeriodStart(at("2026-11-07", "00:30", berlin), 1, berlin))
    }

    @Test
    fun `use is summed per scope over the day buckets of each period`() {
        val buckets = listOf(
            Bucket(Tier.DAY, day("2026-10-14"), rxMobile = 999, rxOther = 999), // before the period
            Bucket(Tier.DAY, day("2026-10-20"), rxMobile = 100, txMobile = 50, rxOther = 1_000),
            Bucket(Tier.DAY, day("2026-11-10"), rxMobile = 10, rxOther = 2_000, txOther = 500), // today
        )
        val budgets = Budgets(mobileMonthlyBytes = 1_000, mobileDailyBytes = 20, wifiMonthlyBytes = 10_000, billingDay = 15)
        val statuses = BudgetEvaluator.evaluate(buckets, at("2026-11-10"), budgets, utc)
        assertEquals(3, statuses.size)
        val mobileMonth = statuses.single { it.scope == BudgetScope.MOBILE && it.period == BudgetPeriod.MONTH }
        assertEquals(160, mobileMonth.usedBytes)
        assertEquals(16, mobileMonth.percent)
        assertEquals(day("2026-10-15"), mobileMonth.periodStartMs)
        val mobileDay = statuses.single { it.scope == BudgetScope.MOBILE && it.period == BudgetPeriod.DAY }
        assertEquals(10, mobileDay.usedBytes)
        assertEquals(50, mobileDay.percent)
        val wifiMonth = statuses.single { it.scope == BudgetScope.WIFI }
        assertEquals(3_500, wifiMonth.usedBytes)
    }

    @Test
    fun `no budgets means no statuses`() {
        assertEquals(emptyList<BudgetStatus>(), BudgetEvaluator.evaluate(emptyList(), at("2026-11-10"), Budgets(), utc))
    }

    @Test
    fun `thresholds are crossed once per period`() {
        val status = BudgetStatus(BudgetScope.MOBILE, BudgetPeriod.MONTH, 1_000, 2_000, usedBytes = 85, limitBytes = 100)
        assertEquals(listOf(80), BudgetEvaluator.thresholdsCrossed(status, emptySet()))
        assertEquals(emptyList<Int>(), BudgetEvaluator.thresholdsCrossed(status, setOf(BudgetEvaluator.warnKey(status, 80))))
        val over = status.copy(usedBytes = 120)
        assertEquals(listOf(80, 100), BudgetEvaluator.thresholdsCrossed(over, emptySet()))
        // A new period has a new key, so the warnings re-arm.
        val next = over.copy(periodStartMs = 2_000, periodEndMs = 3_000, usedBytes = 90)
        assertEquals(listOf(80), BudgetEvaluator.thresholdsCrossed(next, setOf(BudgetEvaluator.warnKey(over, 80))))
    }
}
