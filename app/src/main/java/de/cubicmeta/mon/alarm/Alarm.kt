package de.cubicmeta.mon.alarm

/**
 * One alarm: fires when [metric] stays below [lower] or above [upper] for [minDurationMs].
 * [repeatEveryMs] null means one notification per crossing; otherwise it repeats while the value
 * stays outside. [firing] and [lastNotifiedMs] are the persisted part of the evaluation, so a
 * service restart neither repeats nor forgets a notification.
 */
data class Alarm(
    val id: Long = 0,
    val metric: AlarmMetric,
    val lower: Long? = null,
    val upper: Long? = null,
    val minDurationMs: Long = DEFAULT_DURATION_MS,
    val repeatEveryMs: Long? = null,
    val enabled: Boolean = true,
    val firing: Boolean = false,
    val lastNotifiedMs: Long? = null,
) {
    /** At least one limit, and a range that is not empty. */
    val isValid: Boolean
        get() = (lower != null || upper != null) && (lower == null || upper == null || lower < upper) && minDurationMs >= 0

    fun isBelow(value: Long): Boolean = lower != null && value < lower

    fun isAbove(value: Long): Boolean = upper != null && value > upper

    fun isOutside(value: Long): Boolean = isBelow(value) || isAbove(value)

    /** What the user configured, without the evaluation state; a change here starts afresh. */
    val definition: Alarm get() = copy(firing = false, lastNotifiedMs = null)

    companion object {
        const val DEFAULT_DURATION_MS = 60_000L

        /** A flag alarm that fires while the value is on (or off). */
        fun flagLimits(whenOn: Boolean): Pair<Long?, Long?> =
            if (whenOn) null to AlarmMetric.FLAG_THRESHOLD else AlarmMetric.FLAG_THRESHOLD to null
    }
}
