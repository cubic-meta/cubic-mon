package de.cubicmeta.mon.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import android.net.Uri
import de.cubicmeta.mon.history.HistoryBackup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.cubicmeta.mon.AppPage
import de.cubicmeta.mon.Budgets
import de.cubicmeta.mon.HeaderValue
import de.cubicmeta.mon.NotificationValue
import de.cubicmeta.mon.alarm.Alarm
import de.cubicmeta.mon.bluetooth.BluetoothLive
import de.cubicmeta.mon.bluetooth.BluetoothStats
import de.cubicmeta.mon.budget.BudgetEvaluator
import de.cubicmeta.mon.history.db.BtBattery
import de.cubicmeta.mon.history.db.BtDevice
import de.cubicmeta.mon.history.db.BtSession
import de.cubicmeta.mon.budget.BudgetStatus
import de.cubicmeta.mon.usage.AppUsageResult
import de.cubicmeta.mon.usage.UsageAccess
import de.cubicmeta.mon.usage.UsagePeriod
import de.cubicmeta.mon.usage.UsageTransport
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import java.time.ZoneId
import de.cubicmeta.mon.IconContent
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.history.SeriesBucket
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.sampling.Availability
import de.cubicmeta.mon.sampling.CpuCluster
import de.cubicmeta.mon.sampling.CpuFreqSource
import kotlinx.coroutines.flow.flowOf
import de.cubicmeta.mon.MemoryView
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.ThemeMode
import de.cubicmeta.mon.container
import de.cubicmeta.mon.history.Bucket
import de.cubicmeta.mon.service.MonitorService
import de.cubicmeta.mon.util.SpeedUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import de.cubicmeta.mon.history.db.SpeedTestEntity
import de.cubicmeta.mon.sampling.Transport
import de.cubicmeta.mon.speedtest.LibreSpeedServer
import de.cubicmeta.mon.sampling.WifiNameSource
import de.cubicmeta.mon.speedtest.SpeedTestEngine
import de.cubicmeta.mon.speedtest.SpeedTestPhase
import de.cubicmeta.mon.speedtest.SpeedTestProgress
import de.cubicmeta.mon.speedtest.SpeedTestProvider
import de.cubicmeta.mon.speedtest.SpeedTestTarget
import de.cubicmeta.mon.speedtest.SpeedTestTransport
import de.cubicmeta.mon.speedtest.UrlConnectionHttp

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val container = application.container
    private val app = application

    val live = container.liveSpeed.speed
    val gauge = container.gauge.reading
    val liveSeries = container.liveSeries.latest
    val liveInterfaces = container.liveInterfaces.rates

    /** Whether the device can deliver [indicator]; drives the settings switch and the pages. */
    fun availability(indicator: Indicator): Availability = container.registry.availability(indicator)
    val settings: StateFlow<Settings> = container.settings.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Settings())

    /** True while at least one indicator is switched on; only then does the service run. */
    fun indicatorsEnabled(): Boolean = settings.value.anyIndicatorEnabled

    /** The stored theme choice; null until it is read, so the app never flashes the wrong colours. */
    val themeMode: StateFlow<ThemeMode?> = container.settings.settings
        .map { it.themeMode }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * Whether the setup assistant is shown; null until the stored decision is read. An update from
     * a version without the assistant stores "done" right away, so it is never offered there.
     */
    val showOnboarding: StateFlow<Boolean?> = container.settings.onboardingDone
        .map { stored ->
            val updated = stored == null && isUpdatedInstall(app)
            if (updated) container.settings.setOnboardingDone(true)
            needsOnboarding(stored, updated)
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * Called when the assistant opens. Features that need a permission start switched off: the
     * Bluetooth indicator is on by default, so without the grant it is switched off here and only
     * comes back when the user switches it on and grants access.
     */
    fun beginOnboarding() = viewModelScope.launch {
        if (!hasBluetoothPermission()) container.settings.setIndicatorEnabled(Indicator.BLUETOOTH, false)
    }

    fun finishOnboarding() = viewModelScope.launch { container.settings.setOnboardingDone(true) }

    fun restartOnboarding() = viewModelScope.launch { container.settings.setOnboardingDone(false) }

    /** Switches the Bluetooth indicator on after the permission was granted and starts recording. */
    fun enableBluetooth() = viewModelScope.launch {
        container.settings.setIndicatorEnabled(Indicator.BLUETOOTH, true)
        container.bluetooth.sync(true)
        MonitorService.start(app)
    }

    private fun hasBluetoothPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /** The page the app opens on, from the stored settings (not the defaults). */
    suspend fun startPage(): AppPage = container.settings.settings.first().startPage

    val range = MutableStateFlow(HistoryRange.FIVE_MINUTES)
    val filter = MutableStateFlow(NetworkFilter.ALL)

    /** The visible page; null until the stored start page is known. Lives here so [history] loads only its series. */
    val page = MutableStateFlow<AppPage?>(null)

    val history: StateFlow<HistoryState?> = combine(range, page) { r, p -> r to p }
        .flatMapLatest { (r, p) ->
            val tier = r.tier
            // The persisted query starts a bit early; the ticker below trims it to a sliding window.
            val queryFrom = r.durationMs?.let { container.wallClock() - it - tier.bucketMs } ?: 0L
            val network = if (p == AppPage.NETWORK) container.history.observe(tier, queryFrom) else flowOf(emptyList())
            val gauge = if (p == AppPage.MEMORY) container.gaugeHistory.observe(tier, queryFrom) else flowOf(emptyList())
            // A series that is not kept at the range's tier (battery is 10 s at the finest) is
            // read from its own finest tier instead; the chart maps bucket starts to slots by time.
            val byTier = seriesFor(p).groupBy { if (it.finestTier.ordinal > tier.ordinal) it.finestTier else tier }
            val seriesFlows = byTier.map { (t, ids) ->
                container.seriesHistory.observe(ids.toSet(), t, queryFrom - (t.bucketMs - tier.bucketMs))
            }
            val series = if (seriesFlows.isEmpty()) {
                flowOf(emptyMap())
            } else {
                combine(seriesFlows) { maps -> maps.fold(emptyMap<SeriesId, List<SeriesBucket>>()) { acc, m -> acc + m } }
            }
            val off = container.offPeriods.observe(queryFrom)
            combine(network, gauge, series, off, ticker(tierBucketTicker(r))) { buckets, gaugeBuckets, seriesBuckets, offPeriods, now ->
                val windowStart = r.durationMs?.let { now - it } ?: buckets.firstOrNull()?.startMs
                    ?: gaugeBuckets.firstOrNull()?.startMs
                    ?: seriesBuckets.values.mapNotNull { it.firstOrNull()?.startMs }.minOrNull() ?: now
                val visible = buckets.filter { it.startMs + tier.bucketMs > windowStart }
                val visibleGauge = gaugeBuckets.filter { it.startMs + tier.bucketMs > windowStart }
                val visibleSeries = seriesBuckets.mapValues { (_, list) -> list.filter { it.startMs + it.tier.bucketMs > windowStart } }
                HistoryState(r, windowStart, now, visible, visibleGauge, visibleSeries, offPeriods)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val usagePeriod = MutableStateFlow(UsagePeriod.TODAY)
    val usageTransport = MutableStateFlow(UsageTransport.WIFI)
    private val usageReload = MutableStateFlow(0)

    /** Re-queries the per-app list, e.g. after the user came back from the Usage Access settings. */
    fun reloadUsage() {
        usageReload.value++
    }

    /** The per-app traffic for the network page; queried only while that page is open. */
    val appUsage: StateFlow<AppUsageResult?> = combine(page, usagePeriod, usageTransport, usageReload, settings) { p, period, transport, reload, s ->
        if (p == AppPage.NETWORK) UsageQuery(period, transport, s.budgets.billingDay, reload) else null
    }.distinctUntilChanged().mapLatest { query ->
        query?.let {
            if (!UsageAccess.isGranted(app)) {
                AppUsageResult.NeedsPermission
            } else {
                container.appUsage.topApps(it.period, it.transport, it.billingDay, container.wallClock(), ZoneId.systemDefault())
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private data class UsageQuery(val period: UsagePeriod, val transport: UsageTransport, val billingDay: Int, val reload: Int)

    /** The CPU clusters the frequency source found, for labelling; empty until it sampled. */
    fun cpuClusters(): List<CpuCluster> =
        container.registry.sources.filterIsInstance<CpuFreqSource>().firstOrNull()?.clusters.orEmpty()

    /** Today's traffic for the overview, including unflushed samples; refreshed every tick. */
    val today: StateFlow<Bucket?> = ticker(TODAY_REFRESH_MS)
        .map { container.history.today(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun tierBucketTicker(range: HistoryRange): Long = range.tier.bucketMs.coerceIn(1_000, 60_000)

    fun setUnit(unit: SpeedUnit) = viewModelScope.launch { container.settings.setUnit(unit) }
    fun setIconContent(content: IconContent) = viewModelScope.launch { container.settings.setIconContent(content) }
    fun setStartOnBoot(enabled: Boolean) = viewModelScope.launch { container.settings.setStartOnBoot(enabled) }
    fun setMemoryView(view: MemoryView) = viewModelScope.launch { container.settings.setMemoryView(view) }
    fun setStartPage(page: AppPage) = viewModelScope.launch { container.settings.setStartPage(page) }
    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { container.settings.setThemeMode(mode) }

    fun setLiveNotification(enabled: Boolean) = viewModelScope.launch { container.settings.setLiveNotification(enabled) }
    fun setLockScreenValues(shown: Boolean) = viewModelScope.launch { container.settings.setLockScreenValues(shown) }
    fun setBudgets(budgets: Budgets) = viewModelScope.launch { container.settings.setBudgets(budgets) }
    fun setNotificationValue(value: NotificationValue, shown: Boolean) =
        viewModelScope.launch { container.settings.setNotificationValue(value, shown) }
    fun setHeaderValue(value: HeaderValue, shown: Boolean) = viewModelScope.launch { container.settings.setHeaderValue(value, shown) }
    fun setLatencyTarget(host: String, port: Int) = viewModelScope.launch { container.settings.setLatencyTarget(host, port) }

    /** The configured budgets with their current use, refreshed every few seconds. */
    val budgetStatus: StateFlow<List<BudgetStatus>> = combine(settings, ticker(BUDGET_REFRESH_MS)) { s, now ->
        if (!s.budgets.any) {
            emptyList()
        } else {
            val zone = ZoneId.systemDefault()
            val from = minOf(
                BudgetEvaluator.billingPeriodStart(now, s.budgets.billingDay, zone),
                BudgetEvaluator.dayStart(now, zone),
            )
            BudgetEvaluator.evaluate(container.history.days(from), now, s.budgets, zone)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    fun setIndicatorEnabled(indicator: Indicator, enabled: Boolean) =
        viewModelScope.launch {
            container.settings.setIndicatorEnabled(indicator, enabled)
            // The service stops itself once every indicator is off, so switching one on has to
            // wake it up again; starting an already running service is a no-op.
            if (enabled) MonitorService.start(app)
        }

    /** Every alarm; each page shows those of its own values. */
    val alarms: StateFlow<List<Alarm>> = container.alarms.alarms
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun saveAlarm(alarm: Alarm) = viewModelScope.launch { container.alarms.save(alarm) }
    fun deleteAlarm(alarm: Alarm) = viewModelScope.launch { container.alarms.delete(alarm.id) }
    fun setAlarmEnabled(alarm: Alarm, enabled: Boolean) = viewModelScope.launch { container.alarms.setEnabled(alarm.id, enabled) }

    private val _backupState = MutableStateFlow<BackupState>(BackupState.Idle)
    val backupState: StateFlow<BackupState> = _backupState

    fun exportHistory(uri: Uri) = runBackup(BackupState.Kind.EXPORT) {
        val out = app.contentResolver.openOutputStream(uri, "wt") ?: error("Cannot open the file for writing")
        out.use { container.historyBackup.export(it) }
    }

    fun importHistory(uri: Uri) = runBackup(BackupState.Kind.IMPORT) {
        val input = app.contentResolver.openInputStream(uri) ?: error("Cannot open the file")
        input.use { container.historyBackup.import(it) }
    }

    private fun runBackup(kind: BackupState.Kind, block: suspend () -> HistoryBackup.Counts) {
        if (_backupState.value is BackupState.Running) return
        _backupState.value = BackupState.Running(kind)
        viewModelScope.launch {
            _backupState.value = try {
                BackupState.Done(kind, withContext(Dispatchers.IO) { block() })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackupState.Failed(kind, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private val speedHttp = UrlConnectionHttp(userAgent = "cubic-mon/${container.appVersion}")
    private var speedJob: Job? = null
    private val _speedTest = MutableStateFlow<SpeedTestState>(SpeedTestState.Idle)

    /** The running or last finished speed test of this screen. */
    val speedTest: StateFlow<SpeedTestState> = _speedTest

    /** The newest stored result, shown in the card's big values while no test runs. */
    val speedTestLatest: StateFlow<SpeedTestEntity?> = container.speedTests.observeLatest(1)
        .map { it.firstOrNull() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val speedTestCount: StateFlow<Int> = container.speedTests.observeCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    /** The page of results the card asked for, 0 being the newest; see [ResultPages]. */
    val speedTestPage = MutableStateFlow(0)

    /** The results of the current page, newest first. The list is paged so the card stays short. */
    val speedTestResults: StateFlow<List<SpeedTestEntity>> = combine(speedTestPage, speedTestCount) { page, count ->
        ResultPages.of(page, count).page
    }
        .distinctUntilChanged()
        .flatMapLatest { container.speedTests.observePage(ResultPages.SIZE, it * ResultPages.SIZE) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The network the next test would run on, for the mobile data warning. */
    fun currentTransport(): Transport = container.transport.current()

    /** The target the settings point at; null while LibreSpeed has no server or the custom URL is not https. */
    fun speedTestTarget(s: Settings = settings.value): SpeedTestTarget? = when (s.activeSpeedTestProvider) {
        SpeedTestProvider.LIBRESPEED -> s.libreSpeedServer?.toTarget()
        SpeedTestProvider.CUSTOM -> SpeedTestTarget.custom(s.speedTestDownloadUrl, s.speedTestUploadUrl)
    }

    /** Runs a test against the configured target and stores its result. Only ever started by a tap. */
    fun startSpeedTest() {
        if (speedJob?.isActive == true) return
        val s = settings.value
        val target = speedTestTarget(s) ?: return
        val transport = container.transport.current()
        if (transport == Transport.NONE) {
            _speedTest.value = SpeedTestState.Failed(SpeedTestState.Failed.Reason.OFFLINE)
            return
        }
        _speedTest.value = SpeedTestState.Running(SpeedTestProgress(SpeedTestPhase.PING, 0f))
        speedJob = viewModelScope.launch {
            val startedAt = container.wallClock()
            // Read before the test, so the name belongs to the network the test starts on. A VPN
            // may run over Wi-Fi; any other network has no Wi-Fi name to wait for.
            val networkName = if (transport == Transport.WIFI || transport == Transport.VPN) container.wifiName.current() else null
            try {
                val result = SpeedTestEngine(speedHttp).run(target) { progress ->
                    // Late callbacks from a cancelled test must not bring the progress back.
                    _speedTest.update { if (it is SpeedTestState.Running) it.next(progress) else it }
                }
                val entity = SpeedTestEntity(
                    timeMs = startedAt,
                    provider = s.activeSpeedTestProvider.id,
                    server = target.label,
                    transport = SpeedTestTransport.id(transport),
                    pingUs = result.pingUs,
                    jitterUs = result.jitterUs,
                    downBps = result.downloadBps,
                    upBps = result.uploadBps,
                    downBytes = result.downloadBytes,
                    upBytes = result.uploadBytes,
                    networkName = networkName,
                )
                container.speedTests.insert(entity)
                // The new result is on the first page.
                speedTestPage.value = 0
                _speedTest.value = SpeedTestState.Done(entity)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _speedTest.value = SpeedTestState.Failed(SpeedTestState.Failed.Reason.ERROR, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun cancelSpeedTest() {
        speedJob?.cancel()
        speedJob = null
        _speedTest.value = SpeedTestState.Idle
    }

    fun setSpeedTestProvider(provider: SpeedTestProvider) = viewModelScope.launch { container.settings.setSpeedTestProvider(provider) }
    fun setLibreSpeedServer(server: LibreSpeedServer) = viewModelScope.launch { container.settings.setLibreSpeedServer(server) }
    fun setSpeedTestUrls(downloadUrl: String, uploadUrl: String) =
        viewModelScope.launch { container.settings.setSpeedTestUrls(downloadUrl, uploadUrl) }
    /** Names the network of a stored result, or removes the name with a blank [name]. */
    fun setSpeedTestNetworkName(timeMs: Long, name: String) = viewModelScope.launch {
        container.speedTests.setNetworkName(timeMs, name.trim().take(WifiNameSource.MAX_NAME_LENGTH).ifEmpty { null })
    }

    fun clearSpeedTests() = viewModelScope.launch {
        container.speedTests.clear()
        speedTestPage.value = 0
    }

    private val _libreSpeedServers = MutableStateFlow<ServerListState>(ServerListState.Idle)

    /** LibreSpeed's public server list, fetched when the server picker opens. */
    val libreSpeedServers: StateFlow<ServerListState> = _libreSpeedServers

    fun loadLibreSpeedServers() {
        val current = _libreSpeedServers.value
        if (current is ServerListState.Loading || current is ServerListState.Loaded) return
        _libreSpeedServers.value = ServerListState.Loading
        viewModelScope.launch {
            _libreSpeedServers.value = try {
                ServerListState.Loaded(withContext(Dispatchers.IO) { speedHttp.libreSpeedServers() })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ServerListState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** The device list of the Bluetooth page and the overview, with the last 30 days of sessions for the stats. */
    val bluetooth: StateFlow<BluetoothState?> = combine(
        container.bluetoothHistory.devices,
        container.bluetoothHistory.sessions(container.wallClock() - BLUETOOTH_STATS_MS),
        container.bluetooth.live,
        ticker(BLUETOOTH_REFRESH_MS),
    ) { devices, sessions, live, now -> BluetoothState(live, devices, sessions, now) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The device whose detail screen is open, by address. */
    val bluetoothDevice = MutableStateFlow<String?>(null)
    val bluetoothRange = MutableStateFlow(HistoryRange.DAY)

    val bluetoothDetail: StateFlow<BluetoothDetail?> = combine(bluetoothDevice, bluetoothRange) { a, r -> a to r }
        .flatMapLatest { (address, r) ->
            if (address == null) return@flatMapLatest flowOf(null)
            val now = container.wallClock()
            val from = r.durationMs?.let { now - it } ?: 0L
            // The stats need 30 days of sessions even when the chart shows only the last 24 h.
            val sessionsFrom = minOf(from, now - BLUETOOTH_STATS_MS)
            combine(
                container.bluetoothHistory.device(address),
                container.bluetoothHistory.battery(address, from),
                container.bluetoothHistory.sessions(address, sessionsFrom),
                ticker(BLUETOOTH_REFRESH_MS),
            ) { device, battery, sessions, tick ->
                device?.let { BluetoothDetail(it, r, r.durationMs?.let { d -> tick - d } ?: from, battery, sessions, tick) }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Devices whose connects are reported, see [de.cubicmeta.mon.bluetooth.BtAutoConnectNotifier]. */
    val btNoAutoConnect: StateFlow<Set<String>> = container.settings.btNoAutoConnect
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    fun setBtNoAutoConnect(address: String, marked: Boolean) = viewModelScope.launch {
        container.settings.setBtNoAutoConnect(address, marked)
    }

    /**
     * From the notification's "Details": the Bluetooth page with that device's screen open, or
     * only the page when the device is no longer in the list (an empty screen would be useless).
     */
    fun openBluetoothDevice(address: String) {
        page.value = AppPage.BLUETOOTH
        viewModelScope.launch {
            bluetoothDevice.value = address.takeIf { container.bluetoothHistory.device(it).first() != null }
        }
    }

    fun forgetBluetoothDevice(address: String) = viewModelScope.launch {
        bluetoothDevice.value = null
        container.bluetoothHistory.forget(address)
    }

    /** Right after the permission dialog: start recording without waiting for the service's next minute. */
    fun onBluetoothPermissionGranted() {
        container.bluetooth.sync(settings.value.enabledFor(Indicator.BLUETOOTH))
        if (settings.value.anyIndicatorEnabled) MonitorService.start(app)
    }

    private fun ticker(periodMs: Long) = flow {
        while (true) {
            emit(container.wallClock())
            delay(periodMs)
        }
    }

    private companion object {
        const val TODAY_REFRESH_MS = 2_000L
        const val BUDGET_REFRESH_MS = 10_000L
        const val BLUETOOTH_REFRESH_MS = 30_000L
        const val BLUETOOTH_STATS_MS = 30 * BluetoothStats.DAY_MS

        /** The series a page shows: those of the indicators in its area. */
        fun seriesFor(page: AppPage?): Set<SeriesId> {
            val area = page?.area ?: return emptySet()
            return SeriesId.entries.filterTo(LinkedHashSet()) { it.indicator.area == area }
        }
    }
}

/** Progress of a history export or import, shown under the buttons in the settings. */
sealed interface BackupState {
    enum class Kind { EXPORT, IMPORT }

    data object Idle : BackupState
    data class Running(val kind: Kind) : BackupState
    data class Done(val kind: Kind, val counts: HistoryBackup.Counts) : BackupState
    data class Failed(val kind: Kind, val message: String) : BackupState
}

/** The speed test card: nothing yet, a test in progress, its result, or why it failed. */
sealed interface SpeedTestState {
    data object Idle : SpeedTestState
    /** [pingUs] and [downloadBps] carry the finished phases' values while the later ones run. */
    data class Running(
        val progress: SpeedTestProgress,
        val pingUs: Long? = null,
        val downloadBps: Long? = null,
        val uploadBps: Long? = null,
    ) : SpeedTestState {
        fun next(p: SpeedTestProgress) = Running(
            progress = p,
            pingUs = p.pingUs ?: pingUs,
            downloadBps = if (p.phase == SpeedTestPhase.DOWNLOAD) p.bitsPerSecond else downloadBps,
            uploadBps = if (p.phase == SpeedTestPhase.UPLOAD) p.bitsPerSecond else uploadBps,
        )
    }
    data class Done(val result: SpeedTestEntity) : SpeedTestState
    data class Failed(val reason: Reason, val message: String? = null) : SpeedTestState {
        enum class Reason { OFFLINE, ERROR }
    }
}

/** LibreSpeed's server list for the picker. */
sealed interface ServerListState {
    data object Idle : ServerListState
    data object Loading : ServerListState
    data class Loaded(val servers: List<LibreSpeedServer>) : ServerListState
    data class Failed(val message: String) : ServerListState
}

/** The Bluetooth page: the live adapter state, every known device and the sessions of the last 30 days. */
data class BluetoothState(
    val live: BluetoothLive,
    val devices: List<BtDevice>,
    val sessions: List<BtSession>,
    val nowMs: Long,
) {
    /** Connected first, then by the last connect, newest first. */
    val sortedDevices: List<BtDevice>
        get() = devices.sortedWith(
            compareByDescending<BtDevice> { it.address in live.connected }.thenByDescending { it.lastConnectedMs ?: it.firstSeenMs },
        )

    fun sessionsOf(address: String): List<BtSession> = sessions.filter { it.address == address }
}

/** One device's detail screen: its battery points in the visible range and its sessions. */
data class BluetoothDetail(
    val device: BtDevice,
    val range: HistoryRange,
    val windowStartMs: Long,
    val battery: List<BtBattery>,
    val sessions: List<BtSession>,
    val nowMs: Long,
)

/**
 * Where a page of [size] results sits among [count] results: [page] is the requested page
 * brought into range (results may have been deleted since), [first] and [last] are the
 * 1-based positions it shows, 0 when there is nothing.
 */
data class ResultPages(val page: Int, val first: Int, val last: Int, val count: Int) {
    val hasNewer: Boolean get() = page > 0
    val hasOlder: Boolean get() = last < count

    companion object {
        /** Five results keep the card short; older ones are a tap away. */
        const val SIZE = 5

        fun of(requested: Int, count: Int, size: Int = SIZE): ResultPages {
            if (count <= 0) return ResultPages(0, 0, 0, 0)
            val page = requested.coerceIn(0, (count - 1) / size)
            return ResultPages(page, page * size + 1, minOf(count, (page + 1) * size), count)
        }
    }
}
