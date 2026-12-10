package de.cubicmeta.mon.history

import de.cubicmeta.mon.MemoryView
import de.cubicmeta.mon.sampling.MemorySplit

/**
 * Gauge values within one bucket of a tier. Averages are time-weighted (value * ms summed),
 * peaks are the highest single reading. Sums would be meaningless for a percentage, which is
 * why this is a separate type from [Bucket].
 *
 * The `mem*` fields are the kernel's used figure and exist since the first gauge version. The
 * split fields came later and have their own weight, [splitWeightMs]: a bucket written before
 * them, or fed by a source without a split, has none and reports [hasSplit] false.
 */
data class GaugeBucket(
    val tier: Tier,
    val startMs: Long,
    val memWeightedKbMs: Long = 0,
    val memWeightMs: Long = 0,
    val memPeakKb: Long = 0,
    val splitWeightMs: Long = 0,
    val totalKbMs: Long = 0,
    val freeKbMs: Long = 0,
    val cacheKbMs: Long = 0,
    val mappedKbMs: Long = 0,
    val anonKbMs: Long = 0,
    val kernelKbMs: Long = 0,
    val androidPeakKb: Long = 0,
) {
    val memAvgKb get() = if (memWeightMs > 0) memWeightedKbMs / memWeightMs else 0

    val hasSplit get() = splitWeightMs > 0

    /** Time-weighted average of the split; null without one. */
    val splitAvg: MemorySplit?
        get() = if (!hasSplit) null else MemorySplit(
            freeKb = freeKbMs / splitWeightMs,
            cacheKb = cacheKbMs / splitWeightMs,
            mappedKb = mappedKbMs / splitWeightMs,
            anonKb = anonKbMs / splitWeightMs,
            kernelKb = kernelKbMs / splitWeightMs,
        )

    val totalAvgKb get() = if (hasSplit) totalKbMs / splitWeightMs else 0

    /** The remainder of the split; see [de.cubicmeta.mon.sampling.GaugeSample.otherKb]. */
    val otherAvgKb get() = splitAvg?.let { (totalAvgKb - it.accountedKb).coerceAtLeast(0) } ?: 0

    /** The Android figure is linear in the split, so its average follows from the averages. */
    val androidAvgKb: Long
        get() = splitAvg?.let { (totalAvgKb - it.freeKb - it.cacheKb - it.mappedKb).coerceAtLeast(0) } ?: memAvgKb

    fun avgKb(view: MemoryView): Long = when (view) {
        MemoryView.ANDROID -> androidAvgKb
        MemoryView.KERNEL -> memAvgKb
    }

    /** Rows written before the split have no Android peak; the kernel peak is the best estimate. */
    fun peakKb(view: MemoryView): Long = when (view) {
        MemoryView.ANDROID -> if (hasSplit) androidPeakKb else memPeakKb
        MemoryView.KERNEL -> memPeakKb
    }

    /** Adds the weights and keeps the higher peaks. Both buckets must cover the same slot. */
    operator fun plus(other: GaugeBucket): GaugeBucket = copy(
        memWeightedKbMs = memWeightedKbMs + other.memWeightedKbMs,
        memWeightMs = memWeightMs + other.memWeightMs,
        memPeakKb = maxOf(memPeakKb, other.memPeakKb),
        splitWeightMs = splitWeightMs + other.splitWeightMs,
        totalKbMs = totalKbMs + other.totalKbMs,
        freeKbMs = freeKbMs + other.freeKbMs,
        cacheKbMs = cacheKbMs + other.cacheKbMs,
        mappedKbMs = mappedKbMs + other.mappedKbMs,
        anonKbMs = anonKbMs + other.anonKbMs,
        kernelKbMs = kernelKbMs + other.kernelKbMs,
        androidPeakKb = maxOf(androidPeakKb, other.androidPeakKb),
    )
}
