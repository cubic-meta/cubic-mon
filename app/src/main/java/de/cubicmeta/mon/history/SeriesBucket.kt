package de.cubicmeta.mon.history

/**
 * One bucket of one series: the time-weighted sum of the value, the covered time, and the
 * extremes. [avg] is exact for the covered time; for point samples (weight 1 per sample)
 * [weightMs] is the sample count instead.
 */
data class SeriesBucket(
    val series: SeriesId,
    val tier: Tier,
    val startMs: Long,
    val weightedValueMs: Long,
    val weightMs: Long,
    val min: Long,
    val max: Long,
) {
    val avg: Long get() = if (weightMs > 0) weightedValueMs / weightMs else 0

    operator fun plus(other: SeriesBucket): SeriesBucket = copy(
        weightedValueMs = weightedValueMs + other.weightedValueMs,
        weightMs = weightMs + other.weightMs,
        min = minOf(min, other.min),
        max = maxOf(max, other.max),
    )
}
