package de.cubicmeta.mon.history

/** Traffic within one bucket of a tier. Peaks are the highest per-sample rates seen. */
data class Bucket(
    val tier: Tier,
    val startMs: Long,
    val rxMobile: Long = 0,
    val txMobile: Long = 0,
    val rxOther: Long = 0,
    val txOther: Long = 0,
    val peakRxBps: Long = 0,
    val peakTxBps: Long = 0,
) {
    val rx get() = rxMobile + rxOther
    val tx get() = txMobile + txOther

    /** Sums the bytes and keeps the higher peaks. Both buckets must cover the same slot. */
    operator fun plus(other: Bucket): Bucket = copy(
        rxMobile = rxMobile + other.rxMobile,
        txMobile = txMobile + other.txMobile,
        rxOther = rxOther + other.rxOther,
        txOther = txOther + other.txOther,
        peakRxBps = maxOf(peakRxBps, other.peakRxBps),
        peakTxBps = maxOf(peakTxBps, other.peakTxBps),
    )
}
