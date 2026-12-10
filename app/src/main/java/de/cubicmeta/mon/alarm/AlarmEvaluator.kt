package de.cubicmeta.mon.alarm

/**
 * The in-memory evaluation of one alarm. [firing] and [lastNotifiedMs] are mirrored in the
 * database; the timers live only as long as the service.
 */
data class AlarmState(
    val firing: Boolean = false,
    val lastNotifiedMs: Long? = null,
    val outsideSinceMs: Long? = null,
    val insideSinceMs: Long? = null,
    val lastSeenMs: Long? = null,
)

/**
 * Pure alarm logic, one step per tick and alarm.
 *
 * A value has to stay outside the range for the alarm's minimum duration before it fires, so a
 * short spike does not. Once fired, the alarm is re-armed only after the value was back inside
 * for the same duration, which works as a hysteresis without a per-unit margin. A repeating
 * alarm notifies again every [Alarm.repeatEveryMs] while it fires.
 */
object AlarmEvaluator {
    /** Without a value for this long (indicator off, throttled source asleep) the timers restart. */
    const val STALE_MS = 5 * 60_000L

    data class Step(val state: AlarmState, val notify: Boolean)

    fun step(alarm: Alarm, previous: AlarmState, value: Long?, nowMs: Long): Step {
        if (!alarm.enabled) return Step(AlarmState(), false)
        if (value == null) {
            val lastSeen = previous.lastSeenMs
            val stale = lastSeen == null || nowMs - lastSeen > STALE_MS
            return Step(if (stale) previous.copy(outsideSinceMs = null, insideSinceMs = null) else previous, false)
        }
        var state = previous
        val lastSeen = state.lastSeenMs
        if (lastSeen != null && nowMs - lastSeen > STALE_MS) state = state.copy(outsideSinceMs = null, insideSinceMs = null)
        state = state.copy(lastSeenMs = nowMs)

        if (alarm.isOutside(value)) {
            val since = state.outsideSinceMs ?: nowMs
            state = state.copy(outsideSinceMs = since, insideSinceMs = null)
            if (nowMs - since < alarm.minDurationMs) return Step(state, false)
            val repeat = alarm.repeatEveryMs
            val last = state.lastNotifiedMs
            val due = !state.firing || (repeat != null && (last == null || nowMs - last >= repeat))
            return if (due) Step(state.copy(firing = true, lastNotifiedMs = nowMs), true) else Step(state, false)
        }
        val since = state.insideSinceMs ?: nowMs
        state = state.copy(insideSinceMs = since, outsideSinceMs = null)
        if (state.firing && nowMs - since >= alarm.minDurationMs) state = state.copy(firing = false)
        return Step(state, false)
    }
}
