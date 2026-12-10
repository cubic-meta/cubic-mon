package de.cubicmeta.mon.history

import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.history.db.IndicatorOffDao
import de.cubicmeta.mon.history.db.IndicatorOffPeriod
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** A time span in which an indicator was off; [endMs] is null while it still is. */
data class OffPeriod(val startMs: Long, val endMs: Long?)

/**
 * Records when indicators are switched off and on again, so the charts can grey out the time in
 * which an indicator did not measure.
 */
class IndicatorOffRepository(private val dao: IndicatorOffDao, private val clock: () -> Long) {
    private var last: Set<Indicator>? = null

    /**
     * Follows the switches. The first call of a process only reconciles: periods of indicators
     * that are on are closed, and an indicator that the user switched off (one that is on by
     * default) gets a period from now if it has none. An opt-in indicator that is off then was
     * most likely never on, so it gets no grey band. Later calls open and close periods for the
     * switches that changed.
     */
    suspend fun sync(enabled: Set<Indicator>) {
        val now = clock()
        val previous = last
        last = enabled
        val open = dao.open().mapTo(HashSet()) { it.indicator }
        for (indicator in Indicator.entries) {
            val on = indicator in enabled
            val wasOn = previous?.let { indicator in it }
            when {
                on && indicator.name in open -> dao.close(indicator.name, now)
                on -> Unit
                indicator.name in open -> Unit
                wasOn == true || (wasOn == null && indicator.defaultEnabled) ->
                    dao.insert(IndicatorOffPeriod(indicator.name, now, null))
            }
        }
    }

    /** The off periods of every indicator that reach into the time from [fromMs] on. */
    fun observe(fromMs: Long): Flow<Map<Indicator, List<OffPeriod>>> = dao.observeFrom(fromMs).map { rows ->
        rows.mapNotNull { row -> Indicator.fromStoredName(row.indicator)?.let { it to OffPeriod(row.startMs, row.endMs) } }
            .groupBy({ it.first }, { it.second })
    }
}
