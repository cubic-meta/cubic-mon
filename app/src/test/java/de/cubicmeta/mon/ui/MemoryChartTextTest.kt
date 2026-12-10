package de.cubicmeta.mon.ui

import de.cubicmeta.mon.history.GaugeBucket
import de.cubicmeta.mon.history.Tier
import de.cubicmeta.mon.sampling.MemorySplit
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class MemoryChartTextTest {
    private val labels = listOf("Kernel", "Other", "Apps", "Mapped", "Cache", "Free")

    private fun bucket(split: MemorySplit, totalKb: Long, weightMs: Long = 1_000) = GaugeBucket(
        Tier.SECOND, 0,
        memWeightedKbMs = 700 * weightMs, memWeightMs = weightMs, memPeakKb = 700,
        splitWeightMs = weightMs, totalKbMs = totalKb * weightMs,
        freeKbMs = split.freeKb * weightMs, cacheKbMs = split.cacheKb * weightMs,
        mappedKbMs = split.mappedKb * weightMs, anonKbMs = split.anonKb * weightMs,
        kernelKbMs = split.kernelKb * weightMs,
    )

    @Test
    fun `the stack tops accumulate bottom-up and end at the total`() {
        val b = bucket(MemorySplit(freeKb = 100, cacheKb = 200, mappedKb = 50, anonKb = 400, kernelKb = 150), totalKb = 1_000)
        // kernel 150, other 100, apps 400, mapped 50, cache 200, free 100 → tops in bytes.
        assertEquals(listOf(150.0, 250.0, 650.0, 700.0, 900.0, 1_000.0).map { it * 1024 }, stackTopsBytes(b))
    }

    @Test
    fun `the marker lists the bands from the stack tops`() {
        val tops = listOf(150.0, 250.0, 650.0, 700.0, 900.0, 1_000.0).map { it * 1024 * 1024 }
        val ys = tops.reversed() + 650.0 * 1024 * 1024 // series order: top first, used line last
        val text = markerText("12:00", ys, "Used", labels, Locale.US)
        assertEquals(
            "12:00 · Used 682 MB (65 %)\nFree 105 MB · Cache 210 MB · Mapped 52 MB\nApps 419 MB · Other 105 MB · Kernel 157 MB",
            text,
        )
    }

    @Test
    fun `a bucket without bands shows the used line only`() {
        assertEquals("12:00 · Used 1.0 kB", markerText("12:00", listOf(1_024.0), "Used", labels, Locale.US))
        assertEquals("12:00", markerText("12:00", emptyList(), "Used", labels, Locale.US))
    }
}
