package de.cubicmeta.mon.sampling

import de.cubicmeta.mon.history.SeriesId

/**
 * One value of one series. A spanning value (the default) held for the whole sample interval,
 * e.g. a battery level; a [point] value happened once at the sample time, e.g. a latency
 * probe, and is counted with weight 1 so that averages are per-probe statistics.
 */
data class SeriesValue(val series: SeriesId, val value: Long, val point: Boolean = false)

/** The values of all active sources for one tick, covering `[timeMs − elapsedMs, timeMs)`. */
data class SeriesSample(val timeMs: Long, val elapsedMs: Long, val values: List<SeriesValue>)
