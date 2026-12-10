package de.cubicmeta.mon.history

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import de.cubicmeta.mon.history.db.AppDatabase
import de.cubicmeta.mon.sampling.GaugeSample
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class GaugeHistoryRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var repository: GaugeHistoryRepository
    private var now = TimeUnit.DAYS.toMillis(100)

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).build()
        repository = GaugeHistoryRepository(db.gaugeBucketDao(), { now }, { 0 })
    }

    @After
    fun tearDown() = db.close()

    private suspend fun record(memUsedKb: Long) {
        now += 1_000
        repository.record(GaugeSample(now, 1_000, memUsedKb, 1_000))
    }

    @Test
    fun flushAddsToExistingRows() = runTest {
        record(100)
        repository.flush()
        record(300)
        repository.flush()

        val minute = repository.observe(Tier.MINUTE, 0).first().single()
        assertEquals(200, minute.memAvgKb)
        assertEquals(300, minute.memPeakKb)
        assertEquals(2, repository.observe(Tier.SECOND, 0).first().size)
    }

    @Test
    fun observeMergesUnflushedIncrements() = runTest {
        record(100)
        repository.flush()
        record(500)

        assertEquals(300, repository.observe(Tier.HOUR, 0).first().single().memAvgKb)
    }

    @Test
    fun pruneDropsRowsPastRetention() = runTest {
        record(100)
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
