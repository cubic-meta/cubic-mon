package de.cubicmeta.mon.ui

import androidx.annotation.StringRes
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.R
import de.cubicmeta.mon.history.OffPeriod
import de.cubicmeta.mon.history.Bucket
import de.cubicmeta.mon.history.GaugeBucket
import de.cubicmeta.mon.history.SeriesBucket
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.history.Tier
import java.util.concurrent.TimeUnit

/** A selectable time range and the tier that stores it at the right resolution. */
enum class HistoryRange(
    @param:StringRes val label: Int,
    val tier: Tier,
    val durationMs: Long?,
    /** Skeleton for [android.text.format.DateFormat.getBestDateTimePattern], used by the marker. */
    val timeSkeleton: String,
    /** The axis labels sit on round times ([axisTickMs]), so they need no seconds. */
    val axisSkeleton: String,
    /** Distance between two axis labels; null for ALL, which depends on the span. */
    val axisTickMs: Long?,
) {
    FIVE_MINUTES(R.string.range_5m, Tier.SECOND, TimeUnit.MINUTES.toMillis(5), "jms", "jm", TimeUnit.MINUTES.toMillis(1)),
    THIRTY_MINUTES(R.string.range_30m, Tier.TEN_SECONDS, TimeUnit.MINUTES.toMillis(30), "jm", "jm", TimeUnit.MINUTES.toMillis(5)),
    // The axis ticks sit on whole hours, so the hour alone ("8 PM", "20 Uhr") fits narrow screens.
    DAY(R.string.range_24h, Tier.MINUTE, TimeUnit.HOURS.toMillis(24), "jm", "j", TimeUnit.HOURS.toMillis(4)),
    MONTH(R.string.range_30d, Tier.QUARTER_HOUR, TimeUnit.DAYS.toMillis(30), "dMMM", "dMMM", TimeUnit.DAYS.toMillis(7)),
    YEAR(R.string.range_1y, Tier.HOUR, TimeUnit.DAYS.toMillis(365), "MMMyy", "MMMyy", TimeUnit.DAYS.toMillis(91)),
    ALL(R.string.range_all, Tier.DAY, null, "dMMMyy", "dMMMyy", null),
}

/** Which part of the traffic to show. "Other" is everything not mobile, i.e. Wi-Fi or LAN. */
enum class NetworkFilter(@param:StringRes val label: Int) {
    ALL(R.string.filter_all),
    OTHER(R.string.filter_other),
    MOBILE(R.string.filter_mobile);

    fun rx(b: Bucket) = when (this) {
        ALL -> b.rx
        OTHER -> b.rxOther
        MOBILE -> b.rxMobile
    }

    fun tx(b: Bucket) = when (this) {
        ALL -> b.tx
        OTHER -> b.txOther
        MOBILE -> b.txMobile
    }
}

data class HistoryState(
    val range: HistoryRange,
    val windowStartMs: Long,
    val windowEndMs: Long,
    val buckets: List<Bucket>,
    val gaugeBuckets: List<GaugeBucket> = emptyList(),
    /** The generic series of the visible page, each oldest first. */
    val series: Map<SeriesId, List<SeriesBucket>> = emptyMap(),
    /** When the indicators were switched off, unclipped; see [offSpans]. */
    val off: Map<Indicator, List<OffPeriod>> = emptyMap(),
) {
    /** The parts of the window in which [indicator] was off, as start to end times, oldest first. */
    fun offSpans(indicator: Indicator): List<LongRange> = off[indicator].orEmpty().mapNotNull { p ->
        val start = maxOf(p.startMs, windowStartMs)
        val end = minOf(p.endMs ?: windowEndMs, windowEndMs)
        if (end > start) start..end else null
    }

    /** Whether the window holds anything of [indicator]: measured values or a time it was off. */
    fun hasAnyOf(indicator: Indicator): Boolean =
        offSpans(indicator).isNotEmpty() || SeriesId.forIndicator(indicator).any { series[it].orEmpty().isNotEmpty() }
}
