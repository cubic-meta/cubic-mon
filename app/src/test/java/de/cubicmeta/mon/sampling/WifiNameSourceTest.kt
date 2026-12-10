package de.cubicmeta.mon.sampling

import de.cubicmeta.mon.ui.resultHeadline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Wi-Fi name as the system hands it out, and where it shows in a speed test result. */
class WifiNameSourceTest {
    @Test
    fun `a quoted name loses its quotes`() {
        assertEquals("Office", WifiNameSource.cleanSsid("\"Office\""))
        assertEquals("My \"best\" net", WifiNameSource.cleanSsid("\"My \"best\" net\""))
    }

    @Test
    fun `a name that is not UTF-8 comes as hex digits and stays as it is`() {
        assertEquals("4d79a0", WifiNameSource.cleanSsid("4d79a0"))
    }

    @Test
    fun `a withheld or empty name is no name`() {
        assertNull(WifiNameSource.cleanSsid(null))
        assertNull(WifiNameSource.cleanSsid(""))
        assertNull(WifiNameSource.cleanSsid("<unknown ssid>"))
        assertNull(WifiNameSource.cleanSsid("\"\""))
        assertNull(WifiNameSource.cleanSsid("\"  \""))
    }

    @Test
    fun `a name is cut to the length a result keeps`() {
        assertEquals(WifiNameSource.MAX_NAME_LENGTH, WifiNameSource.cleanSsid("x".repeat(200))!!.length)
    }

    @Test
    fun `the headline names the network after the transport`() {
        assertEquals("1/2/26, 3:04 PM · Wi-Fi · Office · LibreSpeed", resultHeadline("1/2/26, 3:04 PM", "Wi-Fi", "Office", "LibreSpeed"))
        assertEquals("1/2/26, 3:04 PM · Wi-Fi · LibreSpeed", resultHeadline("1/2/26, 3:04 PM", "Wi-Fi", null, "LibreSpeed"))
        assertEquals("1/2/26, 3:04 PM · Wi-Fi", resultHeadline("1/2/26, 3:04 PM", "Wi-Fi", " ", null))
    }
}
