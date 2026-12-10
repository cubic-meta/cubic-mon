package de.cubicmeta.mon.sampling

import de.cubicmeta.mon.history.SeriesId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryExtrasSourceTest {
    private fun reading(swapUsedKb: Long) = GaugeReading(0, 1, 2, swapTotalKb = 4_000_000, swapUsedKb = swapUsedKb)

    @Test
    fun `swap comes every tick and the low-memory flag once per interval`() {
        var low = false
        val source = SwapSource({ reading(1_234) }, { low }, intervalMs = 10_000)
        assertEquals(
            mapOf(SeriesId.SWAP_USED_KB to 1_234L, SeriesId.LOW_MEMORY to 0L),
            source.sample(0).associate { it.series to it.value },
        )
        low = true
        assertEquals(listOf(SeriesValue(SeriesId.SWAP_USED_KB, 1_234)), source.sample(1_000))
        assertEquals(1_000L, source.sample(10_000).single { it.series == SeriesId.LOW_MEMORY }.value)
    }

    @Test
    fun `no memory reading yet means no swap value`() {
        assertTrue(SwapSource({ null }, null).sample(0).isEmpty())
    }

    @Test
    fun `storage is asked once a minute and a failed read is skipped`() {
        var free: Long? = 5_000_000
        val source = StorageSource({ free }, intervalMs = 60_000)
        assertEquals(listOf(SeriesValue(SeriesId.STORAGE_FREE_KB, 5_000_000)), source.sample(0))
        assertTrue(source.sample(30_000).isEmpty())
        free = null
        assertTrue(source.sample(60_000).isEmpty())
        free = 4_000_000
        assertEquals(4_000_000L, source.sample(120_000).single().value)
    }
}
