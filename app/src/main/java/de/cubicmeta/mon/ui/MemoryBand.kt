package de.cubicmeta.mon.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import de.cubicmeta.mon.R
import de.cubicmeta.mon.history.GaugeBucket
import de.cubicmeta.mon.sampling.MemorySplit
import de.cubicmeta.mon.ui.theme.LocalMemoryBandColors

/** The bands of the stacked memory chart, bottom-up. */
enum class MemoryBand(@param:StringRes val label: Int, @param:StringRes val description: Int) {
    KERNEL(R.string.cat_kernel, R.string.cat_kernel_desc),
    OTHER(R.string.cat_other, R.string.cat_other_desc),
    APPS(R.string.cat_apps, R.string.cat_apps_desc),
    MAPPED(R.string.cat_mapped, R.string.cat_mapped_desc),
    CACHE(R.string.cat_cache, R.string.cat_cache_desc),
    FREE(R.string.cat_free, R.string.cat_free_desc);

    /** The band's kilobytes in a split whose remainder is [otherKb]. */
    fun kb(split: MemorySplit, otherKb: Long): Long = when (this) {
        KERNEL -> split.kernelKb
        OTHER -> otherKb
        APPS -> split.anonKb
        MAPPED -> split.mappedKb
        CACHE -> split.cacheKb
        FREE -> split.freeKb
    }

    fun kb(bucket: GaugeBucket): Long? = bucket.splitAvg?.let { kb(it, bucket.otherAvgKb) }

    @Composable
    fun color(): Color = LocalMemoryBandColors.current.let {
        when (this) {
            KERNEL -> it.kernel
            OTHER -> it.other
            APPS -> it.apps
            MAPPED -> it.mapped
            CACHE -> it.cache
            FREE -> it.free
        }
    }

    companion object {
        /** Running totals bottom-up: the top of each band, so the chart can stack the areas. */
        fun stackTops(split: MemorySplit, otherKb: Long): List<Long> {
            var sum = 0L
            return entries.map { sum += it.kb(split, otherKb); sum }
        }
    }
}
