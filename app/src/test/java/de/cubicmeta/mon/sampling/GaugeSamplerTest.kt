package de.cubicmeta.mon.sampling

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GaugeSamplerTest {
    private var snapshot = GaugeSnapshot(memTotalKb = 1_000, memAvailableKb = 600)
    private var wall = 1_000_000L
    private var elapsed = 0L
    private val sampler = GaugeSampler({ snapshot }, { wall }, { elapsed })

    private fun advance(ms: Long, next: GaugeSnapshot): GaugeSample? {
        wall += ms
        elapsed += ms
        snapshot = next
        return sampler.sample()
    }

    @Test
    fun `the first reading has a zero interval`() {
        val s = sampler.sample()!!
        assertEquals(0, s.elapsedMs)
        assertEquals(400, s.memUsedKb)
        assertEquals(400, s.memPermille)
        assertEquals(wall, s.timeMs)
    }

    @Test
    fun `the interval is the elapsed time since the previous reading`() {
        sampler.sample()
        val s = advance(1_000, GaugeSnapshot(memTotalKb = 1_000, memAvailableKb = 200))!!
        assertEquals(1_000, s.elapsedMs)
        assertEquals(800, s.memUsedKb)
        assertEquals(800, s.memPermille)
        assertEquals(wall, s.timeMs)
    }

    @Test
    fun `mem available above total clamps to zero used`() {
        sampler.sample()
        assertEquals(0, advance(1_000, GaugeSnapshot(memTotalKb = 1_000, memAvailableKb = 1_200))!!.memUsedKb)
    }

    @Test
    fun `an unreadable source yields no sample`() {
        assertNull(advance(1_000, GaugeSnapshot(memTotalKb = -1, memAvailableKb = -1)))
    }

    @Test
    fun `a source without a total yields no sample`() {
        assertNull(advance(1_000, GaugeSnapshot(memTotalKb = 0, memAvailableKb = 0)))
    }

    @Test
    fun `a zero total reads as zero permille`() {
        assertEquals(0, GaugeSample(timeMs = 0, elapsedMs = 0, memUsedKb = 0, memTotalKb = 0).memPermille)
    }

    @Test
    fun `reset drops the interval baseline`() {
        sampler.sample()
        advance(1_000, GaugeSnapshot(memTotalKb = 1_000, memAvailableKb = 500))
        sampler.reset()
        assertEquals(0, advance(1_000, GaugeSnapshot(memTotalKb = 1_000, memAvailableKb = 500))!!.elapsedMs)
    }
}
