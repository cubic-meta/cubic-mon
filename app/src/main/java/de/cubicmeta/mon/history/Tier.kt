package de.cubicmeta.mon.history

import java.util.concurrent.TimeUnit

/**
 * Storage resolution levels. Every sample is added to all tiers at once, so coarse tiers
 * hold exact sums of the fine ones while old fine-grained rows get pruned.
 */
enum class Tier(val id: Int, val bucketMs: Long, val retentionMs: Long?) {
    SECOND(0, TimeUnit.SECONDS.toMillis(1), TimeUnit.MINUTES.toMillis(5)),
    TEN_SECONDS(1, TimeUnit.SECONDS.toMillis(10), TimeUnit.MINUTES.toMillis(30)),
    MINUTE(2, TimeUnit.MINUTES.toMillis(1), TimeUnit.HOURS.toMillis(24)),
    QUARTER_HOUR(3, TimeUnit.MINUTES.toMillis(15), TimeUnit.DAYS.toMillis(30)),
    HOUR(4, TimeUnit.HOURS.toMillis(1), TimeUnit.DAYS.toMillis(365)),
    DAY(5, TimeUnit.DAYS.toMillis(1), null);

    /**
     * Start of the bucket containing [timeMs]. Buckets are aligned to local time
     * ([zoneOffsetMs]), so day buckets start at local midnight.
     */
    fun bucketStart(timeMs: Long, zoneOffsetMs: Long): Long {
        val local = timeMs + zoneOffsetMs
        return local - Math.floorMod(local, bucketMs) - zoneOffsetMs
    }

    companion object {
        fun fromId(id: Int): Tier = entries.first { it.id == id }
    }
}
