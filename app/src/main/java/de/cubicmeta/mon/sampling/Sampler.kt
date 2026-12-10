package de.cubicmeta.mon.sampling

/**
 * Bytes transferred between two snapshots. "Other" is everything that is not mobile,
 * which in practice is Wi-Fi or Ethernet.
 */
data class Sample(
    val timeMs: Long,
    val elapsedMs: Long,
    val rxMobile: Long,
    val txMobile: Long,
    val rxOther: Long,
    val txOther: Long,
) {
    val rx get() = rxMobile + rxOther
    val tx get() = txMobile + txOther
    val rxBps get() = if (elapsedMs > 0) rx * 1000 / elapsedMs else 0
    val txBps get() = if (elapsedMs > 0) tx * 1000 / elapsedMs else 0
}

/**
 * Turns cumulative counters into per-interval deltas. Intervals are measured with the
 * monotonic [elapsedClock] so wall clock changes do not produce bogus rates. Not thread-safe.
 *
 * Recent Android versions cache [android.net.TrafficStats] results for about a second, so
 * a read can return the same counters as the previous one even while data is flowing. An
 * unchanged reading right after an interval with traffic is therefore held back once; the
 * next reading then covers both intervals, which spreads the bytes over the real duration.
 */
class Sampler(
    private val source: TrafficSource,
    private val wallClock: () -> Long,
    private val elapsedClock: () -> Long,
) {
    private var last: TrafficSnapshot? = null
    private var lastElapsedMs = 0L
    private var lastHadTraffic = false
    private var holding = false

    /**
     * Returns the traffic since the previous returned sample, or null when there is nothing to
     * report yet: on the first call (baseline only) and when a reading looks stale.
     */
    fun sample(): Sample? {
        val nowElapsed = elapsedClock()
        val snapshot = source.snapshot()
        val previous = last
        val elapsed = nowElapsed - lastElapsedMs
        if (previous == null || elapsed <= 0) {
            last = snapshot
            lastElapsedMs = nowElapsed
            return null
        }
        if (snapshot == previous && lastHadTraffic && !holding) {
            holding = true
            return null
        }
        holding = false
        last = snapshot
        lastElapsedMs = nowElapsed

        val rx = delta(previous.totalRx, snapshot.totalRx)
        val tx = delta(previous.totalTx, snapshot.totalTx)
        // Mobile can never exceed the total; clamp in case the counters disagree.
        val rxMobile = delta(previous.mobileRx, snapshot.mobileRx).coerceAtMost(rx)
        val txMobile = delta(previous.mobileTx, snapshot.mobileTx).coerceAtMost(tx)
        lastHadTraffic = rx + tx > 0
        return Sample(wallClock(), elapsed, rxMobile, txMobile, rx - rxMobile, tx - txMobile)
    }

    /** Resets the baseline, e.g. after a long pause where the delta would be meaningless. */
    fun reset() {
        last = null
    }

    private fun delta(before: Long, after: Long): Long =
        if (before < 0 || after < 0) 0 else (after - before).coerceAtLeast(0)
}
