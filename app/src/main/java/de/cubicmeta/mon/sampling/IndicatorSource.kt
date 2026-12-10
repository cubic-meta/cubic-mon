package de.cubicmeta.mon.sampling

import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.Settings

/** Whether a source can deliver on this device, as far as the source itself can tell. */
enum class Availability {
    OK,

    /** The API or file is missing or blocked on this device; sticky once seen. */
    UNSUPPORTED,

    /** The user has to grant something first; the UI shows how. */
    NEEDS_PERMISSION,
}

/**
 * One producer of series values, tied to the [Indicator] whose switch controls it. Sources
 * live once per process (the service and the UI share it), so a sticky [Availability] seen by
 * the loop is also what the settings screen shows.
 */
interface IndicatorSource {
    val indicator: Indicator

    fun availability(): Availability

    /** The values for this tick; empty when the source has nothing new (throttled APIs). */
    fun sample(nowMs: Long): List<SeriesValue>

    /** Called when the source stops being sampled, so a stale baseline is dropped. */
    fun reset() {}
}

/** All sources of the app; the one place that knows which indicator has which sources. */
class IndicatorRegistry(val sources: List<IndicatorSource>) {
    /**
     * OK if any source of [indicator] works; a permission problem beats "unsupported". An
     * indicator with no registered source (network, with its own counter pipeline) is OK too.
     */
    fun availability(indicator: Indicator): Availability {
        val states = sources.filter { it.indicator == indicator }.map { it.availability() }
        return when {
            states.isEmpty() || Availability.OK in states -> Availability.OK
            Availability.NEEDS_PERMISSION in states -> Availability.NEEDS_PERMISSION
            else -> Availability.UNSUPPORTED
        }
    }

    /** The sources that are switched on and able to deliver. */
    fun active(settings: Settings): List<IndicatorSource> =
        sources.filter { settings.enabledFor(it.indicator) && it.availability() == Availability.OK }
}

/**
 * Collects one [SeriesSample] per tick from every active source, with one elapsed-time
 * baseline for all of them. A source that throws is skipped for that tick and reported through
 * [onError]; it must never take the tick down with it.
 */
class SeriesSampler(
    private val registry: IndicatorRegistry,
    private val wallClock: () -> Long,
    private val elapsedClock: () -> Long,
    private val onError: (IndicatorSource, Throwable) -> Unit = { _, _ -> },
) {
    private var lastElapsedMs: Long? = null
    private var lastActive: Set<IndicatorSource> = emptySet()

    /** The sample for this tick, or null when no source delivered anything. */
    fun sample(settings: Settings): SeriesSample? {
        val nowElapsed = elapsedClock()
        val previous = lastElapsedMs
        lastElapsedMs = nowElapsed
        val elapsed = (previous?.let { nowElapsed - it } ?: 0L).coerceAtLeast(0)

        val active = registry.active(settings)
        for (gone in lastActive - active.toSet()) gone.reset()
        lastActive = active.toSet()

        val now = wallClock()
        val values = active.flatMap { source ->
            runCatching { source.sample(now) }.getOrElse { error ->
                onError(source, error)
                emptyList()
            }
        }
        if (values.isEmpty()) return null
        return SeriesSample(now, elapsed, values)
    }

    fun reset() {
        lastElapsedMs = null
        lastActive.forEach { it.reset() }
        lastActive = emptySet()
    }
}

/** Rate limiter for sources whose API is a binder call or is itself rate-limited. */
class Throttle(private val intervalMs: Long) {
    private var lastMs: Long? = null

    /** True once per [intervalMs]; the first call is always due. */
    fun due(nowMs: Long): Boolean {
        val last = lastMs
        if (last != null && nowMs - last < intervalMs) return false
        lastMs = nowMs
        return true
    }

    fun reset() {
        lastMs = null
    }
}
