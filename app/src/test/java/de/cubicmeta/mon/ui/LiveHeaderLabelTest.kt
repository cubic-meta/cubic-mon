package de.cubicmeta.mon.ui

import de.cubicmeta.mon.HeaderValue
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.R
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.sampling.Transport
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The header label describes the monitoring state. It must not be derived from
 * speed == null: with the network indicator switched off there is never a speed,
 * yet monitoring runs on the memory indicator, and with the network indicator on
 * the label shows the tracked transport.
 */
class LiveHeaderLabelTest {

    @Test
    fun `all indicators off shows the stopped hint`() {
        assertEquals(R.string.service_stopped, headerLabel(false, false, Transport.WIFI))
    }

    @Test
    fun `network on shows the tracked transport`() {
        assertEquals(R.string.transport_wifi, headerLabel(true, false, Transport.WIFI))
        assertEquals(R.string.transport_mobile, headerLabel(true, true, Transport.MOBILE))
        assertEquals(R.string.transport_none, headerLabel(true, false, Transport.NONE))
    }

    @Test
    fun `network on without a transport reading yet shows the measuring hint`() {
        assertEquals(R.string.notification_starting, headerLabel(true, false, null))
    }

    @Test
    fun `the overview shows only selected values whose indicator is on`() {
        val all = setOf(HeaderValue.NETWORK, HeaderValue.MEMORY, HeaderValue.CPU)
        assertEquals(listOf(HeaderValue.NETWORK, HeaderValue.MEMORY, HeaderValue.CPU), shownHeaderValues(Settings(), all))
        assertEquals(listOf(HeaderValue.CPU), shownHeaderValues(Settings(enabled = setOf(Indicator.CPU, Indicator.MEMORY)), setOf(HeaderValue.CPU)))
        assertEquals(emptyList<HeaderValue>(), shownHeaderValues(Settings(), emptySet()))
    }

    @Test
    fun `memory only shows the memory label, not the stopped hint`() {
        // The old bug: no speed meant the stopped hint even though monitoring ran.
        assertEquals(R.string.service_memory_only, headerLabel(false, true, null))
    }
}
