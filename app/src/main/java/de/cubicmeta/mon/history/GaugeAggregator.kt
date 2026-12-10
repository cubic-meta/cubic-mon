package de.cubicmeta.mon.history

import de.cubicmeta.mon.sampling.GaugeSample

/**
 * Adds gauge samples to all tiers and keeps the increments that are not persisted yet.
 * A sample spanning several buckets (e.g. 30 s ticks while the screen is off) contributes to
 * each bucket with the time it covers, so the average of a coarse bucket is the time-weighted
 * average of the fine ones. Not thread-safe.
 */
class GaugeAggregator(private val zoneOffsetOf: (Long) -> Long) {
    private val pending = HashMap<Pair<Tier, Long>, GaugeBucket>()

    fun add(sample: GaugeSample) {
        forEachPiece(sample.timeMs - sample.elapsedMs, sample.timeMs, zoneOffsetOf) { tier, bucketStart, pieceMs ->
            addPiece(tier, bucketStart, sample, pieceMs)
        }
    }

    private fun addPiece(tier: Tier, bucketStart: Long, sample: GaugeSample, pieceMs: Long) {
        val split = sample.split
        val piece = GaugeBucket(
            tier = tier,
            startMs = bucketStart,
            memWeightedKbMs = sample.memUsedKb * pieceMs,
            memWeightMs = pieceMs,
            memPeakKb = sample.memUsedKb,
            splitWeightMs = if (split != null) pieceMs else 0,
            totalKbMs = if (split != null) sample.memTotalKb * pieceMs else 0,
            freeKbMs = (split?.freeKb ?: 0) * pieceMs,
            cacheKbMs = (split?.cacheKb ?: 0) * pieceMs,
            mappedKbMs = (split?.mappedKb ?: 0) * pieceMs,
            anonKbMs = (split?.anonKb ?: 0) * pieceMs,
            kernelKbMs = (split?.kernelKb ?: 0) * pieceMs,
            androidPeakKb = if (split != null) sample.androidUsedKb else 0,
        )
        val key = tier to bucketStart
        pending[key] = pending[key]?.plus(piece) ?: piece
    }

    /** Increments since the last [clear], for persisting and for showing live data. */
    fun pending(): List<GaugeBucket> = pending.values.toList()

    fun clear() = pending.clear()
}
