package de.cubicmeta.mon.sampling

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InterfaceTrafficSamplerTest {
    private var elapsed = 0L
    private var interfaces = listOf("wlan0" to Transport.WIFI, "tun0" to Transport.VPN)
    private val counters = mutableMapOf("wlan0" to (1_000L to 500L), "tun0" to (100L to 50L))
    private val sampler = InterfaceTrafficSampler({ interfaces }, { counters[it] }, { elapsed })

    @Test
    fun `the first call only sets the baseline, the second yields rates per interface`() {
        assertTrue(sampler.sample().isEmpty())
        elapsed = 2_000
        counters["wlan0"] = 3_000L to 1_500L
        counters["tun0"] = 300L to 50L
        val rates = sampler.sample().associateBy { it.name }
        assertEquals(InterfaceRate("wlan0", Transport.WIFI, 1_000, 500), rates["wlan0"])
        assertEquals(InterfaceRate("tun0", Transport.VPN, 100, 0), rates["tun0"])
    }

    @Test
    fun `an interface that appears later starts with a baseline and a vanished one is dropped`() {
        sampler.sample()
        elapsed = 1_000
        interfaces = listOf("wlan0" to Transport.WIFI, "rmnet0" to Transport.MOBILE)
        counters["rmnet0"] = 10L to 10L
        assertEquals(listOf("wlan0"), sampler.sample().map { it.name })
        elapsed = 2_000
        counters["rmnet0"] = 1_010L to 10L
        assertEquals(1_000L, sampler.sample().single { it.name == "rmnet0" }.rxBps)
    }

    @Test
    fun `a counter that went backwards counts as zero and reset drops the baselines`() {
        sampler.sample()
        elapsed = 1_000
        counters["wlan0"] = 0L to 0L
        assertEquals(0L, sampler.sample().single { it.name == "wlan0" }.rxBps)
        sampler.reset()
        elapsed = 2_000
        assertTrue(sampler.sample().isEmpty())
    }
}
