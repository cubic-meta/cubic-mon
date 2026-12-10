package de.cubicmeta.mon.history

import de.cubicmeta.mon.history.db.GaugeBucketDao
import de.cubicmeta.mon.history.db.toBucket
import de.cubicmeta.mon.history.db.toEntity
import de.cubicmeta.mon.sampling.GaugeSample
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Records gauge samples into all tiers. Increments are kept in memory and written in batches
 * by [flush]; readers see persisted rows merged with the unflushed increments, so charts are
 * live. Mirrors [HistoryRepository] with averages instead of sums — a "today's total CPU" is
 * not a meaningful number, so there is no [today] here.
 */
class GaugeHistoryRepository(
    private val dao: GaugeBucketDao,
    private val clock: () -> Long,
    private val zoneOffsetOf: (Long) -> Long,
) {
    private val mutex = Mutex()
    private val aggregator = GaugeAggregator(zoneOffsetOf)
    private val pending = MutableStateFlow<List<GaugeBucket>>(emptyList())

    suspend fun record(sample: GaugeSample) = mutex.withLock {
        aggregator.add(sample)
        pending.value = aggregator.pending()
    }

    suspend fun flush() = mutex.withLock {
        val buckets = aggregator.pending()
        if (buckets.isEmpty()) return@withLock
        dao.upsertAdd(buckets.map { it.toEntity() })
        aggregator.clear()
        pending.value = emptyList()
    }

    suspend fun prune(nowMs: Long = clock()) {
        for (tier in Tier.entries) {
            val retention = tier.retentionMs ?: continue
            dao.deleteOlderThan(tier.id, nowMs - retention)
        }
    }

    /** Buckets of [tier] starting at or after [fromMs], oldest first. */
    fun observe(tier: Tier, fromMs: Long): Flow<List<GaugeBucket>> =
        combine(dao.observe(tier.id, fromMs), pending) { stored, unflushed ->
            merge(
                stored.map { it.toBucket() },
                unflushed.filter { it.tier == tier && it.startMs >= fromMs },
            )
        }

    suspend fun rowCounts(): Map<Tier, Int> = Tier.entries.associateWith { dao.count(it.id) }

    companion object {
        /** Stored rows plus unflushed increments, oldest first, same-slot rows blended. */
        internal fun merge(stored: List<GaugeBucket>, unflushed: List<GaugeBucket>): List<GaugeBucket> {
            if (unflushed.isEmpty()) return stored
            val byStart = LinkedHashMap<Long, GaugeBucket>()
            for (b in stored) byStart[b.startMs] = b
            for (b in unflushed) byStart[b.startMs] = byStart[b.startMs]?.plus(b) ?: b
            return byStart.values.sortedBy { it.startMs }
        }
    }
}
