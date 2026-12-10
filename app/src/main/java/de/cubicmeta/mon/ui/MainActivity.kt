package de.cubicmeta.mon.ui

import android.Manifest
import android.app.UiModeManager
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings as SystemSettings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.runtime.remember
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.cubicmeta.mon.AppPage
import de.cubicmeta.mon.Area
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.R
import de.cubicmeta.mon.ThemeMode
import de.cubicmeta.mon.service.MonitorService
import de.cubicmeta.mon.ui.theme.MonTheme
import de.cubicmeta.mon.ui.theme.isDark

class MainActivity : ComponentActivity() {
    private val mainViewModel by viewModels<MainViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Drops touches while another app's window covers this one, so an overlay cannot trick a
        // tap onto Import, Forget or Revoke. Android 12+ blocks most such overlays itself.
        window.decorView.filterTouchesWhenObscured = true
        MonitorService.start(this)
        // A recreated activity keeps the page and device screen it had.
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            // Nothing is drawn until the stored choice is known, so a fixed theme never flashes
            // the system one first; the read takes a few milliseconds.
            val themeMode by mainViewModel.themeMode.collectAsStateWithLifecycle()
            val mode = themeMode ?: return@setContent
            val dark = mode.isDark()
            // The status and navigation bar icons follow the app's theme, not the system's, or a
            // fixed light theme on a dark system would get white icons on a white bar.
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(LIGHT_NAV_SCRIM, DARK_NAV_SCRIM) { dark },
                )
                onDispose {}
            }
            LaunchedEffect(mode) { applyNightMode(mode) }
            MonTheme(dark) {
                // Nothing is drawn until it is known whether the setup assistant is due.
                val onboarding by mainViewModel.showOnboarding.collectAsStateWithLifecycle()
                // The assistant already asked for notifications; the main screen must not ask again.
                var onboarded by rememberSaveable { mutableStateOf(false) }
                when (onboarding) {
                    null -> Unit
                    true -> OnboardingScreen(
                        onFinish = {
                            onboarded = true
                            mainViewModel.finishOnboarding()
                        },
                    )
                    false -> MainScreen(askNotifications = !onboarded)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        // An alarm notification names the page of its value.
        intent?.getStringExtra(EXTRA_PAGE)
            ?.let { name -> AppPage.entries.firstOrNull { it.name == name } }
            ?.let { mainViewModel.page.value = it }
        // Any app can start this activity, so only a well-formed address is looked up.
        intent?.getStringExtra(EXTRA_BT_DEVICE)
            ?.takeIf { BluetoothAdapter.checkBluetoothAddress(it) }
            ?.let { mainViewModel.openBluetoothDevice(it) }
    }

    override fun onResume() {
        super.onResume()
        // Indicators only run while the service does, and the system can kill a foreground
        // service. Re-arm it when at least one indicator is switched on.
        if (mainViewModel.indicatorsEnabled() && !MonitorService.isRunning) {
            MonitorService.start(this)
        }
    }

    companion object {
        /** The address of a Bluetooth device whose screen should open. */
        const val EXTRA_BT_DEVICE = "de.cubicmeta.mon.extra.BT_DEVICE"

        /** The [AppPage] name to open, set by the alarm notifications. */
        const val EXTRA_PAGE = "de.cubicmeta.mon.extra.PAGE"
    }
}

/**
 * Tells the system about the theme choice (Android 12+), which keeps it across restarts and uses
 * it for the launch window before Compose draws, so a fixed theme does not start with a flash of
 * the system one. Older versions have no such API; their launch window follows the system.
 */
private fun ComponentActivity.applyNightMode(mode: ThemeMode) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val night = when (mode) {
        ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
        ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
        ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
    }
    getSystemService(UiModeManager::class.java)?.setApplicationNightMode(night)
}

/** The scrims [enableEdgeToEdge] uses by default behind a three-button navigation bar. */
private val LIGHT_NAV_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
private val DARK_NAV_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)

@get:StringRes
val AppPage.label: Int
    get() = when (this) {
        AppPage.OVERVIEW -> R.string.page_overview
        AppPage.BATTERY -> R.string.page_battery
        AppPage.CPU -> R.string.page_cpu
        AppPage.MEMORY -> R.string.page_memory
        AppPage.NETWORK -> R.string.page_network
        AppPage.BLUETOOTH -> R.string.page_bluetooth
    }

@get:DrawableRes
val AppPage.icon: Int
    get() = when (this) {
        AppPage.OVERVIEW -> R.drawable.ic_overview
        AppPage.BATTERY -> R.drawable.ic_battery
        AppPage.CPU -> R.drawable.ic_cpu
        AppPage.MEMORY -> R.drawable.ic_memory
        AppPage.NETWORK -> R.drawable.ic_network
        AppPage.BLUETOOTH -> R.drawable.ic_bluetooth
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen(askNotifications: Boolean = true, viewModel: MainViewModel = viewModel()) {
    val live by viewModel.live.collectAsStateWithLifecycle()
    val gauge by viewModel.gauge.collectAsStateWithLifecycle()
    val liveSeries by viewModel.liveSeries.collectAsStateWithLifecycle()
    val liveInterfaces by viewModel.liveInterfaces.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val today by viewModel.today.collectAsStateWithLifecycle()
    val range by viewModel.range.collectAsStateWithLifecycle()
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val backupState by viewModel.backupState.collectAsStateWithLifecycle()
    val speedTest by viewModel.speedTest.collectAsStateWithLifecycle()
    val speedTestResults by viewModel.speedTestResults.collectAsStateWithLifecycle()
    val speedTestLatest by viewModel.speedTestLatest.collectAsStateWithLifecycle()
    val speedTestCount by viewModel.speedTestCount.collectAsStateWithLifecycle()
    val speedTestPage by viewModel.speedTestPage.collectAsStateWithLifecycle()
    val libreSpeedServers by viewModel.libreSpeedServers.collectAsStateWithLifecycle()
    val budgetStatus by viewModel.budgetStatus.collectAsStateWithLifecycle()
    val appUsage by viewModel.appUsage.collectAsStateWithLifecycle()
    val usagePeriod by viewModel.usagePeriod.collectAsStateWithLifecycle()
    val usageTransport by viewModel.usageTransport.collectAsStateWithLifecycle()
    val bluetooth by viewModel.bluetooth.collectAsStateWithLifecycle()
    val bluetoothDetail by viewModel.bluetoothDetail.collectAsStateWithLifecycle()
    val openDevice by viewModel.bluetoothDevice.collectAsStateWithLifecycle()
    val btNoAutoConnect by viewModel.btNoAutoConnect.collectAsStateWithLifecycle()
    val alarms by viewModel.alarms.collectAsStateWithLifecycle()
    // The alarms card of a page; built here so every page gets the same wiring.
    val alarmsCard: (Area) -> @Composable () -> Unit = { area ->
        {
            AlarmsCard(
                metrics = alarmMetrics(area, viewModel.cpuClusters().size),
                alarms = alarms,
                settings = settings,
                onSave = viewModel::saveAlarm,
                onDelete = viewModel::deleteAlarm,
                onEnabledChange = viewModel::setAlarmEnabled,
            )
        }
    }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    // Computed in this stable scope, not in the page content below (which is remounted on every
    // page change), so the request fires once and the card stays hidden while the dialog is open.
    val showNotifCard = rememberNotificationCardVisible(askOnStart = askNotifications)
    // Pages whose indicators are all off leave the bottom bar; the overview still opens them.
    val navPages = AppPage.entries.filter { pageActive(it, settings, viewModel::availability) }
    val showLabels = rememberNavLabelsFit(navPages)
    // Null until the stored start page is known, so the app never flashes the wrong page.
    val page by viewModel.page.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        if (viewModel.page.value == null) viewModel.page.value = viewModel.startPage()
    }
    // Back from a detail page returns to the overview, back from the overview leaves the app.
    // Settings returns to the page it was opened from.
    BackHandler(!showSettings && page != null && page != AppPage.OVERVIEW) {
        viewModel.page.value = AppPage.OVERVIEW
    }
    BackHandler(showSettings) { showSettings = false }
    BackHandler(!showSettings && openDevice != null) { viewModel.bluetoothDevice.value = null }
    // A device screen is an overlay of the Bluetooth page; leaving the page closes it.
    val deviceOpen = !showSettings && openDevice != null && page == AppPage.BLUETOOTH
    // On a wide window the navigation moves to a side rail, which frees vertical space (useful in
    // landscape) and keeps the content from stretching across the whole screen.
    val wide = rememberWideLayout()
    val showRail = wide && !showSettings && !deviceOpen

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    when {
                        showSettings -> Text(stringResource(R.string.settings))
                        deviceOpen -> Text(bluetoothDetail?.device?.displayName.orEmpty(), maxLines = 1)
                        // Without labels in the bar, or on a page that has no tab (all its
                        // indicators are off), the top bar says where the user is.
                        else -> BrandTitle(page?.takeIf { !showLabels || it !in navPages }?.let { stringResource(it.label) })
                    }
                },
                navigationIcon = {
                    if (showSettings || deviceOpen) {
                        IconButton(onClick = { if (showSettings) showSettings = false else viewModel.bluetoothDevice.value = null }) {
                            Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back))
                        }
                    }
                },
                actions = {
                    if (!showSettings && !deviceOpen) {
                        IconButton(onClick = { showSettings = true }) {
                            Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings))
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (!showSettings && !deviceOpen && !wide) {
                // Six items leave each one less room than Material's 64 dp selection pill; a
                // margin keeps the pill of the first and last item on screen.
                val edge = NAV_EDGE_DP.dp
                NavigationBar(windowInsets = NavigationBarDefaults.windowInsets.add(WindowInsets(left = edge, right = edge))) {
                    navPages.forEach {
                        val label = stringResource(it.label)
                        NavigationBarItem(
                            selected = it == page,
                            onClick = { viewModel.page.value = it },
                            // Icons only when the labels do not fit; the icon then carries the name.
                            icon = { Icon(painterResource(it.icon), contentDescription = if (showLabels) null else label) },
                            label = if (showLabels) {
                                { Text(label, maxLines = 1) }
                            } else {
                                null
                            },
                            alwaysShowLabel = showLabels,
                        )
                    }
                }
            }
        },
    ) { padding ->
        Row(Modifier.fillMaxSize().padding(padding)) {
            if (showRail) NavigationSideRail(navPages, page) { viewModel.page.value = it }
            // Keyed so every page starts at the top instead of inheriting the previous scroll offset.
            key(showSettings, page, deviceOpen) {
                // Capped and centred so the content does not stretch across a wide window.
                val content = Modifier
                    .widthIn(max = CONTENT_MAX_DP.dp)
                    .fillMaxWidth()
                    .padding(16.dp)
                Box(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    contentAlignment = Alignment.TopCenter,
                ) {
            if (showSettings) {
                SettingsScreen(
                    settings,
                    onUnitChange = viewModel::setUnit,
                    onIconContentChange = viewModel::setIconContent,
                    onStartOnBootChange = viewModel::setStartOnBoot,
                    onIndicatorChange = viewModel::setIndicatorEnabled,
                    availability = viewModel::availability,
                    onMemoryViewChange = viewModel::setMemoryView,
                    onStartPageChange = viewModel::setStartPage,
                    onThemeModeChange = viewModel::setThemeMode,
                    onLiveNotificationChange = viewModel::setLiveNotification,
                    onLockScreenValuesChange = viewModel::setLockScreenValues,
                    onBudgetsChange = viewModel::setBudgets,
                    onLatencyTargetChange = viewModel::setLatencyTarget,
                    onSpeedTestUrlsChange = viewModel::setSpeedTestUrls,
                    onHeaderValueChange = viewModel::setHeaderValue,
                    onNotificationValueChange = viewModel::setNotificationValue,
                    backupState = backupState,
                    onExportHistory = { viewModel.exportHistory(it) },
                    onImportHistory = { viewModel.importHistory(it) },
                    onRestartOnboarding = viewModel::restartOnboarding,
                    modifier = content,
                )
            } else if (deviceOpen) {
                BluetoothDeviceScreen(
                    detail = bluetoothDetail,
                    connected = bluetooth?.live?.connected?.contains(openDevice) == true,
                    noAutoConnect = openDevice in btNoAutoConnect,
                    onNoAutoConnectChange = { address, on -> viewModel.setBtNoAutoConnect(address, on) },
                    onRangeChange = { viewModel.bluetoothRange.value = it },
                    onForget = viewModel::forgetBluetoothDevice,
                    modifier = content,
                )
            } else {
                Column(content, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    page?.let { InactiveBanner(it, settings, viewModel::availability, onOpenSettings = { showSettings = true }) }
                    if (showNotifCard) NotificationOffCard()
                    when (page) {
                        AppPage.OVERVIEW -> OverviewPage(
                            live, gauge, liveSeries, settings, today, bluetooth,
                            availability = viewModel::availability,
                            onOpen = { viewModel.page.value = it },
                        )
                        AppPage.BATTERY -> BatteryPage(
                            alarms = alarmsCard(Area.BATTERY),
                            live = liveSeries,
                            settings = settings,
                            state = history,
                            range = range,
                            onRangeChange = { viewModel.range.value = it },
                        )
                        AppPage.CPU -> CpuPage(
                            alarms = alarmsCard(Area.CPU),
                            live = liveSeries,
                            settings = settings,
                            clusters = viewModel.cpuClusters(),
                            availability = viewModel.availability(Indicator.CPU),
                            state = history,
                            range = range,
                            onRangeChange = { viewModel.range.value = it },
                        )
                        AppPage.NETWORK -> NetworkPage(
                            alarms = alarmsCard(Area.NETWORK),
                            speed = live,
                            live = liveSeries,
                            interfaces = liveInterfaces,
                            settings = settings,
                            state = history,
                            range = range,
                            filter = filter,
                            budgets = budgetStatus,
                            usage = appUsage,
                            usagePeriod = usagePeriod,
                            usageTransport = usageTransport,
                            onUsagePeriodChange = { viewModel.usagePeriod.value = it },
                            onUsageTransportChange = { viewModel.usageTransport.value = it },
                            onUsageReload = viewModel::reloadUsage,
                            onIndicatorChange = viewModel::setIndicatorEnabled,
                            onRangeChange = { viewModel.range.value = it },
                            onFilterChange = { viewModel.filter.value = it },
                            speedTestCard = {
                                SpeedTestCard(
                                    settings = settings,
                                    target = viewModel.speedTestTarget(settings),
                                    state = speedTest,
                                    results = speedTestResults,
                                    latest = speedTestLatest,
                                    pages = ResultPages.of(speedTestPage, speedTestCount),
                                    onPageChange = { viewModel.speedTestPage.value = it },
                                    onManageProviders = { showSettings = true },
                                    servers = libreSpeedServers,
                                    currentTransport = viewModel::currentTransport,
                                    onProviderChange = viewModel::setSpeedTestProvider,
                                    onStart = viewModel::startSpeedTest,
                                    onCancel = viewModel::cancelSpeedTest,
                                    onLoadServers = viewModel::loadLibreSpeedServers,
                                    onPickServer = viewModel::setLibreSpeedServer,
                                    onClear = viewModel::clearSpeedTests,
                                    onNameNetwork = viewModel::setSpeedTestNetworkName,
                                )
                            },
                        )
                        AppPage.MEMORY -> MemoryPage(
                            alarms = alarmsCard(Area.MEMORY),
                            gauge = gauge,
                            live = liveSeries,
                            settings = settings,
                            state = history,
                            range = range,
                            onRangeChange = { viewModel.range.value = it },
                        )
                        AppPage.BLUETOOTH -> BluetoothPage(
                            alarms = alarmsCard(Area.BLUETOOTH),
                            state = bluetooth,
                            settings = settings,
                            availability = viewModel.availability(Indicator.BLUETOOTH),
                            history = history,
                            range = range,
                            onRangeChange = { viewModel.range.value = it },
                            onOpenDevice = { viewModel.bluetoothDevice.value = it },
                            onPermissionGranted = viewModel::onBluetoothPermissionGranted,
                        )
                        null -> Unit
                    }
                }
            }
                }
            }
        }
    }
}

/** Above this width the navigation moves to a side rail; the Material medium breakpoint. */
private const val WIDE_LAYOUT_MIN_DP = 600f

/** The largest a single column of content grows to; beyond that it is centred with margins. */
internal const val CONTENT_MAX_DP = 640f

/** Whether the current window is wide enough to show a side rail instead of a bottom bar. */
@Composable
private fun rememberWideLayout(): Boolean {
    val density = LocalDensity.current
    val widthDp = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }.value
    return widthDp >= WIDE_LAYOUT_MIN_DP
}

/**
 * The side navigation shown on a wide window; labels always fit a rail, so they always show.
 * It scrolls: a phone in landscape has room for about four items below the top bar, and the
 * others would be cut off. No insets of its own, since the Scaffold padding around it already
 * holds the system bars.
 */
@Composable
private fun NavigationSideRail(pages: List<AppPage>, current: AppPage?, onSelect: (AppPage) -> Unit) {
    NavigationRail(windowInsets = WindowInsets(0)) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            pages.forEach { page ->
                NavigationRailItem(
                    selected = page == current,
                    onClick = { onSelect(page) },
                    icon = { Icon(painterResource(page.icon), contentDescription = null) },
                    label = { Text(stringResource(page.label), maxLines = 1) },
                )
            }
        }
    }
}

/** Whether the bottom bar has room for every page label at the current width and font size. */
@Composable
private fun rememberNavLabelsFit(pages: List<AppPage>): Boolean {
    val density = LocalDensity.current
    val barWidthDp = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }.value
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium
    val labels = pages.map { stringResource(it.label) }
    val widestDp = remember(labels, style, density) {
        labels.maxOf { with(density) { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width.toDp() }.value }
    }
    return navLabelsFit(barWidthDp - 2 * NAV_EDGE_DP, pages.size, widestDp)
}

/**
 * The mon symbol with the name set as a wordmark: "cubic" regular, "mon" bold, and the
 * page name after it when the bottom bar shows icons only.
 */
@Composable
internal fun BrandTitle(page: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(
            painter = painterResource(R.drawable.mon_symbol),
            contentDescription = null,
            modifier = Modifier.size(32.dp),
        )
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Normal)) {
                    append(stringResource(R.string.brand_prefix))
                }
                append(" ")
                withStyle(SpanStyle(fontWeight = FontWeight.Black)) {
                    append(stringResource(R.string.brand_product))
                }
            },
            modifier = Modifier.padding(start = 12.dp),
            maxLines = 1,
        )
        if (page != null) {
            Text(
                " · $page",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

