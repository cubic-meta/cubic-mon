package de.cubicmeta.mon.service

import de.cubicmeta.mon.NotificationValue
import de.cubicmeta.mon.util.SpeedUnit
import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationTitleTest {
    @Test
    fun `network only keeps the old shape`() {
        val title = NotificationFactory.buildTitle(
            speedText = "↓ 1.2 MB/s   ↑ 300 kB/s", memText = null,
        )
        assertEquals("↓ 1.2 MB/s   ↑ 300 kB/s", title)
    }

    @Test
    fun `enabled indicators are appended in network, memory order`() {
        val title = NotificationFactory.buildTitle("↓ 1 MB/s ↑ 2 MB/s", "RAM 41%")
        assertEquals("↓ 1 MB/s ↑ 2 MB/s  RAM 41%", title)
    }

    @Test
    fun `a disabled indicator is missing from the title`() {
        val title = NotificationFactory.buildTitle(null, "RAM 41%")
        assertEquals("RAM 41%", title)
    }

    @Test
    fun `only the first two enabled parts make the title`() {
        assertEquals("RAM 41%  BAT 78%", NotificationFactory.buildTitle(null, "RAM 41%", "BAT 78%", "CPU 45%"))
        assertEquals("↓ 1 MB/s  RAM 41%", NotificationFactory.buildTitle("↓ 1 MB/s", "RAM 41%", "BAT 78%", "CPU 45%"))
        assertEquals("↓ 1 MB/s  CPU 45%", NotificationFactory.buildTitle("↓ 1 MB/s", null, null, "CPU 45%"))
    }

    @Test
    fun `the picked values win, the order stays fixed, and nothing picked falls back`() {
        val available = linkedMapOf(
            NotificationValue.NETWORK to "NET", NotificationValue.MEMORY to "RAM",
            NotificationValue.BATTERY to "BAT", NotificationValue.CPU to "CPU",
        )
        assertEquals(listOf("NET", "CPU"), NotificationFactory.titleParts(available, setOf(NotificationValue.CPU, NotificationValue.NETWORK)).values.toList())
        assertEquals(listOf("RAM", "BAT"), NotificationFactory.titleParts(available, setOf(NotificationValue.BATTERY, NotificationValue.MEMORY)).values.toList())
        val memoryOnly = linkedMapOf<NotificationValue, String?>(NotificationValue.NETWORK to null, NotificationValue.MEMORY to "RAM", NotificationValue.BATTERY to null, NotificationValue.CPU to null)
        assertEquals(listOf("RAM"), NotificationFactory.titleParts(memoryOnly, setOf(NotificationValue.NETWORK, NotificationValue.CPU)).values.toList())
        assertEquals(NotificationFactory.TITLE_STOPPED, NotificationFactory.buildTitle(emptyMap()))
    }

    @Test
    fun `rates and percentages keep a fixed width as the numbers move`() {
        val us = java.util.Locale.US
        assertEquals("1.2 kB/s", NotificationFactory.fixedRate(1_200, SpeedUnit.BYTES, us))
        assertEquals(" 12 kB/s", NotificationFactory.fixedRate(12_000, SpeedUnit.BYTES, us))
        assertEquals("500 B/s ", NotificationFactory.fixedRate(500, SpeedUnit.BYTES, us))
        assertEquals("  0 B/s ", NotificationFactory.fixedRate(0, SpeedUnit.BYTES, us))
        assertEquals("9.6 Mb/s", NotificationFactory.fixedRate(1_200_000, SpeedUnit.BITS, us))
        assertEquals(setOf(8), listOf(0L, 5L, 999L, 12_345L, 999_999_999L).map { NotificationFactory.fixedRate(it, SpeedUnit.BYTES, us).length }.toSet())
        assertEquals("  7%", NotificationFactory.fixedPercent(7))
        assertEquals(" 79%", NotificationFactory.fixedPercent(79))
        assertEquals("100%", NotificationFactory.fixedPercent(100))
    }

    @Test
    fun `nothing enabled gives the stopped text`() {
        assertEquals(NotificationFactory.TITLE_STOPPED, NotificationFactory.buildTitle(null, null))
    }
}
