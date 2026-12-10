package de.cubicmeta.mon.history

import de.cubicmeta.mon.history.db.BucketDao
import de.cubicmeta.mon.history.db.toBucket
import de.cubicmeta.mon.history.db.toEntity
import de.cubicmeta.mon.sampling.Sample
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Records samples into all tiers. Increments are kept in memory and written in batches by
 * [flush]; readers see persisted rows merged with the unflushed increments, so charts are live.
 */
class HistoryRepository(
    private val dao: BucketDao,
    private val clock: () -> Long,
    private val zoneOffsetOf: (Long) -> Long,
) {
    private val mutex = Mutex()
    private val aggregator = TierAggregator(zoneOffsetOf)
    private val pending = MutableStateFlow<List<Bucket>>(emptyList())

    suspend fun record(sample: Sample) = mutex.withLock {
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
    fun observe(tier: Tier, fromMs: Long): Flow<List<Bucket>> =
        combine(dao.observe(tier.id, fromMs), pending) { stored, unflushed ->
            merge(stored.map { it.toBucket() }, unflushed.filter { it.tier == tier && it.startMs >= fromMs })
        }

    /** Traffic since local midnight, including unflushed increments. */
    suspend fun today(nowMs: Long = clock()): Bucket {
        val start = Tier.DAY.bucketStart(nowMs, zoneOffsetOf(nowMs))
        val stored = dao.get(Tier.DAY.id, start)?.toBucket() ?: Bucket(Tier.DAY, start)
        return pending.value
            .filter { it.tier == Tier.DAY && it.startMs == start }
            .fold(stored) { acc, b -> acc + b }
    }

    /** The day buckets from [fromMs] on, including unflushed increments; for the budgets. */
    suspend fun days(fromMs: Long): List<Bucket> = merge(
        dao.getFrom(Tier.DAY.id, fromMs).map { it.toBucket() },
        pending.value.filter { it.tier == Tier.DAY && it.startMs >= fromMs },
    )

    suspend fun rowCounts(): Map<Tier, Int> = Tier.entries.associateWith { dao.count(it.id) }

    companion object {
        internal fun merge(stored: List<Bucket>, unflushed: List<Bucket>): List<Bucket> {
            if (unflushed.isEmpty()) return stored
            val byStart = LinkedHashMap<Long, Bucket>()
            for (b in stored) byStart[b.startMs] = b
            for (b in unflushed) byStart[b.startMs] = byStart[b.startMs]?.plus(b) ?: b
            return byStart.values.sortedBy { it.startMs }
        }
    }
}
