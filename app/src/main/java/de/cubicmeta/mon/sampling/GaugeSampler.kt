package de.cubicmeta.mon.sampling

import de.cubicmeta.mon.MemoryView

/**
 * One gauge measurement: the used kilobytes at [timeMs], attributed to the [elapsedMs] since the
 * previous reading so that a coarse bucket averages its samples by time, not by count. Memory is
 * kilobytes, so Room stores integers, like the byte counters of [Sample].
 *
 * [memUsedKb] is the kernel's figure, MemTotal − MemAvailable. [androidUsedKb] is what Android
 * calls used: everything except free pages, the file cache and mapped files — the figure
 * `ActivityManager.MemoryInfo` is built on. [split] breaks the used memory down and is null
 * when the source only knows the totals.
 */
data class GaugeSample(
    val timeMs: Long,
    val elapsedMs: Long,
    val memUsedKb: Long,
    val memTotalKb: Long,
    val split: MemorySplit? = null,
) {
    val memPermille: Long get() = permilleOf(memUsedKb)

    /** Without a split the kernel figure is the best estimate there is. */
    val androidUsedKb: Long
        get() = split?.let { (memTotalKb - it.freeKb - it.cacheKb - it.mappedKb).coerceIn(0, memTotalKb) } ?: memUsedKb

    /** Everything the split does not itemise: GPU and DMA buffers, zram, CMA, … */
    val otherKb: Long get() = split?.let { (memTotalKb - it.accountedKb).coerceAtLeast(0) } ?: 0

    fun usedKb(view: MemoryView): Long = when (view) {
        MemoryView.ANDROID -> androidUsedKb
        MemoryView.KERNEL -> memUsedKb
    }

    fun permille(view: MemoryView): Long = permilleOf(usedKb(view))

    private fun permilleOf(usedKb: Long): Long = if (memTotalKb > 0) usedKb * 1000 / memTotalKb else 0
}

/**
 * Reads the memory levels. Intervals use the monotonic [elapsedClock] so wall clock changes do not
 * matter. Not thread-safe.
 */
class GaugeSampler(
    private val source: GaugeSource,
    private val wallClock: () -> Long,
    private val elapsedClock: () -> Long,
) {
    private var lastElapsedMs: Long? = null

    /** The latest snapshot, for the live values the history does not keep (swap). */
    var lastSnapshot: GaugeSnapshot? = null
        private set

    /** The current reading, or null when the source yields no usable numbers. */
    fun sample(): GaugeSample? {
        val nowElapsed = elapsedClock()
        val previous = lastElapsedMs
        lastElapsedMs = nowElapsed

        val snapshot = source.snapshot()
        if (snapshot.memTotalKb <= 0 || snapshot.memAvailableKb < 0) return null
        lastSnapshot = snapshot

        val elapsed = (previous?.let { nowElapsed - it } ?: 0L).coerceAtLeast(0)
        return GaugeSample(
            timeMs = wallClock(),
            elapsedMs = elapsed,
            memUsedKb = (snapshot.memTotalKb - snapshot.memAvailableKb).coerceAtLeast(0),
            memTotalKb = snapshot.memTotalKb,
            split = snapshot.split,
        )
    }

    /** Drops the interval baseline, e.g. when the indicator is switched off and on again. */
    fun reset() {
        lastElapsedMs = null
    }
}
