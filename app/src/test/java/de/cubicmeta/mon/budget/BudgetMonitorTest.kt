package de.cubicmeta.mon.budget

import de.cubicmeta.mon.Budgets
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.history.Bucket
import de.cubicmeta.mon.history.Tier
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class BudgetMonitorTest {
    private val zone = ZoneOffset.UTC
    private fun day(date: String) = LocalDate.parse(date).atStartOfDay(zone).toInstant().toEpochMilli()
    private val noon = day("2026-11-10") + 12 * 3_600_000L

    private var buckets = listOf(Bucket(Tier.DAY, day("2026-11-10"), rxMobile = 85))
    private var warned = setOf<String>()
    private val saves = mutableListOf<Set<String>>()
    private val notified = mutableListOf<Pair<BudgetStatus, Int>>()
    private val monitor = BudgetMonitor(
        days = { from -> buckets.filter { it.startMs >= from } },
        warnedKeys = { warned },
        saveWarned = { warned = it; saves += it },
        notify = { s, t -> notified += s to t },
        zone = { zone },
    )
    private val settings = Settings(budgets = Budgets(mobileMonthlyBytes = 100, billingDay = 1))

    @Test
    fun `warns once when a threshold is crossed and remembers it`() = runTest {
        monitor.check(noon, settings)
        monitor.check(noon + 60_000, settings)
        assertEquals(1, notified.size)
        assertEquals(80, notified.single().second)
        assertEquals(1, saves.size)
        assertTrue(warned.single().endsWith(":80"))
    }

    @Test
    fun `only the highest threshold is announced when several are crossed at once`() = runTest {
        buckets = listOf(Bucket(Tier.DAY, day("2026-11-10"), rxMobile = 150))
        monitor.check(noon, settings)
        assertEquals(listOf(100), notified.map { it.second })
        assertEquals(2, warned.size)
    }

    @Test
    fun `a new period re-arms the warning and drops the old keys`() = runTest {
        monitor.check(noon, settings)
        val december = day("2026-12-03") + 12 * 3_600_000L
        buckets = listOf(Bucket(Tier.DAY, day("2026-12-03"), rxMobile = 90))
        monitor.check(december, settings)
        assertEquals(2, notified.size)
        assertEquals(1, warned.size)
        assertTrue(warned.single().contains(day("2026-12-01").toString()))
    }

    @Test
    fun `nothing happens without budgets or below the thresholds`() = runTest {
        monitor.check(noon, Settings())
        buckets = listOf(Bucket(Tier.DAY, day("2026-11-10"), rxMobile = 10))
        monitor.check(noon, settings)
        assertTrue(notified.isEmpty())
        assertTrue(saves.isEmpty())
    }
}
