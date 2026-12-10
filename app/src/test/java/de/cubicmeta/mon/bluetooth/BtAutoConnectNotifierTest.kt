package de.cubicmeta.mon.bluetooth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BtAutoConnectNotifierTest {
    private val marked = setOf("AA:BB")

    @Test
    fun `a new link of a marked device is reported`() {
        assertTrue(BtAutoConnectNotifier.shouldNotify("AA:BB", newSession = true, marked))
    }

    @Test
    fun `a repeat report of the same link stays silent`() {
        // The manifest receiver and the service's receiver both see each connect.
        assertFalse(BtAutoConnectNotifier.shouldNotify("AA:BB", newSession = false, marked))
    }

    @Test
    fun `devices that are not marked are never reported`() {
        assertFalse(BtAutoConnectNotifier.shouldNotify("CC:DD", newSession = true, marked))
    }

    @Test
    fun `the notification id does not depend on the address case`() {
        assertEquals(BtAutoConnectNotifier.notificationId("aa:bb"), BtAutoConnectNotifier.notificationId("AA:BB"))
    }
}
