package de.cubicmeta.mon.history

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import de.cubicmeta.mon.history.db.AppDatabase
import de.cubicmeta.mon.sampling.SeriesSample
import de.cubicmeta.mon.sampling.SeriesValue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class SeriesHistoryRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var repository: SeriesHistoryRepository
    private var now = TimeUnit.DAYS.toMillis(100)

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).build()
        repository = SeriesHistoryRepository(db.seriesBucketDao(), { now }, { 0 })
    }

    @After
    fun tearDown() = db.close()

    private suspend fun record(vararg values: SeriesValue) {
        now += 1_000
        repository.record(SeriesSample(now, 1_000, values.toList()))
    }

    private suspend fun observe(series: SeriesId, tier: Tier) =
        repository.observe(setOf(series), tier, 0).first()[series] ?: emptyList()

    @Test
    fun flushAddsToExistingRowsKeepingTheExtremes() = runTest {
        record(SeriesValue(SeriesId.BATTERY_LEVEL, 80), SeriesValue(SeriesId.WIFI_RSSI_DBM, -60))
        repository.flush()
        record(SeriesValue(SeriesId.BATTERY_LEVEL, 60), SeriesValue(SeriesId.WIFI_RSSI_DBM, -80))
        repository.flush()

        val minute = observe(SeriesId.BATTERY_LEVEL, Tier.MINUTE).single()
        assertEquals(70, minute.avg)
        assertEquals(60, minute.min)
        assertEquals(80, minute.max)
        val rssi = observe(SeriesId.WIFI_RSSI_DBM, Tier.MINUTE).single()
        assertEquals(-70, rssi.avg)
        assertEquals(-80, rssi.min)
        // Both one-second samples fall into the same 10 s bucket, which covers 2 s of data.
        assertEquals(2_000, observe(SeriesId.BATTERY_LEVEL, Tier.TEN_SECONDS).single().weightMs)
    }

    @Test
    fun observeMergesUnflushedIncrementsAndOnlyTheRequestedSeries() = runTest {
        record(SeriesValue(SeriesId.BATTERY_LEVEL, 100), SeriesValue(SeriesId.CPU_FREQ_PERMILLE, 500))
        repository.flush()
        record(SeriesValue(SeriesId.BATTERY_LEVEL, 50))

        val hour = repository.observe(setOf(SeriesId.BATTERY_LEVEL), Tier.HOUR, 0).first()
        assertEquals(setOf(SeriesId.BATTERY_LEVEL), hour.keys)
        assertEquals(75, hour.getValue(SeriesId.BATTERY_LEVEL).single().avg)
    }

    @Test
    fun pruneDropsRowsPastRetentionPerTier() = runTest {
        record(SeriesValue(SeriesId.CPU_FREQ_PERMILLE, 500))
        repository.flush()
        now += TimeUnit.MINUTES.toMillis(40)
        repository.prune()

        val counts = repository.rowCounts()
        assertEquals(0, counts[Tier.SECOND])
        assertEquals(0, counts[Tier.TEN_SECONDS])
        assertEquals(1, counts[Tier.MINUTE])
        assertEquals(1, counts[Tier.DAY])
    }
}
