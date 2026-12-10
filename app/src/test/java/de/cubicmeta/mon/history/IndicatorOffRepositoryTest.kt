package de.cubicmeta.mon.history

import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.history.db.IndicatorOffDao
import de.cubicmeta.mon.history.db.IndicatorOffPeriod
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class IndicatorOffRepositoryTest {
    private class FakeDao : IndicatorOffDao {
        val rows = MutableStateFlow<List<IndicatorOffPeriod>>(emptyList())

        override fun observeFrom(fromMs: Long): Flow<List<IndicatorOffPeriod>> =
            rows.map { list -> list.filter { it.endMs == null || it.endMs!! > fromMs }.sortedBy { it.startMs } }

        override suspend fun open(): List<IndicatorOffPeriod> = rows.value.filter { it.endMs == null }

        override suspend fun insert(period: IndicatorOffPeriod) {
            if (rows.value.none { it.indicator == period.indicator && it.startMs == period.startMs }) rows.value += period
        }

        override suspend fun close(indicator: String, endMs: Long) {
            rows.value = rows.value.map { if (it.indicator == indicator && it.endMs == null) it.copy(endMs = endMs) else it }
        }
    }

    private var now = 1_000L
    private val dao = FakeDao()
    private val repo = IndicatorOffRepository(dao) { now }

    @Test
    fun firstSyncOpensPeriodsOnlyForDefaultOnIndicators() = runBlocking {
        repo.sync(Indicator.defaults - Indicator.BATTERY)
        // LATENCY is off by default and was most likely never on, so it gets no period.
        assertEquals(listOf(IndicatorOffPeriod("BATTERY", 1_000, null)), dao.rows.value)
    }

    @Test
    fun switchingOffAndOnRecordsOnePeriod() = runBlocking {
        repo.sync(Indicator.defaults)
        now = 2_000
        repo.sync(Indicator.defaults - Indicator.CPU)
        now = 5_000
        repo.sync(Indicator.defaults)
        assertEquals(listOf(IndicatorOffPeriod("CPU", 2_000, 5_000)), dao.rows.value)
    }

    @Test
    fun anOptInIndicatorSwitchedOffAfterUseGetsAPeriod() = runBlocking {
        repo.sync(Indicator.defaults + Indicator.LATENCY)
        now = 3_000
        repo.sync(Indicator.defaults)
        assertEquals(listOf(IndicatorOffPeriod("LATENCY", 3_000, null)), dao.rows.value)
    }

    @Test
    fun anOpenPeriodFromAnEarlierProcessIsKeptAndClosed() = runBlocking {
        dao.insert(IndicatorOffPeriod("MEMORY", 100, null))
        repo.sync(Indicator.defaults - Indicator.MEMORY)
        assertEquals(listOf(IndicatorOffPeriod("MEMORY", 100, null)), dao.rows.value)
        now = 4_000
        repo.sync(Indicator.defaults)
        assertEquals(listOf(IndicatorOffPeriod("MEMORY", 100, 4_000)), dao.rows.value)
    }

    @Test
    fun observeGroupsByIndicatorAndSkipsUnknownNames() = runBlocking {
        dao.insert(IndicatorOffPeriod("CPU", 10, 20))
        dao.insert(IndicatorOffPeriod("GONE", 10, null))
        dao.insert(IndicatorOffPeriod("CPU", 30, null))
        assertEquals(
            mapOf(Indicator.CPU to listOf(OffPeriod(30, null))),
            repo.observe(fromMs = 25).first(),
        )
    }
}
