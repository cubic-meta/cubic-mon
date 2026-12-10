package de.cubicmeta.mon.history

import de.cubicmeta.mon.sampling.Sample

/**
 * Adds samples to all tiers and keeps the increments that are not persisted yet.
 * A sample spanning several buckets (e.g. 30 s ticks while the screen is off) is spread
 * evenly over them, so fine tiers do not show a fake spike. Not thread-safe.
 */
class TierAggregator(private val zoneOffsetOf: (Long) -> Long) {
    private val pending = HashMap<Pair<Tier, Long>, Bucket>()

    fun add(sample: Sample) {
        forEachPiece(sample.timeMs - sample.elapsedMs, sample.timeMs, zoneOffsetOf) { tier, bucketStart, pieceMs ->
            addPiece(tier, bucketStart, sample, pieceMs)
        }
    }

    private fun addPiece(tier: Tier, bucketStart: Long, sample: Sample, pieceMs: Long) {
        val share = { bytes: Long -> bytes * pieceMs / sample.elapsedMs }
        val piece = Bucket(
            tier = tier,
            startMs = bucketStart,
            rxMobile = share(sample.rxMobile),
            txMobile = share(sample.txMobile),
            rxOther = share(sample.rxOther),
            txOther = share(sample.txOther),
            peakRxBps = sample.rxBps,
            peakTxBps = sample.txBps,
        )
        val key = tier to bucketStart
        pending[key] = pending[key]?.plus(piece) ?: piece
    }

    /** Increments since the last [clear], for persisting and for showing live data. */
    fun pending(): List<Bucket> = pending.values.toList()

    fun clear() = pending.clear()
}
