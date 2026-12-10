package de.cubicmeta.mon.sampling

import android.app.ActivityManager
import android.content.Context
import java.io.File

/**
 * Disjoint parts of the physical memory in kilobytes, read from /proc/meminfo. Together with
 * the remainder (see [GaugeSample.otherKb]) they add up to MemTotal. Each part is a different
 * kind of "used": the kernel can drop [cacheKb] at any time, [mappedKb] only while no process
 * is using it, and [anonKb] not at all without swapping or stopping the process.
 */
data class MemorySplit(
    /** MemFree: pages nobody is using. */
    val freeKb: Long,
    /** Buffers + Cached + KReclaimable − Mapped: file pages and kernel caches nothing is using right now. */
    val cacheKb: Long,
    /** Mapped: file pages (APK code, libraries, data files) currently mapped into processes. */
    val mappedKb: Long,
    /** AnonPages: the heaps and stacks of all processes, including frozen background apps. */
    val anonKb: Long,
    /** SUnreclaim + VmallocUsed + PageTables + KernelStack: memory the kernel itself holds. */
    val kernelKb: Long,
) {
    val accountedKb: Long get() = freeKb + cacheKb + mappedKb + anonKb + kernelKb
}

/**
 * The current memory levels in kilobytes. A negative value means the source could not be read.
 * [split] is null when only the totals are known (the [ActivityManager] fallback).
 *
 * System-wide CPU is deliberately not measured. /proc/stat is world-readable only up to Android 7;
 * the SELinux policy of Android 8+ denies it to apps (AOSP `private/app_neverallows.te` forbids any
 * `appdomain` from reading `proc_stat`), and the official device-wide API
 * `PerformanceHintManager.getCpuUsageInfo()` is a `@SystemApi` gated behind the signature-level
 * `PERFORMANCE_CPU_TUNING` permission. There is no third-party path to a real CPU percentage, so
 * this app does not show one.
 */
data class GaugeSnapshot(
    val memTotalKb: Long,
    val memAvailableKb: Long,
    val split: MemorySplit? = null,
    val swapTotalKb: Long = 0,
    val swapUsedKb: Long = 0,
)

fun interface GaugeSource {
    fun snapshot(): GaugeSnapshot
}

/**
 * Reads the memory levels from /proc/meminfo, falling back to [ActivityManager.getMemoryInfo] on
 * the API 29+ path where the kernel hides that file from apps. A value that cannot be read
 * anywhere yields -1.
 *
 * The fallback's `availMem` is MemFree + Cached (`Process.getFreeMemory`), not MemAvailable, so
 * the two paths differ by the cache the kernel would not actually hand out; the fallback also
 * has no split. Both are better than no reading at all.
 */
class MemoryGaugeSource(context: Context) : GaugeSource {
    private val appContext = context.applicationContext

    override fun snapshot(): GaugeSnapshot {
        fromMeminfo(meminfo())?.let { return it }

        val info = runCatching {
            ActivityManager.MemoryInfo().also { appContext.getSystemService(ActivityManager::class.java)?.getMemoryInfo(it) }
        }.getOrNull()
        return GaugeSnapshot(
            memTotalKb = info?.totalMem?.let { it / 1024 } ?: -1,
            memAvailableKb = info?.availMem?.let { it / 1024 } ?: -1,
        )
    }

    private fun meminfo(): Map<String, Long> = runCatching {
        File("/proc/meminfo").bufferedReader().useLines { lines -> parse(lines) }
    }.getOrDefault(emptyMap())

    companion object {
        private const val MEM_TOTAL = "MemTotal"
        private const val MEM_AVAILABLE = "MemAvailable"
        private const val MEM_FREE = "MemFree"
        private const val BUFFERS = "Buffers"
        private const val CACHED = "Cached"
        private const val MAPPED = "Mapped"
        private const val ANON_PAGES = "AnonPages"
        private const val K_RECLAIMABLE = "KReclaimable"
        private const val S_RECLAIMABLE = "SReclaimable"
        private const val S_UNRECLAIM = "SUnreclaim"
        private const val VMALLOC_USED = "VmallocUsed"
        private const val PAGE_TABLES = "PageTables"
        private const val KERNEL_STACK = "KernelStack"
        private const val SWAP_TOTAL = "SwapTotal"
        private const val SWAP_FREE = "SwapFree"

        /** `Name:   12345 kB` lines to name → kilobytes. Pure so a unit test can feed it a file. */
        internal fun parse(lines: Sequence<String>): Map<String, Long> =
            lines.mapNotNull { line ->
                val value = line.substringAfter(':').trim().filter { it.isDigit() }.toLongOrNull()
                value?.let { line.substringBefore(':').trim() to it }
            }.toMap()

        /**
         * The snapshot for a parsed /proc/meminfo, or null without MemTotal and a free figure.
         * The split needs the detailed fields, which every Linux kernel since 2.6 reports;
         * without them only the totals are returned.
         *
         * KReclaimable (kernel 4.20+) includes SReclaimable; older kernels only have the latter.
         * The cache subtracts Mapped so the mapped files can be shown on their own, like
         * `MemInfoReader.getCachedSizeKb` in the framework does.
         */
        internal fun fromMeminfo(mem: Map<String, Long>): GaugeSnapshot? {
            val total = mem[MEM_TOTAL] ?: return null
            val free = mem[MEM_FREE]
            val available = mem[MEM_AVAILABLE] ?: free ?: return null
            val cached = mem[CACHED]
            val mapped = mem[MAPPED]
            val anon = mem[ANON_PAGES]
            val split = if (free != null && cached != null && mapped != null && anon != null) {
                val reclaimable = mem[K_RECLAIMABLE]?.takeIf { it > 0 } ?: mem[S_RECLAIMABLE] ?: 0
                MemorySplit(
                    freeKb = free,
                    cacheKb = ((mem[BUFFERS] ?: 0) + cached + reclaimable - mapped).coerceAtLeast(0),
                    mappedKb = mapped,
                    anonKb = anon,
                    kernelKb = (mem[S_UNRECLAIM] ?: 0) + (mem[VMALLOC_USED] ?: 0) +
                        (mem[PAGE_TABLES] ?: 0) + (mem[KERNEL_STACK] ?: 0),
                )
            } else {
                null
            }
            val swapTotal = mem[SWAP_TOTAL] ?: 0
            val swapFree = mem[SWAP_FREE] ?: swapTotal
            return GaugeSnapshot(
                memTotalKb = total,
                memAvailableKb = available,
                split = split,
                swapTotalKb = swapTotal,
                swapUsedKb = (swapTotal - swapFree).coerceAtLeast(0),
            )
        }
    }
}
