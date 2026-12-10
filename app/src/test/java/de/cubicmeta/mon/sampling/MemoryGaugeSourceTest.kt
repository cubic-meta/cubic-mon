package de.cubicmeta.mon.sampling

import de.cubicmeta.mon.MemoryView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The /proc/meminfo reading, fed with the lines of a Pixel 8 Pro on Android 17 (2026-11-07).
 * Pins the arithmetic of the split against figures that were checked by hand, and the two
 * views against what the kernel and `dumpsys meminfo` said for the same snapshot.
 */
class MemoryGaugeSourceTest {
    private val pixel = """
        MemTotal:       11850748 kB
        MemFree:          639468 kB
        MemAvailable:    1680284 kB
        Buffers:            1568 kB
        Cached:          2134156 kB
        SwapCached:        44660 kB
        Active:          2776708 kB
        Inactive:        2323952 kB
        Unevictable:      395464 kB
        Mlocked:          395464 kB
        SwapTotal:       5925368 kB
        SwapFree:         954228 kB
        Dirty:               788 kB
        AnonPages:       3320308 kB
        Mapped:          1517976 kB
        Shmem:            160236 kB
        KReclaimable:     197668 kB
        Slab:             805632 kB
        SReclaimable:     197660 kB
        SUnreclaim:       607972 kB
        KernelStack:      179296 kB
        PageTables:       316036 kB
        VmallocUsed:      396636 kB
        Zram:            1537488 kB
    """.trimIndent().lineSequence()

    private val snapshot = MemoryGaugeSource.fromMeminfo(MemoryGaugeSource.parse(pixel))!!

    @Test
    fun `parse keeps the kilobyte value per field`() {
        val mem = MemoryGaugeSource.parse(sequenceOf("MemTotal:       11850748 kB", "Bogus line", "HugePages_Total:       0"))
        assertEquals(11_850_748L, mem["MemTotal"])
        assertEquals(0L, mem["HugePages_Total"])
        assertEquals(2, mem.size)
    }

    @Test
    fun `the totals and the swap are read directly`() {
        assertEquals(11_850_748, snapshot.memTotalKb)
        assertEquals(1_680_284, snapshot.memAvailableKb)
        assertEquals(5_925_368, snapshot.swapTotalKb)
        assertEquals(5_925_368 - 954_228, snapshot.swapUsedKb)
    }

    @Test
    fun `the split follows the framework's MemInfoReader arithmetic`() {
        val split = snapshot.split!!
        assertEquals(639_468, split.freeKb)
        // Buffers + Cached + KReclaimable − Mapped.
        assertEquals(1_568 + 2_134_156 + 197_668 - 1_517_976, split.cacheKb)
        assertEquals(1_517_976, split.mappedKb)
        assertEquals(3_320_308, split.anonKb)
        // SUnreclaim + VmallocUsed + PageTables + KernelStack.
        assertEquals(607_972 + 396_636 + 316_036 + 179_296, split.kernelKb)
    }

    @Test
    fun `the two views give the figures measured on the device`() {
        val sample = GaugeSample(0, 0, snapshot.memTotalKb - snapshot.memAvailableKb, snapshot.memTotalKb, snapshot.split)
        // Kernel: MemTotal − MemAvailable, the 86 % the app showed before.
        assertEquals(858, sample.permille(MemoryView.KERNEL))
        // Android: free pages, cache and mapped files count as available → 75 %.
        assertEquals(749, sample.permille(MemoryView.ANDROID))
        // The remainder (GPU, DMA-BUF, zram, …) is what the split does not itemise: about 4 GB here.
        assertEquals(4_057_640, sample.otherKb)
    }

    @Test
    fun `SReclaimable stands in for a missing KReclaimable`() {
        val mem = MemoryGaugeSource.parse(pixel).toMutableMap().apply { remove("KReclaimable") }
        // The Pixel reports 8 kB more KReclaimable than SReclaimable, so the cache shrinks by 8 kB.
        assertEquals(snapshot.split!!.copy(cacheKb = snapshot.split!!.cacheKb - 8), MemoryGaugeSource.fromMeminfo(mem)!!.split)
    }

    @Test
    fun `without the detail fields only the totals are returned`() {
        val mem = mapOf("MemTotal" to 1_000L, "MemFree" to 400L)
        val s = MemoryGaugeSource.fromMeminfo(mem)!!
        assertEquals(1_000, s.memTotalKb)
        // No MemAvailable (pre-3.14 kernel): MemFree stands in.
        assertEquals(400, s.memAvailableKb)
        assertNull(s.split)
        assertEquals(0, s.swapTotalKb)
    }

    @Test
    fun `without a total there is no snapshot`() {
        assertNull(MemoryGaugeSource.fromMeminfo(mapOf("MemFree" to 400L)))
        assertNull(MemoryGaugeSource.fromMeminfo(emptyMap()))
    }

    @Test
    fun `a sample without a split reports the kernel figure for both views`() {
        val sample = GaugeSample(0, 0, memUsedKb = 700, memTotalKb = 1_000)
        assertEquals(700, sample.usedKb(MemoryView.ANDROID))
        assertEquals(700, sample.usedKb(MemoryView.KERNEL))
        assertEquals(0, sample.otherKb)
    }
}
