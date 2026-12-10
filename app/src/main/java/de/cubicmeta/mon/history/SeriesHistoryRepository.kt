package de.cubicmeta.mon.history

import de.cubicmeta.mon.history.db.SeriesBucketDao
import de.cubicmeta.mon.history.db.toBucket
import de.cubicmeta.mon.history.db.toEntity
import de.cubicmeta.mon.sampling.SeriesSample
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Records series samples into their tiers. Increments are kept in memory and written in
 * batches by [flush]; readers see persisted rows merged with the unflushed increments, so
 * charts are live. Mirrors [GaugeHistoryRepository] for any number of series.
 */
class SeriesHistoryRepository(
    private val dao: SeriesBucketDao,
    private val clock: () -> Long,
    zoneOffsetOf: (Long) -> Long,
) {
    private val mutex = Mutex()
    private val aggregator = SeriesAggregator(zoneOffsetOf)
    private val pending = MutableStateFlow<List<SeriesBucket>>(emptyList())

    suspend fun record(sample: SeriesSample) = mutex.withLock {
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

    /** Buckets of [series] in [tier] starting at or after [fromMs], oldest first per series. */
    fun observe(series: Set<SeriesId>, tier: Tier, fromMs: Long): Flow<Map<SeriesId, List<SeriesBucket>>> =
        combine(dao.observe(series.map { it.id }, tier.id, fromMs), pending) { stored, unflushed ->
            merge(
                stored.mapNotNull { it.toBucket() },
                unflushed.filter { it.series in series && it.tier == tier && it.startMs >= fromMs },
            )
        }

    suspend fun rowCounts(): Map<Tier, Int> = Tier.entries.associateWith { dao.count(it.id) }

    companion object {
        /** Stored rows plus unflushed increments, grouped by series, oldest first, same-slot rows blended. */
        internal fun merge(stored: List<SeriesBucket>, unflushed: List<SeriesBucket>): Map<SeriesId, List<SeriesBucket>> {
            val bySlot = LinkedHashMap<Pair<SeriesId, Long>, SeriesBucket>()
            for (b in stored) bySlot[b.series to b.startMs] = b
            for (b in unflushed) {
                val key = b.series to b.startMs
                bySlot[key] = bySlot[key]?.plus(b) ?: b
            }
            return bySlot.values.groupBy { it.series }.mapValues { (_, list) -> list.sortedBy { it.startMs } }
        }
    }
}
