package de.cubicmeta.mon.service

import android.app.Notification
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import de.cubicmeta.mon.IconContent
import de.cubicmeta.mon.R
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.NotificationValue
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.budget.BudgetPeriod
import de.cubicmeta.mon.budget.BudgetScope
import de.cubicmeta.mon.budget.BudgetStatus
import de.cubicmeta.mon.history.Bucket
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.history.Tier
import de.cubicmeta.mon.sampling.LiveSeries
import de.cubicmeta.mon.sampling.GaugeReading
import de.cubicmeta.mon.sampling.LiveSpeed
import de.cubicmeta.mon.sampling.Transport
import de.cubicmeta.mon.util.SpeedUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The whole notification for one tick, built against the real resources. Covers the title
 * composition per enabled indicator, the transport in the body (it comes from the tracked
 * transport, not from the speed reading), the today line, and the refresh key that drives the
 * notify() skip. Runs on the JVM via Robolectric.
 */
@RunWith(AndroidJUnit4::class)
// Pinned so the test runs on the android-all image the JDK 17 toolchain can load.
@Config(sdk = [34])
class NotificationFactoryBuildTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val factory = NotificationFactory(context)

    private fun speed(rxBps: Long = 1_000_000, txBps: Long = 200_000) =
        LiveSpeed(1_000L, rxBps, txBps, Transport.WIFI)

    private fun gauge(permille: Long = 410) =
        GaugeReading(1_000L, memUsedKb = permille * 1_000, memTotalKb = 1_000_000)

    private fun today(rx: Long = 5_000_000, tx: Long = 1_000_000) =
        Bucket(Tier.DAY, 0, rxOther = rx, txOther = tx)

    private fun Notification.title() = extras?.getCharSequence(Notification.EXTRA_TITLE).toString()

    private fun Notification.body() = extras?.getCharSequence(Notification.EXTRA_TEXT).toString()

    @Test
    fun `a budget warning names the scope, the percentage and the figures`() {
        val status = BudgetStatus(BudgetScope.MOBILE, BudgetPeriod.MONTH, 0, 86_400_000L * 30, usedBytes = 4_200_000_000, limitBytes = 5_000_000_000)
        val notification = factory.budgetWarning(status, 80)
        assertEquals("Mobile data: 84 % of the monthly budget", notification.title())
        assertTrue(notification.body().startsWith("4.2 GB of 5.0 GB used"))
        assertEquals(101, NotificationFactory.budgetNotificationId(status))
        assertEquals(102, NotificationFactory.budgetNotificationId(status.copy(scope = BudgetScope.WIFI, period = BudgetPeriod.DAY)))
    }

    @Test
    fun `with the live values off the notification is the static minimal one`() {
        val update = factory.build(speed(), gauge(), today(), Settings(liveNotification = false), Transport.WIFI)
        val notification = update.notification!!
        assertEquals(NotificationFactory.MINIMAL_CHANNEL_ID, notification.channelId)
        assertEquals("Monitoring in the background", notification.title())
        assertEquals(NotificationFactory.MINIMAL_KEY, update.key)
        // Other values must not change the key, or the loop would re-post it every tick.
        val other = factory.build(speed(rxBps = 1), gauge(permille = 1), null, Settings(liveNotification = false), Transport.MOBILE)
        assertEquals(update.key, other.key)
        val live = factory.build(speed(), gauge(), today(), Settings(), Transport.WIFI)
        assertEquals(NotificationFactory.CHANNEL_ID, live.notification!!.channelId)
        assertTrue(live.key != update.key)
    }

    @Test
    fun `with the lock screen values off the notification is secret`() {
        val shown = factory.build(speed(), gauge(), today(), Settings(), Transport.WIFI)
        assertEquals(Notification.VISIBILITY_PUBLIC, shown.notification!!.visibility)

        val hidden = factory.build(speed(), gauge(), today(), Settings(lockScreenValues = false), Transport.WIFI)
        val notification = hidden.notification!!
        // Not PRIVATE: that still shows everything unless the user hid sensitive content.
        assertEquals(Notification.VISIBILITY_SECRET, notification.visibility)
        assertEquals(notification.title(), shown.notification!!.title())
        // Switching it must re-post the notification even though the values did not change.
        assertTrue(hidden.key != shown.key)
    }

    @Test
    fun `network and memory both on shows both parts`() {
        val both = Settings(notificationValues = setOf(NotificationValue.NETWORK, NotificationValue.MEMORY))
        val update = factory.build(speed(), gauge(), today(), both, Transport.WIFI)
        val title = update.notification!!.title()
        assertTrue(title.contains("↓"))
        assertTrue(title.contains("↑"))
        assertTrue(title.contains("RAM  41%"))
    }

    @Test
    fun `battery and cpu parts come from the live series`() {
        val series = LiveSeries(1_000L, mapOf(SeriesId.BATTERY_LEVEL to 78L, SeriesId.BATTERY_CHARGING to 1_000L, SeriesId.CPU_FREQ_PERMILLE to 455L))
        // The default picks network and CPU.
        val full = factory.build(speed(), gauge(), today(), Settings(), Transport.WIFI, series).notification!!.title()
        assertTrue(full.contains("↓") && full.endsWith("CPU  46%") && !full.contains("RAM") && !full.contains("BAT"))
        val withBattery = factory.build(
            speed(), null, today(),
            Settings(notificationValues = setOf(NotificationValue.NETWORK, NotificationValue.BATTERY)), Transport.WIFI, series,
        )
        assertTrue(withBattery.notification!!.title().endsWith("BAT  78%⚡"))
        // None of the picked values is available (network off, no series): the available ones stand in.
        val fallback = factory.build(null, gauge(), today(), Settings(enabled = setOf(Indicator.MEMORY)), Transport.WIFI, null)
        assertEquals("RAM  41%", fallback.notification!!.title())
    }

    @Test
    fun `memory only shows the memory part, not the stopped title`() {
        val update = factory.build(
            speed = null,
            gauge = gauge(),
            today = null,
            settings = Settings(enabled = setOf(Indicator.MEMORY)),
            transport = Transport.WIFI,
        )
        assertEquals("RAM  41%", update.notification!!.title())
    }

    @Test
    fun `all indicators off shows the stopped title`() {
        val update = factory.build(
            speed = null, gauge = null, today = null,
            settings = Settings(enabled = emptySet()),
            transport = Transport.NONE,
        )
        assertEquals(NotificationFactory.TITLE_STOPPED, update.notification!!.title())
    }

    @Test
    fun `the body names the tracked transport even without a speed reading`() {
        // With the network indicator off there is no speed, yet the transport is
        // tracked, so the body must not fall back to "Offline".
        val update = factory.build(
            speed = null,
            gauge = gauge(),
            today = today(),
            settings = Settings(enabled = setOf(Indicator.MEMORY)),
            transport = Transport.WIFI,
        )
        val text = update.notification!!.body()
        assertTrue(text.contains(context.getString(R.string.transport_wifi)))
        assertTrue(text.contains("Today"))
    }

    @Test
    fun `the body shows the transport alone when no today row exists yet`() {
        val update = factory.build(
            speed = speed(), gauge(), today = null,
            settings = Settings(), transport = Transport.MOBILE,
        )
        assertEquals(context.getString(R.string.transport_mobile), update.notification!!.body())
    }

    @Test
    fun `the key covers title, body and icon`() {
        val a = factory.build(speed(), gauge(), today(), Settings(), Transport.WIFI)
        val b = factory.build(speed(), gauge(), today(), Settings(), Transport.WIFI)
        assertEquals(a.key, b.key)
        // Only the icon content changes: the key must change so the status bar refreshes.
        val c = factory.build(speed(), gauge(), today(), Settings(iconContent = IconContent.MEMORY), Transport.WIFI)
        assertTrue(a.key != c.key)
        // Only the body changes (new today totals): the key must change too.
        val d = factory.build(speed(), gauge(), today(rx = 9_000_000), Settings(), Transport.WIFI)
        assertTrue(a.key != d.key)
        // Only the transport changes (Wi-Fi to mobile): the key must change too.
        val e = factory.build(speed(), gauge(), today(), Settings(), Transport.MOBILE)
        assertTrue(a.key != e.key)
    }

    @Test
    fun `the icon shows a rate for the network contents and a percentage for memory`() {
        val network = NotificationFactory.iconText(
            NotificationFactory.iconValue(speed(rxBps = 1_000_000, txBps = 0), gauge(), Settings()),
            Settings(),
        )
        assertEquals("1.0 MB/s", network.toString())
        val memory = NotificationFactory.iconText(
            NotificationFactory.iconValue(speed(), gauge(permille = 410), Settings(iconContent = IconContent.MEMORY)),
            Settings(iconContent = IconContent.MEMORY),
        )
        assertEquals("41 %", memory.toString())
    }

    @Test
    fun `a memory icon falls back to the total rate while the memory indicator is off`() {
        // The status bar must not show a permanent 0 % for a switched-off metric.
        val settings = Settings(iconContent = IconContent.MEMORY, enabled = setOf(Indicator.NETWORK))
        val text = NotificationFactory.iconText(
            NotificationFactory.iconValue(speed(rxBps = 600_000, txBps = 400_000), null, settings),
            settings,
        )
        assertEquals("1.0 MB/s", text.toString())
    }

    @Test
    fun `a network icon falls back to the memory percentage while the network indicator is off`() {
        val settings = Settings(iconContent = IconContent.DOWNLOAD, enabled = setOf(Indicator.MEMORY))
        val text = NotificationFactory.iconText(
            NotificationFactory.iconValue(null, gauge(permille = 410), settings),
            settings,
        )
        assertEquals("41 %", text.toString())
    }

    @Test
    fun `the icon of a built notification follows the fallback too`() {
        val settings = Settings(iconContent = IconContent.MEMORY, enabled = setOf(Indicator.NETWORK))
        val update = factory.build(speed(rxBps = 600_000, txBps = 400_000), null, today(), settings, Transport.WIFI)
        assertTrue(update.key.startsWith("1.0 MB/s\n"))
    }

    @Test
    fun `the bits unit reaches the title`() {
        val settings = Settings(unit = SpeedUnit.BITS)
        val update = factory.build(speed(rxBps = 1_000_000, txBps = 0), null, null, settings, Transport.WIFI)
        assertTrue(update.notification!!.title().contains("8.0 Mb/s"))
    }

    @Test
    fun `the initial placeholder shows the measuring hint`() {
        val initial = factory.initial()
        assertEquals(context.getString(R.string.notification_starting), initial.title())
    }
}
