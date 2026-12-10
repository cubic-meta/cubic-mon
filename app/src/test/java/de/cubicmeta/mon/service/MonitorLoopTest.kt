package de.cubicmeta.mon.service

import de.cubicmeta.mon.IconContent
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.alarm.AlarmMetric
import de.cubicmeta.mon.history.Bucket
import de.cubicmeta.mon.history.Tier
import de.cubicmeta.mon.sampling.GaugeReading
import de.cubicmeta.mon.sampling.GaugeSample
import de.cubicmeta.mon.sampling.GaugeSampler
import de.cubicmeta.mon.sampling.GaugeSnapshot
import de.cubicmeta.mon.sampling.IndicatorRegistry
import de.cubicmeta.mon.sampling.LiveSeries
import de.cubicmeta.mon.sampling.ScreenOnSource
import de.cubicmeta.mon.sampling.SeriesSample
import de.cubicmeta.mon.sampling.SeriesSampler
import de.cubicmeta.mon.sampling.LiveSpeed
import de.cubicmeta.mon.sampling.Sample
import de.cubicmeta.mon.sampling.Sampler
import de.cubicmeta.mon.sampling.TrafficSnapshot
import de.cubicmeta.mon.sampling.Transport
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tick loop driven by a fake clock and fake sinks. Pins the behaviour that was untestable
 * while the loop lived inside the service: the clock alignment of the ticks, the 10 s flush and
 * 60 s prune cadence, the indicator gating, the self-stop when every indicator is off, the
 * notification-skip logic and the transport in the body.
 */
class MonitorLoopTest {
    private val startMs = 1_000_000L

    /** Wall clock that only moves when the loop reports the delay of its next tick. */
    private class FakeClock(start: Long) {
        var now = start
            private set
        val delays = mutableListOf<Long>()

        operator fun invoke(): Long = now

        fun advance(ms: Long) {
            delays += ms
            now += ms
        }

        /** Move the clock without recording a loop delay — for test setup only. */
        fun jump(ms: Long) {
            now += ms
        }
    }

    private class RecordingHistory : HistorySink {
        val recorded = mutableListOf<Sample>()
        var flushes = 0
        var prunes = 0
        var todayReads = 0
        override suspend fun record(sample: Sample) { recorded += sample }
        override suspend fun flush() { flushes++ }
        override suspend fun prune(nowMs: Long) { prunes++ }
        override suspend fun today(nowMs: Long): Bucket = Bucket(Tier.DAY, nowMs).also { todayReads++ }
    }

    private class RecordingGauge : GaugeSink {
        val recorded = mutableListOf<GaugeSample>()
        var flushes = 0
        var prunes = 0
        override suspend fun record(sample: GaugeSample) { recorded += sample }
        override suspend fun flush() { flushes++ }
        override suspend fun prune(nowMs: Long) { prunes++ }
    }

    private class RecordingSeries : SeriesSink {
        val recorded = mutableListOf<SeriesSample>()
        var flushes = 0
        var prunes = 0
        override suspend fun record(sample: SeriesSample) { recorded += sample }
        override suspend fun flush() { flushes++ }
        override suspend fun prune(nowMs: Long) { prunes++ }
    }

    private class RecordingBudgets : BudgetSink {
        var checks = 0
        override suspend fun check(nowMs: Long, settings: Settings) { checks++ }
    }

    private class RecordingAlarms : AlarmSink {
        val checks = mutableListOf<Map<AlarmMetric, Long>>()
        override suspend fun check(nowMs: Long, values: Map<AlarmMetric, Long>) { checks += values }
    }

    /** Builds the real refresh key from the tick's values, so the key logic is exercised for real. */
    private class RecordingNotifications : NotificationSink {
        val built = mutableListOf<NotificationUpdate>()
        override fun build(
            speed: LiveSpeed?,
            gauge: GaugeReading?,
            today: Bucket?,
            settings: Settings,
            transport: Transport,
            series: LiveSeries?,
        ): NotificationUpdate {
            val iconText = NotificationFactory.iconText(
                NotificationFactory.iconValue(speed, gauge, settings, series), settings,
            ).toString()
            val title = NotificationFactory.buildTitle(
                speedText = if (settings.networkEnabled && speed != null) "↓ ${speed.rxBps}" else null,
                memText = if (settings.memoryEnabled && gauge != null) "RAM ${gauge.memPermille}" else null,
            )
            return NotificationUpdate(
                notification = null,
                key = NotificationFactory.refreshKey(iconText, title, transport.name),
            ).also { built += it }
        }
    }

    /** A sink whose key the test controls, to exercise the skip logic in isolation. */
    private class StubNotifications(var key: String) : NotificationSink {
        override fun build(
            speed: LiveSpeed?,
            gauge: GaugeReading?,
            today: Bucket?,
            settings: Settings,
            transport: Transport,
            series: LiveSeries?,
        ) = NotificationUpdate(notification = null, key = key)
    }

    private inner class Harness(
        val settings: Settings,
        private val trafficPerTick: Long,
        val notifications: NotificationSink,
    ) {
        val clock = FakeClock(startMs)
        val settingsFlow = MutableStateFlow(settings)
        val history = RecordingHistory()
        val gaugeHistory = RecordingGauge()
        val seriesHistory = RecordingSeries()
        val budgets = RecordingBudgets()
        val alarms = RecordingAlarms()
        val published = mutableListOf<SeriesSample>()
        val posts = mutableListOf<NotificationUpdate>()
        val wake = Channel<Unit>(Channel.CONFLATED)
        var screenOn = true
        var stopped = 0
        private var rx = 0L
        private var tx = 0L

        /** True simulates Android handing back a cached, unchanged counter. */
        var holdCounters = false

        private val sampler = Sampler(
            source = {
                if (!holdCounters) {
                    rx += trafficPerTick
                    tx += trafficPerTick / 2
                }
                TrafficSnapshot(totalRx = rx, totalTx = tx, mobileRx = 0, mobileTx = 0)
            },
            wallClock = { clock() },
            elapsedClock = { clock() },
        )
        private val gaugeSampler = GaugeSampler(
            source = { GaugeSnapshot(memTotalKb = 1_000_000, memAvailableKb = 500_000) },
            wallClock = { clock() },
            elapsedClock = { clock() },
        )

        private val seriesSampler = SeriesSampler(
            IndicatorRegistry(listOf(ScreenOnSource { screenOn })),
            wallClock = { clock() },
            elapsedClock = { clock() },
        )

        val loop = MonitorLoop(
            wallClock = { clock() },
            screenOn = { screenOn },
            wake = wake,
            settings = settingsFlow,
            sampler = sampler,
            gaugeSampler = gaugeSampler,
            seriesSampler = seriesSampler,
            history = history,
            gaugeHistory = gaugeHistory,
            seriesHistory = seriesHistory,
            publishSpeed = {},
            publishGauge = {},
            publishSeries = { published += it },
            currentTransport = { Transport.WIFI },
            notifications = notifications,
            postNotification = { posts += it },
            stopSelf = { stopped++ },
            // The loop tells us how long it waits; the fake clock jumps that far, which is
            // exactly what a real tick does.
            onDelay = { delay -> wake.trySend(Unit); clock.advance(delay) },
            budgets = budgets,
            alarms = alarms,
        )
    }

    private fun harness(
        settings: Settings = Settings(),
        trafficPerTick: Long = 1_000L,
        notifications: NotificationSink = StubNotifications("key-0"),
    ) = Harness(settings, trafficPerTick, notifications)

    @Test
    fun `tick delay aligns to the interval boundary`() {
        assertEquals(1_000L, MonitorLoop.tickDelayMs(1_000_000L, 1_000L))
        assertEquals(999L, MonitorLoop.tickDelayMs(1_000_001L, 1_000L))
        assertEquals(30_000L, MonitorLoop.tickDelayMs(990_000L, 30_000L))
        assertEquals(1L, MonitorLoop.tickDelayMs(1_000_019_999L, 30_000L))
    }

    @Test
    fun `stops itself and ends the loop when every indicator is off`() = runTest {
        val h = harness(Settings(enabled = emptySet()))
        assertEquals(false, h.loop.tick())
        assertEquals(1, h.stopped)
        assertTrue(h.history.recorded.isEmpty())
        assertTrue(h.gaugeHistory.recorded.isEmpty())
        assertTrue(h.posts.isEmpty())
    }

    @Test
    fun `run returns after the indicators are all off`() = runTest {
        val h = harness()
        // The loop stops itself on the tick where the setting says "nothing enabled".
        h.settingsFlow.value = Settings(enabled = emptySet())
        h.loop.run()
        assertEquals(1, h.stopped)
    }

    @Test
    fun `records one sample per tick for each enabled indicator`() = runTest {
        val h = harness()
        repeat(5) { h.loop.tick() }
        // The first network tick only lays down the counter baseline, so it yields no sample;
        // the gauge has no baseline and reports from the first tick on.
        assertEquals(4, h.history.recorded.size)
        assertEquals(5, h.gaugeHistory.recorded.size)
        assertEquals(listOf(1_000L, 1_000L, 1_000L, 1_000L, 1_000L), h.clock.delays)
    }

    @Test
    fun `every sample lands on a second boundary`() = runTest {
        val h = harness()
        h.clock.jump(1) // 1 ms past a second boundary
        repeat(3) { h.loop.tick() }
        val times = h.gaugeHistory.recorded.map { it.timeMs }
        assertTrue(times.all { it % 1_000 == 0L })
        assertEquals(listOf(startMs + 1_000, startMs + 2_000, startMs + 3_000), times)
        // The aligned first wait is the remainder to the boundary, not a full interval.
        assertEquals(999L, h.clock.delays.first())
    }

    @Test
    fun `flush runs on its 10 s cadence and prune on its 60 s cadence`() = runTest {
        val h = harness()
        repeat(120) { h.loop.tick() }
        assertEquals(119, h.history.recorded.size)
        assertEquals(120, h.gaugeHistory.recorded.size)
        assertEquals(12, h.history.flushes)
        assertEquals(12, h.gaugeHistory.flushes)
        assertEquals(12, h.seriesHistory.flushes)
        // Pruning starts on the first tick (nothing pruned yet) and repeats every 60 s, so
        // 120 one-second ticks prune at +1 s and +61 s — the third would need +121 s.
        assertEquals(2, h.history.prunes)
        assertEquals(2, h.gaugeHistory.prunes)
        assertEquals(2, h.seriesHistory.prunes)
    }

    @Test
    fun `budgets are checked on the prune cadence, only with the network indicator on`() = runTest {
        val h = harness()
        repeat(120) { h.loop.tick() }
        assertEquals(2, h.budgets.checks)
        val memoryOnly = harness(Settings(enabled = setOf(Indicator.MEMORY)))
        repeat(120) { memoryOnly.loop.tick() }
        assertEquals(0, memoryOnly.budgets.checks)
    }

    @Test
    fun `series sources are sampled every tick and published live`() = runTest {
        val h = harness()
        repeat(3) { h.loop.tick() }
        assertEquals(3, h.seriesHistory.recorded.size)
        assertEquals(3, h.published.size)
        assertEquals(1_000, h.published.last().values.single().value)
        assertEquals(1_000, h.seriesHistory.recorded.last().elapsedMs)
    }

    @Test
    fun `a disabled series indicator is not sampled or published`() = runTest {
        val h = harness(Settings(enabled = setOf(Indicator.NETWORK, Indicator.MEMORY)))
        repeat(3) { h.loop.tick() }
        assertTrue(h.seriesHistory.recorded.isEmpty())
        assertTrue(h.published.isEmpty())
    }

    @Test
    fun `screen off ticks every 30 s and builds no notification`() = runTest {
        val h = harness(notifications = RecordingNotifications())
        h.screenOn = false
        h.clock.jump(20_000) // startMs is not a 30 s multiple; align to the grid first
        repeat(4) { h.loop.tick() }
        assertEquals(listOf(30_000L, 30_000L, 30_000L, 30_000L), h.clock.delays)
        assertEquals(3, h.history.recorded.size)
        assertTrue((h.notifications as RecordingNotifications).built.isEmpty())
        assertTrue(h.posts.isEmpty())
    }

    @Test
    fun `a disabled indicator is not sampled`() = runTest {
        val h = harness(Settings(enabled = setOf(Indicator.MEMORY)))
        repeat(3) { h.loop.tick() }
        assertTrue(h.history.recorded.isEmpty())
        assertEquals(3, h.gaugeHistory.recorded.size)
    }

    @Test
    fun `notification is posted only when the refresh key changes`() = runTest {
        val stub = StubNotifications("key-0")
        val h = harness(notifications = stub)
        h.loop.tick()
        h.loop.tick()
        assertEquals(1, h.posts.size)
        // A changed key — e.g. the icon content setting switched — forces a new post.
        stub.key = "key-1"
        h.loop.tick()
        assertEquals(2, h.posts.size)
    }

    @Test
    fun `a held-back counter reading keeps the last speed in the notification`() = runTest {
        val h = harness(notifications = RecordingNotifications())
        h.loop.tick() // baseline only
        h.loop.tick() // first speed
        val withSpeed = h.posts.last().key
        assertTrue(withSpeed.contains("↓ 1000"))
        h.holdCounters = true
        h.loop.tick() // the sampler holds this reading back
        // The title must not lose its network part: same key, so nothing is even re-posted.
        assertEquals(withSpeed, h.posts.last().key)
        assertEquals(2, h.posts.size)
    }

    @Test
    fun `the today total is read once and re-read after a flush`() = runTest {
        val h = harness()
        repeat(12) { h.loop.tick() }
        // Tick 1 reads it, the ticks up to the 10 s flush reuse the cached bucket, the flush
        // clears the cache and the next tick reads it again.
        assertEquals(2, h.history.todayReads)
    }

    @Test
    fun `the body names the tracked transport, not the offline label`() = runTest {
        val h = harness(notifications = RecordingNotifications())
        h.loop.tick()
        assertTrue(h.posts.single().key.contains(Transport.WIFI.name))
    }

    @Test
    fun `memory-only monitoring posts a notification with the memory content`() = runTest {
        val h = harness(
            settings = Settings(enabled = setOf(Indicator.MEMORY)),
            notifications = RecordingNotifications(),
        )
        h.loop.tick()
        val built = (h.notifications as RecordingNotifications).built.single()
        assertTrue(built.key.contains("RAM"))
        assertEquals(1, h.gaugeHistory.recorded.size)
        assertTrue(h.history.recorded.isEmpty())
    }

    @Test
    fun `switching the icon content alone reaches the notification key`() = runTest {
        val h = harness(notifications = RecordingNotifications())
        h.loop.tick()
        val firstKey = h.posts.single().key
        h.settingsFlow.value = Settings(iconContent = IconContent.MEMORY)
        h.loop.tick()
        assertEquals(2, h.posts.size)
        assertTrue(h.posts.last().key != firstKey)
    }

    @Test
    fun `alarms get the values of every tick`() = runTest {
        val h = harness()
        repeat(2) { h.loop.tick() }
        assertEquals(2, h.alarms.checks.size)
        // No speed on the first tick, which only lays down the counter baseline.
        assertEquals(setOf(AlarmMetric.RAM_USED, AlarmMetric.SCREEN_ON), h.alarms.checks[0].keys)
        val second = h.alarms.checks[1]
        assertEquals(500L, second[AlarmMetric.RAM_USED])
        assertEquals(1_000L, second[AlarmMetric.SCREEN_ON])
        assertEquals(1_000L, second[AlarmMetric.NET_DOWN])
        assertEquals(500L, second[AlarmMetric.NET_UP])
    }

    @Test
    fun `alarms get no values of switched off indicators`() = runTest {
        val h = harness(Settings(enabled = setOf(Indicator.SCREEN)))
        repeat(2) { h.loop.tick() }
        assertEquals(setOf(AlarmMetric.SCREEN_ON), h.alarms.checks[1].keys)
    }
}
