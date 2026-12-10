package de.cubicmeta.mon.sampling

import android.net.TrafficStats

/** Cumulative byte counters since boot. A negative value means the counter is unsupported. */
data class TrafficSnapshot(
    val totalRx: Long,
    val totalTx: Long,
    val mobileRx: Long,
    val mobileTx: Long,
)

fun interface TrafficSource {
    fun snapshot(): TrafficSnapshot
}

/** Device-wide counters. Needs no permission; wraps [TrafficStats]. */
class TrafficStatsSource : TrafficSource {
    override fun snapshot() = TrafficSnapshot(
        totalRx = TrafficStats.getTotalRxBytes(),
        totalTx = TrafficStats.getTotalTxBytes(),
        mobileRx = TrafficStats.getMobileRxBytes(),
        mobileTx = TrafficStats.getMobileTxBytes(),
    )
}
