package de.cubicmeta.mon.sampling

import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.history.SeriesId
import java.io.File
import java.io.IOException

/** One cpufreq policy: a cluster of cores sharing a frequency. */
data class CpuCluster(val name: String, val cpuCount: Int, val maxKhz: Long)

/**
 * The current frequency per cluster from sysfs, which `untrusted_app` may read on current
 * devices (verified on a Pixel 8 Pro; `/proc/stat` is blocked, this is not). Any read failure
 * marks the source unsupported for good, so an OEM that locks the files costs nothing but one
 * failed open. Three tiny file reads per tick.
 */
class CpuFreqSource(
    private val root: File = File("/sys/devices/system/cpu/cpufreq"),
) : IndicatorSource {
    override val indicator = Indicator.CPU

    private var clusterDirs: List<File>? = null
    private var state = Availability.OK

    /** The clusters found, in `policy0, policy4, …` order; empty until the first sample. */
    var clusters: List<CpuCluster> = emptyList()
        private set

    override fun availability(): Availability {
        if (state == Availability.OK && clusterDirs == null) discover()
        return state
    }

    override fun sample(nowMs: Long): List<SeriesValue> {
        if (availability() != Availability.OK) return emptyList()
        val dirs = clusterDirs ?: return emptyList()
        val current = try {
            dirs.map { readLong(File(it, "scaling_cur_freq")) }
        } catch (e: IOException) {
            state = Availability.UNSUPPORTED
            return emptyList()
        }
        return values(clusters, current)
    }

    private fun discover() {
        try {
            val dirs = (root.listFiles { f -> f.isDirectory && f.name.matches(POLICY) } ?: emptyArray())
                .sortedBy { it.name.removePrefix("policy").toInt() }
            if (dirs.isEmpty()) throw IOException("no cpufreq policies under $root")
            clusters = dirs.map { dir ->
                CpuCluster(
                    name = dir.name,
                    cpuCount = parseCpuList(File(dir, "related_cpus").readText()).coerceAtLeast(1),
                    maxKhz = readLong(File(dir, "cpuinfo_max_freq")),
                )
            }
            clusterDirs = dirs
        } catch (e: IOException) {
            state = Availability.UNSUPPORTED
        } catch (e: NumberFormatException) {
            state = Availability.UNSUPPORTED
        }
    }

    private fun readLong(file: File): Long = file.readText().trim().toLong()

    companion object {
        private val POLICY = Regex("policy\\d+")

        /** `related_cpus` holds "0 1 2 3"; a range form "0-3" is tolerated too. */
        internal fun parseCpuList(text: String): Int = text.trim().split(Regex("[\\s,]+")).filter { it.isNotEmpty() }.sumOf { part ->
            val range = part.split('-')
            if (range.size == 2) range[1].toInt() - range[0].toInt() + 1 else 1
        }

        /**
         * One series per cluster (the first four) plus the core-weighted share of the maximum
         * frequency, which is the single "CPU %" number the icon and the overview show.
         */
        internal fun values(clusters: List<CpuCluster>, currentKhz: List<Long>): List<SeriesValue> {
            val out = ArrayList<SeriesValue>(clusters.size + 1)
            var weighted = 0.0
            var cores = 0
            clusters.forEachIndexed { i, cluster ->
                val khz = currentKhz[i]
                CLUSTER_SERIES.getOrNull(i)?.let { out += SeriesValue(it, khz) }
                if (cluster.maxKhz > 0) {
                    weighted += cluster.cpuCount * khz.toDouble() / cluster.maxKhz
                    cores += cluster.cpuCount
                }
            }
            if (cores > 0) out += SeriesValue(SeriesId.CPU_FREQ_PERMILLE, (weighted * 1_000 / cores).toLong().coerceIn(0, 1_000))
            return out
        }

        val CLUSTER_SERIES = listOf(
            SeriesId.CPU_CLUSTER_0_KHZ, SeriesId.CPU_CLUSTER_1_KHZ, SeriesId.CPU_CLUSTER_2_KHZ, SeriesId.CPU_CLUSTER_3_KHZ,
        )
    }
}
