package de.cubicmeta.mon.history

import de.cubicmeta.mon.sampling.SeriesSample
import kotlin.math.abs

/**
 * Adds series samples to every tier from the series' finest one up and keeps the increments
 * that are not persisted yet. Spanning values contribute to each bucket with the time they
 * cover, so coarse averages are time-weighted; point values add one count to the bucket that
 * contains their timestamp. Not thread-safe.
 */
class SeriesAggregator(private val zoneOffsetOf: (Long) -> Long) {
    private val pending = HashMap<Triple<SeriesId, Tier, Long>, SeriesBucket>()

    fun add(sample: SeriesSample) {
        for (value in sample.values) {
            val series = value.series
            // Garbage from a source (or a Long overflow waiting to happen) stays out.
            if (abs(value.value) > series.maxPlausible) continue
            if (value.point) {
                for (tier in series.tiers) {
                    val start = tier.bucketStart(sample.timeMs, zoneOffsetOf(sample.timeMs))
                    addPiece(series, tier, start, value.value, 1)
                }
            } else {
                forEachPiece(sample.timeMs - sample.elapsedMs, sample.timeMs, zoneOffsetOf, series.tiers) { tier, start, pieceMs ->
                    addPiece(series, tier, start, value.value, pieceMs)
                }
            }
        }
    }

    private fun addPiece(series: SeriesId, tier: Tier, bucketStart: Long, value: Long, weight: Long) {
        val piece = SeriesBucket(series, tier, bucketStart, value * weight, weight, value, value)
        val key = Triple(series, tier, bucketStart)
        pending[key] = pending[key]?.plus(piece) ?: piece
    }

    /** Increments since the last [clear], for persisting and for showing live data. */
    fun pending(): List<SeriesBucket> = pending.values.toList()

    fun clear() = pending.clear()
}
