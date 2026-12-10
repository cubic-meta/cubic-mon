package de.cubicmeta.mon.sampling

import de.cubicmeta.mon.history.SeriesId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalSourceTest {
    private class FakeReader(
        override val supported: Boolean = true,
        var wifi: WifiSignal? = null,
        var mobile: MobileSignal? = null,
    ) : SignalReader {
        override fun wifi() = wifi
        override fun mobile() = mobile
    }

    @Test
    fun `both halves are reported and polled once per interval`() {
        val reader = FakeReader(wifi = WifiSignal(-61, 433), mobile = MobileSignal(-95, 3))
        val source = SignalSource(reader, intervalMs = 5_000)
        val values = source.sample(0).associate { it.series to it.value }
        assertEquals(
            mapOf(
                SeriesId.WIFI_RSSI_DBM to -61L, SeriesId.WIFI_LINK_MBPS to 433L,
                SeriesId.MOBILE_DBM to -95L, SeriesId.MOBILE_LEVEL to 3L,
            ),
            values,
        )
        assertTrue(source.sample(4_999).isEmpty())
        assertEquals(4, source.sample(5_000).size)
    }

    @Test
    fun `unknown and out-of-range readings are dropped`() {
        val reader = FakeReader(wifi = WifiSignal(Int.MIN_VALUE, -1), mobile = MobileSignal(Int.MAX_VALUE, -1))
        assertTrue(SignalSource(reader).sample(0).isEmpty())
    }

    @Test
    fun `no wifi and no telephony yields nothing but the source stays supported`() {
        val source = SignalSource(FakeReader())
        assertEquals(Availability.OK, source.availability())
        assertTrue(source.sample(0).isEmpty())
        assertEquals(Availability.UNSUPPORTED, SignalSource(FakeReader(supported = false)).availability())
    }
}
