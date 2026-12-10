package de.cubicmeta.mon.sampling

import android.app.ActivityManager
import android.content.Context
import android.os.Environment
import android.os.StatFs
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.history.SeriesId

/**
 * Swap/zram use from the memory gauge's latest reading (no second `/proc/meminfo` read) and
 * the system's low-memory flag, asked every 10 s. Part of the memory indicator.
 */
class SwapSource(
    private val latest: () -> GaugeReading?,
    private val lowMemory: (() -> Boolean?)?,
    intervalMs: Long = LOW_MEMORY_INTERVAL_MS,
) : IndicatorSource {
    override val indicator = Indicator.MEMORY

    private val throttle = Throttle(intervalMs)

    override fun availability() = Availability.OK

    override fun sample(nowMs: Long): List<SeriesValue> = buildList {
        latest()?.let { add(SeriesValue(SeriesId.SWAP_USED_KB, it.swapUsedKb.coerceAtLeast(0))) }
        if (lowMemory != null && throttle.due(nowMs)) {
            lowMemory.invoke()?.let { add(SeriesValue(SeriesId.LOW_MEMORY, if (it) 1_000 else 0)) }
        }
    }

    override fun reset() = throttle.reset()

    companion object {
        const val LOW_MEMORY_INTERVAL_MS = 10_000L

        fun android(context: Context, latest: () -> GaugeReading?): SwapSource {
            val am = context.applicationContext.getSystemService(ActivityManager::class.java)
            return SwapSource(latest, am?.let { { ActivityManager.MemoryInfo().also(it::getMemoryInfo).lowMemory } })
        }
    }
}

/** Free space on the data partition in kB, asked once a minute; it moves slowly. */
class StorageSource(
    private val freeKb: () -> Long?,
    intervalMs: Long = INTERVAL_MS,
) : IndicatorSource {
    override val indicator = Indicator.STORAGE

    private val throttle = Throttle(intervalMs)

    override fun availability() = Availability.OK

    override fun sample(nowMs: Long): List<SeriesValue> {
        if (!throttle.due(nowMs)) return emptyList()
        val kb = freeKb() ?: return emptyList()
        return listOf(SeriesValue(SeriesId.STORAGE_FREE_KB, kb))
    }

    override fun reset() = throttle.reset()

    companion object {
        const val INTERVAL_MS = 60_000L

        fun android(): StorageSource = StorageSource(
            freeKb = { runCatching { StatFs(Environment.getDataDirectory().path).availableBytes / 1_024 }.getOrNull() },
        )
    }
}
