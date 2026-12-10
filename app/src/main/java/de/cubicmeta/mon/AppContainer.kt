package de.cubicmeta.mon

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import android.util.Log
import de.cubicmeta.mon.alarm.AlarmRepository
import de.cubicmeta.mon.bluetooth.BluetoothRepository
import de.cubicmeta.mon.bluetooth.BluetoothSource
import de.cubicmeta.mon.bluetooth.BluetoothTracker
import de.cubicmeta.mon.bluetooth.BtAutoConnectNotifier
import de.cubicmeta.mon.sampling.AndroidSignalReader
import de.cubicmeta.mon.sampling.BatterySource
import de.cubicmeta.mon.sampling.CpuFreqSource
import de.cubicmeta.mon.sampling.IndicatorRegistry
import de.cubicmeta.mon.sampling.InterfaceTrafficSampler
import de.cubicmeta.mon.sampling.LatencySource
import de.cubicmeta.mon.sampling.LiveInterfacesHolder
import de.cubicmeta.mon.sampling.Transport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import de.cubicmeta.mon.sampling.SignalSource
import de.cubicmeta.mon.sampling.StorageSource
import de.cubicmeta.mon.sampling.SwapSource
import de.cubicmeta.mon.sampling.ThermalSource
import de.cubicmeta.mon.usage.AppUsageRepository
import de.cubicmeta.mon.sampling.LiveSeriesHolder
import de.cubicmeta.mon.sampling.ScreenOnSource
import de.cubicmeta.mon.sampling.SeriesSampler
import de.cubicmeta.mon.history.GaugeHistoryRepository
import de.cubicmeta.mon.history.HistoryBackup
import de.cubicmeta.mon.history.HistoryRepository
import de.cubicmeta.mon.history.IndicatorOffRepository
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import de.cubicmeta.mon.history.SeriesHistoryRepository
import de.cubicmeta.mon.history.db.AppDatabase
import de.cubicmeta.mon.sampling.GaugeHolder
import de.cubicmeta.mon.sampling.GaugeSampler
import de.cubicmeta.mon.sampling.LiveSpeedHolder
import de.cubicmeta.mon.sampling.MemoryGaugeSource
import de.cubicmeta.mon.sampling.Sampler
import de.cubicmeta.mon.sampling.TrafficStatsSource
import de.cubicmeta.mon.sampling.TransportTracker
import de.cubicmeta.mon.sampling.WifiNameSource
import java.util.TimeZone

/** Manual dependency wiring; one instance per process. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val wallClock: () -> Long = System::currentTimeMillis
    private val zoneOffsetOf: (Long) -> Long = { TimeZone.getDefault().getOffset(it).toLong() }

    private val database = AppDatabase.create(context)
    val history = HistoryRepository(database.bucketDao(), wallClock, zoneOffsetOf)
    val liveSpeed = LiveSpeedHolder()
    val gauge = GaugeHolder()
    val gaugeHistory = GaugeHistoryRepository(database.gaugeBucketDao(), wallClock, zoneOffsetOf)
    val seriesHistory = SeriesHistoryRepository(database.seriesBucketDao(), wallClock, zoneOffsetOf)
    val settings = SettingsRepository(context)

    /** The versionName, for the history file and the speed test's User-Agent. */
    val appVersion: String = appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName ?: "?"

    /** Export and import of the whole history; flushes the pending samples before an export. */
    val historyBackup = HistoryBackup(
        database,
        flushAll = {
            history.flush()
            gaugeHistory.flush()
            seriesHistory.flush()
        },
        appVersion = appVersion,
        clock = wallClock,
    )
    val alarms = AlarmRepository(database.alarmDao())
    /** Results of the manually started speed tests. */
    val speedTests = database.speedTestDao()

    val bluetoothHistory = BluetoothRepository(database.bluetoothDao(), wallClock)
    val bluetooth = BluetoothTracker(
        appContext, bluetoothHistory, wallClock,
        BtAutoConnectNotifier(appContext) { settings.btNoAutoConnect.first() },
    )
    val transport = TransportTracker(context.getSystemService(ConnectivityManager::class.java))
    val wifiName = WifiNameSource(context)

    fun newSampler() = Sampler(TrafficStatsSource(), wallClock, SystemClock::elapsedRealtime)

    fun newGaugeSampler() = GaugeSampler(MemoryGaugeSource(appContext), wallClock, SystemClock::elapsedRealtime)

    /** Set by the service; sources read it instead of asking the system each tick. */
    @Volatile
    var screenOn: Boolean = true

    val liveSeries = LiveSeriesHolder()
    val liveInterfaces = LiveInterfacesHolder()

    fun newInterfaceSampler(): InterfaceTrafficSampler? = InterfaceTrafficSampler.android(transport, SystemClock::elapsedRealtime)

    /** Where the latency probe connects to; the service keeps it in step with the settings. */
    @Volatile
    var latencyTarget: Pair<String, Int> = LatencySource.DEFAULT_HOST to LatencySource.DEFAULT_PORT

    private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** When indicators were off; kept in step with the switches for as long as the process lives. */
    val offPeriods = IndicatorOffRepository(database.indicatorOffDao(), wallClock).also { repo ->
        processScope.launch {
            settings.settings.map { it.enabled }.distinctUntilChanged().collect { enabled ->
                runCatching { repo.sync(enabled) }.onFailure { Log.w("cubic-mon", "recording off periods failed", it) }
            }
        }
    }
    val appUsage = AppUsageRepository(appContext)

    /** The sources behind every indicator except network and memory, once per process. */
    val registry = IndicatorRegistry(
        listOf(
            BatterySource.android(appContext),
            CpuFreqSource(),
            ThermalSource.android(appContext),
            SwapSource.android(appContext) { gauge.reading.value },
            StorageSource.android(),
            SignalSource(AndroidSignalReader(appContext, transport)),
            ScreenOnSource { screenOn },
            LatencySource(
                scope = processScope,
                target = { latencyTarget },
                online = { screenOn && transport.current() != Transport.NONE },
                elapsedClock = SystemClock::elapsedRealtime,
            ),
            BluetoothSource.of(bluetooth),
        ),
    )

    fun newSeriesSampler() = SeriesSampler(
        registry, wallClock, SystemClock::elapsedRealtime,
        onError = { source, error -> Log.w("cubic-mon", "source ${source.indicator} failed", error) },
    )
}
