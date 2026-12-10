package de.cubicmeta.mon.sampling

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SamplerTest {
    private var snapshot = TrafficSnapshot(0, 0, 0, 0)
    private var wall = 1_000_000L
    private var elapsed = 0L
    private val sampler = Sampler({ snapshot }, { wall }, { elapsed })

    private fun advance(ms: Long, next: TrafficSnapshot): Sample? {
        wall += ms
        elapsed += ms
        snapshot = next
        return sampler.sample()
    }

    @Test
    fun `first sample only sets the baseline`() {
        assertNull(sampler.sample())
    }

    @Test
    fun `splits mobile and other`() {
        sampler.sample()
        val s = advance(1_000, TrafficSnapshot(totalRx = 5_000, totalTx = 1_000, mobileRx = 2_000, mobileTx = 400))!!
        assertEquals(2_000, s.rxMobile)
        assertEquals(400, s.txMobile)
        assertEquals(3_000, s.rxOther)
        assertEquals(600, s.txOther)
        assertEquals(5_000, s.rxBps)
        assertEquals(1_000, s.txBps)
        assertEquals(wall, s.timeMs)
    }

    @Test
    fun `rates use the elapsed time`() {
        sampler.sample()
        val s = advance(2_000, TrafficSnapshot(4_000, 0, 0, 0))!!
        assertEquals(2_000, s.rxBps)
    }

    @Test
    fun `counter reset counts as zero`() {
        snapshot = TrafficSnapshot(10_000, 10_000, 0, 0)
        sampler.sample()
        val s = advance(1_000, TrafficSnapshot(100, 100, 0, 0))!!
        assertEquals(0, s.rx)
        assertEquals(0, s.tx)
        // The next interval continues from the new baseline.
        val next = advance(1_000, TrafficSnapshot(600, 100, 0, 0))!!
        assertEquals(500, next.rx)
    }

    @Test
    fun `unsupported counters count as zero`() {
        snapshot = TrafficSnapshot(1_000, 1_000, -1, -1)
        sampler.sample()
        val s = advance(1_000, TrafficSnapshot(3_000, 2_000, -1, -1))!!
        assertEquals(0, s.rxMobile)
        assertEquals(2_000, s.rxOther)
        assertEquals(1_000, s.txOther)
    }

    @Test
    fun `mobile is clamped to the total`() {
        sampler.sample()
        val s = advance(1_000, TrafficSnapshot(100, 100, 500, 500))!!
        assertEquals(100, s.rxMobile)
        assertEquals(0, s.rxOther)
    }

    @Test
    fun `wall clock jumps do not affect intervals`() {
        sampler.sample()
        wall -= 3_600_000 // user set the clock back
        val s = advance(1_000, TrafficSnapshot(1_000, 0, 0, 0))!!
        assertEquals(1_000, s.elapsedMs)
        assertEquals(1_000, s.rxBps)
    }

    @Test
    fun `an unchanged reading right after traffic is held back once`() {
        sampler.sample()
        assertEquals(1_000, advance(1_000, TrafficSnapshot(1_000, 0, 0, 0))!!.rxBps)
        // Cached counters: same values although data is still flowing.
        assertNull(advance(1_000, TrafficSnapshot(1_000, 0, 0, 0)))
        // The fresh reading covers both intervals.
        val s = advance(1_000, TrafficSnapshot(3_000, 0, 0, 0))!!
        assertEquals(2_000, s.elapsedMs)
        assertEquals(1_000, s.rxBps)
    }

    @Test
    fun `a second unchanged reading means traffic really stopped`() {
        sampler.sample()
        advance(1_000, TrafficSnapshot(1_000, 0, 0, 0))
        assertNull(advance(1_000, TrafficSnapshot(1_000, 0, 0, 0)))
        val s = advance(1_000, TrafficSnapshot(1_000, 0, 0, 0))!!
        assertEquals(0, s.rx)
        assertEquals(2_000, s.elapsedMs)
        // While idle, unchanged readings are reported right away.
        assertEquals(0, advance(1_000, TrafficSnapshot(1_000, 0, 0, 0))!!.rx)
    }

    @Test
    fun `no elapsed time yields no sample`() {
        sampler.sample()
        snapshot = TrafficSnapshot(1_000, 0, 0, 0)
        assertNull(sampler.sample())
    }
}
