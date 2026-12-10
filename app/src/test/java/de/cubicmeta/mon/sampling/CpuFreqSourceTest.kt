package de.cubicmeta.mon.sampling

import de.cubicmeta.mon.history.SeriesId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CpuFreqSourceTest {
    private val root = Files.createTempDirectory("cpufreq").toFile()

    @After
    fun tearDown() {
        root.walkBottomUp().forEach { it.setReadable(true); it.delete() }
    }

    private fun policy(name: String, cpus: String, maxKhz: Long, curKhz: Long): File =
        File(root, name).apply {
            mkdirs()
            File(this, "related_cpus").writeText("$cpus\n")
            File(this, "cpuinfo_max_freq").writeText("$maxKhz\n")
            File(this, "scaling_cur_freq").writeText("$curKhz\n")
        }

    @Test
    fun `reads one series per cluster and the core-weighted share of the maximum`() {
        policy("policy0", "0 1 2 3", 2_000_000, 1_000_000)
        policy("policy4", "4-7", 3_000_000, 3_000_000)
        policy("policy8", "8", 3_000_000, 1_500_000)
        val source = CpuFreqSource(root)
        assertEquals(Availability.OK, source.availability())
        val values = source.sample(0).associate { it.series to it.value }
        assertEquals(1_000_000L, values[SeriesId.CPU_CLUSTER_0_KHZ])
        assertEquals(3_000_000L, values[SeriesId.CPU_CLUSTER_1_KHZ])
        assertEquals(1_500_000L, values[SeriesId.CPU_CLUSTER_2_KHZ])
        // (4 × 0.5 + 4 × 1.0 + 1 × 0.5) / 9 = 0.722
        assertEquals(722L, values[SeriesId.CPU_FREQ_PERMILLE])
        assertEquals(listOf("policy0", "policy4", "policy8"), source.clusters.map { it.name })
        assertEquals(listOf(4, 4, 1), source.clusters.map { it.cpuCount })
    }

    @Test
    fun `a missing cpufreq directory is unsupported`() {
        val source = CpuFreqSource(File(root, "nope"))
        assertEquals(Availability.UNSUPPORTED, source.availability())
        assertTrue(source.sample(0).isEmpty())
    }

    @Test
    fun `a read failure after discovery switches the source off for good`() {
        val dir = policy("policy0", "0 1", 2_000_000, 1_000_000)
        val source = CpuFreqSource(root)
        assertEquals(1, source.sample(0).count { it.series == SeriesId.CPU_CLUSTER_0_KHZ })
        File(dir, "scaling_cur_freq").delete()
        assertTrue(source.sample(1_000).isEmpty())
        assertEquals(Availability.UNSUPPORTED, source.availability())
        // Even if the file comes back the source stays off; the UI relies on stickiness.
        File(dir, "scaling_cur_freq").writeText("1000000\n")
        assertTrue(source.sample(2_000).isEmpty())
    }

    @Test
    fun `cpu lists come as spaces or ranges`() {
        assertEquals(4, CpuFreqSource.parseCpuList("0 1 2 3\n"))
        assertEquals(4, CpuFreqSource.parseCpuList("4-7"))
        assertEquals(3, CpuFreqSource.parseCpuList("0,2-3"))
        assertEquals(0, CpuFreqSource.parseCpuList("  "))
    }

    @Test
    fun `the share is clamped and a zero maximum is ignored`() {
        val clusters = listOf(CpuCluster("policy0", 2, 1_000), CpuCluster("policy2", 2, 0))
        val values = CpuFreqSource.values(clusters, listOf(1_200, 500)).associate { it.series to it.value }
        assertEquals(1_000L, values[SeriesId.CPU_FREQ_PERMILLE])
    }
}
