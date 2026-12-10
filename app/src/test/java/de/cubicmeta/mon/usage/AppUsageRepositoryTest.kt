package de.cubicmeta.mon.usage

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class AppUsageRepositoryTest {
    @Test
    fun `traffic is summed per uid, the all-uids row and idle uids are dropped`() {
        val entries = sequenceOf(
            Triple(10_001, 100L, 10L),
            Triple(-1, 999L, 999L), // UID_ALL
            Triple(10_002, 5L, 0L),
            Triple(10_001, 50L, 20L),
            Triple(10_003, 0L, 0L),
        )
        assertEquals(mapOf(10_001 to (150L to 30L), 10_002 to (5L to 0L)), AppUsageRepository.sumByUid(entries))
    }

    @Test
    fun `periods end now and start at midnight, 29 days back or on the billing day`() {
        val zone = ZoneOffset.UTC
        fun day(d: String) = LocalDate.parse(d).atStartOfDay(zone).toInstant().toEpochMilli()
        val now = day("2026-11-10") + 15 * 3_600_000L
        assertEquals(day("2026-11-10") to now, AppUsageRepository.periodBounds(UsagePeriod.TODAY, 1, now, zone))
        assertEquals(day("2026-10-12") to now, AppUsageRepository.periodBounds(UsagePeriod.THIRTY_DAYS, 1, now, zone))
        assertEquals(day("2026-10-15") to now, AppUsageRepository.periodBounds(UsagePeriod.BILLING_MONTH, 15, now, zone))
    }
}
