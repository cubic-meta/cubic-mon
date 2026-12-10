package de.cubicmeta.mon.service

import de.cubicmeta.mon.R
import de.cubicmeta.mon.sampling.Transport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The service skips the notify() call when the refresh key of a tick equals the last one.
 * The key must therefore cover everything the notification shows: title, body AND the
 * status bar icon, which is derived from the icon content setting and can change while
 * title and body stay identical (e.g. icon content switched from total speed to memory).
 */
class NotificationRefreshKeyTest {

    @Test
    fun `same content gives the same key`() {
        assertEquals(
            NotificationFactory.refreshKey("2.0 kB/s", "↓ 1 MB/s", "Wi-Fi"),
            NotificationFactory.refreshKey("2.0 kB/s", "↓ 1 MB/s", "Wi-Fi"),
        )
    }

    @Test
    fun `icon content change alone forces a refresh`() {
        // Title and body unchanged, only the icon shows a percentage now.
        assertNotEquals(
            NotificationFactory.refreshKey("2.0 kB/s", "↓ 1 MB/s", "Wi-Fi"),
            NotificationFactory.refreshKey("12 %", "↓ 1 MB/s", "Wi-Fi"),
        )
    }

    @Test
    fun `title change forces a refresh`() {
        assertNotEquals(
            NotificationFactory.refreshKey("2.0 kB/s", "↓ 1 MB/s", "Wi-Fi"),
            NotificationFactory.refreshKey("2.0 kB/s", "RAM 41%", "Wi-Fi"),
        )
    }

    @Test
    fun `body change forces a refresh`() {
        assertNotEquals(
            NotificationFactory.refreshKey("2.0 kB/s", "↓ 1 MB/s", "Wi-Fi"),
            NotificationFactory.refreshKey("2.0 kB/s", "↓ 1 MB/s", "Offline"),
        )
    }
}

/** The label shown in the body must come from the tracked transport, so every state maps to its own string. */
class TransportLabelTest {

    @Test
    fun `every transport maps to a distinct string`() {
        val ids = Transport.entries.map { NotificationFactory.transportLabel(it) }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(R.string.transport_wifi, NotificationFactory.transportLabel(Transport.WIFI))
        assertEquals(R.string.transport_none, NotificationFactory.transportLabel(Transport.NONE))
    }
}
