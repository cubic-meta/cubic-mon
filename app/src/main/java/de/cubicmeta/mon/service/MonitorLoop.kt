package de.cubicmeta.mon.service

import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.alarm.AlarmMetric
import de.cubicmeta.mon.history.Bucket
import de.cubicmeta.mon.history.GaugeHistoryRepository
import de.cubicmeta.mon.history.HistoryRepository
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.sampling.InterfaceRate
import de.cubicmeta.mon.sampling.InterfaceTrafficSampler
import de.cubicmeta.mon.sampling.LiveSeries
import de.cubicmeta.mon.history.SeriesHistoryRepository
import de.cubicmeta.mon.sampling.GaugeReading
import de.cubicmeta.mon.sampling.GaugeSample
import de.cubicmeta.mon.sampling.GaugeSampler
import de.cubicmeta.mon.sampling.LiveSpeed
import de.cubicmeta.mon.sampling.Sample
import de.cubicmeta.mon.sampling.Sampler
import de.cubicmeta.mon.sampling.SeriesSample
import de.cubicmeta.mon.sampling.SeriesSampler
import de.cubicmeta.mon.sampling.Transport
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull

/** Where the loop writes traffic samples. [HistoryRepository] is the real sink; a fake makes the loop testable on the JVM. */
interface HistorySink {
    suspend fun record(sample: Sample)
    suspend fun flush()
    suspend fun prune(nowMs: Long)
    suspend fun today(nowMs: Long): Bucket
}

/** Where the loop writes gauge samples. [GaugeHistoryRepository] is the real sink. */
interface GaugeSink {
    suspend fun record(sample: GaugeSample)
    suspend fun flush()
    suspend fun prune(nowMs: Long)
}

/** Where the loop writes series samples. [SeriesHistoryRepository] is the real sink. */
interface SeriesSink {
    suspend fun record(sample: SeriesSample)
    suspend fun flush()
    suspend fun prune(nowMs: Long)
}

/** Checks the data budgets; [de.cubicmeta.mon.budget.BudgetMonitor] is the real sink. */
interface BudgetSink {
    suspend fun check(nowMs: Long, settings: Settings)
}

/** Checks the alarms every tick; [de.cubicmeta.mon.alarm.AlarmMonitor] is the real sink. */
interface AlarmSink {
    /** [values] holds what was measured in this tick, only for indicators that are switched on. */
    suspend fun check(nowMs: Long, values: Map<AlarmMetric, Long>)
}

/** Once-a-minute upkeep of the Bluetooth recording; [de.cubicmeta.mon.bluetooth.BluetoothTracker] is the real sink. */
interface BluetoothSink {
    suspend fun everyMinute(nowMs: Long, settings: Settings)
}

/** Builds the notification for one tick. [NotificationFactory] is the real sink. */
interface NotificationSink {
    fun build(
        speed: LiveSpeed?,
        gauge: GaugeReading?,
        today: Bucket?,
        settings: Settings,
        transport: Transport,
        series: LiveSeries?,
    ): NotificationUpdate
}

/**
 * The monitoring loop: [tick] does one tick, [run] repeats it while the service lives.
 *
 * Extracted from [MonitorService] so a fake clock and fake sinks can drive it in a unit test;
 * the service supplies the real parts. Ticks every second while the screen is on and every
 * 30 s otherwise, aligned to the wall clock so the 1 s buckets get exactly one sample each,
 * flushes and prunes on their own cadence, and posts the notification only when its refresh
 * key changed.
 */
class MonitorLoop(
    private val wallClock: () -> Long,
    private val screenOn: () -> Boolean,
    private val wake: Channel<Unit>,
    private val settings: StateFlow<Settings>,
    private val sampler: Sampler,
    private val gaugeSampler: GaugeSampler,
    private val seriesSampler: SeriesSampler,
    private val history: HistorySink,
    private val gaugeHistory: GaugeSink,
    private val seriesHistory: SeriesSink,
    private val publishSpeed: (LiveSpeed) -> Unit,
    private val publishGauge: (GaugeReading) -> Unit,
    private val publishSeries: (SeriesSample) -> Unit,
    private val currentTransport: () -> Transport,
    private val notifications: NotificationSink,
    private val postNotification: suspend (NotificationUpdate) -> Unit,
    private val stopSelf: () -> Unit,
    /** Reports the delay a tick waited; lets a fake clock advance with the loop. */
    private val onDelay: (Long) -> Unit = {},
    private val budgets: BudgetSink? = null,
    /** Live per-interface rates (API 31+); null where unavailable. */
    private val interfaces: InterfaceTrafficSampler? = null,
    private val publishInterfaces: (List<InterfaceRate>) -> Unit = {},
    private val bluetooth: BluetoothSink? = null,
    private val alarms: AlarmSink? = null,
) {
    private var lastFlushMs = wallClock()
    private var lastPruneMs = 0L
    private var today: Bucket? = null
    private var lastNotificationKey: String? = null

    /** The latest value of every series, for the notification; throttled sources keep their last. */
    private val liveValues = HashMap<SeriesId, Long>()

    /**
     * The last speed reading, for the notification. The sampler skips a tick when Android hands
     * it a cached counter, and a title that loses its network part every other second jumps.
     */
    private var lastSpeed: LiveSpeed? = null

    suspend fun run() {
        while (tick()) {
            // tick() returns false only when the loop is over.
        }
    }

    /**
     * One tick. Returns false when the loop is over: with every indicator switched off there is
     * nothing to watch, so the service gives up its foreground slot and the notification goes
     * away with it.
     */
    internal suspend fun tick(): Boolean {
        val current = settings.value
        if (!current.anyIndicatorEnabled) {
            stopSelf()
            return false
        }
        // Drop a baseline that is stale, so a gap does not produce one huge sample.
        if (!current.networkEnabled) {
            sampler.reset()
            interfaces?.reset()
            lastSpeed = null
        }
        if (!current.memoryEnabled) gaugeSampler.reset()

        val interval = if (screenOn()) TICK_SCREEN_ON_MS else TICK_SCREEN_OFF_MS
        // Align to the clock so the 1 s buckets get exactly one sample each.
        val delay = tickDelayMs(wallClock(), interval)
        onDelay(delay)
        withTimeoutOrNull(delay) { wake.receive() }

        val now = wallClock()
        var speed: LiveSpeed? = null
        if (current.networkEnabled) {
            sampler.sample()?.let { sample ->
                history.record(sample)
                val measured = LiveSpeed(sample.timeMs, sample.rxBps, sample.txBps, currentTransport())
                speed = measured
                lastSpeed = measured
                publishSpeed(measured)
            }
        }
        if (current.networkEnabled && screenOn()) interfaces?.let { publishInterfaces(it.sample()) }
        var gauge: GaugeReading? = null
        if (current.memoryEnabled) {
            gaugeSampler.sample()?.let { sample ->
                gaugeHistory.record(sample)
                val snapshot = gaugeSampler.lastSnapshot
                val reading = GaugeReading(
                    timeMs = sample.timeMs,
                    memUsedKb = sample.memUsedKb,
                    memTotalKb = sample.memTotalKb,
                    androidUsedKb = sample.androidUsedKb,
                    split = sample.split,
                    swapTotalKb = snapshot?.swapTotalKb ?: 0,
                    swapUsedKb = snapshot?.swapUsedKb ?: 0,
                )
                gauge = reading
                publishGauge(reading)
            }
        }
        // Every other indicator goes through the generic series pipeline.
        val series = seriesSampler.sample(current)?.also { sample ->
            seriesHistory.record(sample)
            publishSeries(sample)
            sample.values.forEach { liveValues[it.series] = it.value }
        }
        val sampleTime = speed?.timeMs ?: gauge?.timeMs ?: series?.timeMs ?: now
        alarms?.check(sampleTime, alarmValues(speed, gauge, series, current))

        if (sampleTime - lastFlushMs >= FLUSH_INTERVAL_MS) {
            history.flush()
            gaugeHistory.flush()
            seriesHistory.flush()
            lastFlushMs = sampleTime
            today = null
        }
        if (sampleTime - lastPruneMs >= PRUNE_INTERVAL_MS) {
            history.prune(sampleTime)
            gaugeHistory.prune(sampleTime)
            seriesHistory.prune(sampleTime)
            lastPruneMs = sampleTime
            // Once a minute is plenty for a budget that moves by the day.
            if (current.networkEnabled) budgets?.check(sampleTime, current)
            bluetooth?.everyMinute(sampleTime, current)
        }
        if (screenOn()) {
            if (current.networkEnabled && today == null) today = history.today(sampleTime)
            val live = if (liveValues.isEmpty()) null else LiveSeries(sampleTime, liveValues.toMap())
            val update = notifications.build(lastSpeed, gauge, today, current, currentTransport(), live)
            // The key covers title, body and the icon text, so a change of the icon
            // content setting alone also reaches the status bar.
            if (update.key != lastNotificationKey) {
                postNotification(update)
                lastNotificationKey = update.key
            }
        }
        return true
    }

    companion object {
        /**
         * The values of this tick for the alarms. Only fresh ones: a throttled source that kept
         * its last value must not keep an alarm's timer running on an old reading.
         */
        internal fun alarmValues(speed: LiveSpeed?, gauge: GaugeReading?, series: SeriesSample?, settings: Settings): Map<AlarmMetric, Long> =
            buildMap {
                series?.values?.forEach { v -> AlarmMetric.forSeries(v.series)?.let { put(it, v.value) } }
                gauge?.let { put(AlarmMetric.RAM_USED, it.permille(settings.memoryView)) }
                speed?.let {
                    put(AlarmMetric.NET_DOWN, it.rxBps)
                    put(AlarmMetric.NET_UP, it.txBps)
                }
            }

        const val TICK_SCREEN_ON_MS = 1_000L
        const val TICK_SCREEN_OFF_MS = 30_000L
        const val FLUSH_INTERVAL_MS = 10_000L
        const val PRUNE_INTERVAL_MS = 60_000L

        /**
         * How long a tick waits: the remainder to the next [interval] boundary, so the 1 s
         * buckets get exactly one sample each. Pure so the alignment is unit testable.
         */
        internal fun tickDelayMs(nowMs: Long, intervalMs: Long): Long =
            intervalMs - nowMs % intervalMs
    }
}

// The real repositories satisfy the loop's sinks.
fun HistoryRepository.asHistorySink(): HistorySink = object : HistorySink {
    override suspend fun record(sample: Sample) = this@asHistorySink.record(sample)
    override suspend fun flush() = this@asHistorySink.flush()
    override suspend fun prune(nowMs: Long) = this@asHistorySink.prune(nowMs)
    override suspend fun today(nowMs: Long) = this@asHistorySink.today(nowMs)
}

fun GaugeHistoryRepository.asGaugeSink(): GaugeSink = object : GaugeSink {
    override suspend fun record(sample: GaugeSample) = this@asGaugeSink.record(sample)
    override suspend fun flush() = this@asGaugeSink.flush()
    override suspend fun prune(nowMs: Long) = this@asGaugeSink.prune(nowMs)
}

fun SeriesHistoryRepository.asSeriesSink(): SeriesSink = object : SeriesSink {
    override suspend fun record(sample: SeriesSample) = this@asSeriesSink.record(sample)
    override suspend fun flush() = this@asSeriesSink.flush()
    override suspend fun prune(nowMs: Long) = this@asSeriesSink.prune(nowMs)
}

/** The notification factory is the loop's notification sink. */
fun NotificationFactory.asNotificationSink(): NotificationSink = object : NotificationSink {
    override fun build(
        speed: LiveSpeed?,
        gauge: GaugeReading?,
        today: Bucket?,
        settings: Settings,
        transport: Transport,
        series: LiveSeries?,
    ): NotificationUpdate = this@asNotificationSink.build(speed, gauge, today, settings, transport, series)
}
