package de.cubicmeta.mon

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import de.cubicmeta.mon.util.SpeedUnit
import de.cubicmeta.mon.speedtest.LibreSpeedServer
import de.cubicmeta.mon.speedtest.SpeedTestProvider
import de.cubicmeta.mon.speedtest.SpeedTestTarget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/**
 * What the status bar icon shows.
 *
 * CPU is deliberately absent: a third-party app cannot read a device-wide CPU percentage on
 * Android 8+ (`/proc/stat` is denied for `untrusted_app` by SELinux, silently), so offering the
 * option could only ever show 0 %.
 */
enum class IconContent(val indicator: Indicator) {
    TOTAL(Indicator.NETWORK),
    DOWNLOAD(Indicator.NETWORK),
    UPLOAD(Indicator.NETWORK),
    MEMORY(Indicator.MEMORY),
    BATTERY_PERCENT(Indicator.BATTERY),
    BATTERY_CURRENT(Indicator.BATTERY),
    CPU_PERCENT(Indicator.CPU);

    companion object {
        /**
         * Maps a stored name to an option. The removed CPU option falls back to the total speed
         * so that an existing preference keeps working after an update.
         */
        fun fromStoredName(name: String?): IconContent? = when (name) {
            "CPU" -> TOTAL
            else -> entries.firstOrNull { it.name == name }
        }

        private val entries = values()
    }
}

/**
 * What counts as used memory. The kernel's MemAvailable treats mapped files and about half of
 * the file cache as used; Android (`ActivityManager.MemoryInfo`, most task managers) treats
 * free pages, the file cache and mapped files as available. The Android figure is the lower
 * one and the default, since it is the one users compare the app against.
 */
enum class MemoryView {
    ANDROID,
    KERNEL,
}

/** Light or dark colours: following the system, or fixed regardless of it. */
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

/** What the live card at the top of the overview can show; the user picks any combination. */
enum class HeaderValue(val indicator: Indicator) {
    NETWORK(Indicator.NETWORK),
    MEMORY(Indicator.MEMORY),
    CPU(Indicator.CPU);

    companion object {
        val defaults: Set<HeaderValue> = setOf(NETWORK, MEMORY)
    }
}

/** What the notification title can show; the user picks up to [MAX] of them. */
enum class NotificationValue(val indicator: Indicator) {
    NETWORK(Indicator.NETWORK),
    MEMORY(Indicator.MEMORY),
    BATTERY(Indicator.BATTERY),
    CPU(Indicator.CPU);

    companion object {
        const val MAX = 2
        val defaults: Set<NotificationValue> = setOf(NETWORK, CPU)
    }
}

/** The pages of the app; also the choices for the page it opens on. */
enum class AppPage(val area: Area?) {
    OVERVIEW(null),
    BATTERY(Area.BATTERY),
    CPU(Area.CPU),
    MEMORY(Area.MEMORY),
    NETWORK(Area.NETWORK),
    BLUETOOTH(Area.BLUETOOTH),
}

/** The areas the app groups its indicators and pages into. */
enum class Area {
    BATTERY,
    CPU,
    MEMORY,
    NETWORK,
    BLUETOOTH;

    /** The indicator the area is named after and its page is mainly about. */
    val primary: Indicator get() = Indicator.valueOf(name)
}

/**
 * The things the app can watch. Each has its own on/off switch, stored under [storedKey], so a
 * switch that did not exist when the user last saved settings starts at [defaultEnabled]
 * instead of silently off.
 */
enum class Indicator(
    val area: Area,
    private val onByDefault: Boolean = true,
    /** The first API level on which [onByDefault] applies; below it the indicator is opt-in. */
    private val defaultFromSdk: Int = 0,
) {
    NETWORK(Area.NETWORK),
    MEMORY(Area.MEMORY),
    BATTERY(Area.BATTERY),
    CPU(Area.CPU),
    STORAGE(Area.MEMORY),
    SIGNAL(Area.NETWORK),
    SCREEN(Area.BATTERY),

    /** Sends probes to the internet, so it is opt-in. */
    LATENCY(Area.NETWORK, onByDefault = false),

    /**
     * On by default from Android 12, where it records only once the user granted "Nearby
     * devices". Below that no dialog asks, so the connection history is opt-in there.
     */
    BLUETOOTH(Area.BLUETOOTH, defaultFromSdk = Build.VERSION_CODES.S);

    /** Whether the switch starts on, on this device. */
    val defaultEnabled: Boolean get() = defaultEnabledOn(Build.VERSION.SDK_INT)

    fun defaultEnabledOn(sdk: Int): Boolean = onByDefault && sdk >= defaultFromSdk

    /** The DataStore key; `network_enabled` and `memory_enabled` predate the generic scheme. */
    val storedKey: String get() = "${name.lowercase()}_enabled"

    companion object {
        /** The released app had a CPU indicator here, which is gone. */
        fun fromStoredName(name: String?): Indicator? = entries.firstOrNull { it.name == name }

        private val entries = values()

        val defaults: Set<Indicator> = entries.filterTo(LinkedHashSet()) { it.defaultEnabled }
    }
}

/**
 * Data budgets per transport: a monthly limit from [billingDay] on, and an optional daily one.
 * Null means no budget. Bytes, as the history counts them.
 */
data class Budgets(
    val mobileMonthlyBytes: Long? = null,
    val mobileDailyBytes: Long? = null,
    val wifiMonthlyBytes: Long? = null,
    val wifiDailyBytes: Long? = null,
    val billingDay: Int = 1,
) {
    val any: Boolean get() = listOf(mobileMonthlyBytes, mobileDailyBytes, wifiMonthlyBytes, wifiDailyBytes).any { it != null }

    fun limit(scope: de.cubicmeta.mon.budget.BudgetScope, period: de.cubicmeta.mon.budget.BudgetPeriod): Long? =
        when (scope) {
            de.cubicmeta.mon.budget.BudgetScope.MOBILE ->
                if (period == de.cubicmeta.mon.budget.BudgetPeriod.MONTH) mobileMonthlyBytes else mobileDailyBytes
            de.cubicmeta.mon.budget.BudgetScope.WIFI ->
                if (period == de.cubicmeta.mon.budget.BudgetPeriod.MONTH) wifiMonthlyBytes else wifiDailyBytes
        }
}

data class Settings(
    val unit: SpeedUnit = SpeedUnit.BYTES,
    val iconContent: IconContent = IconContent.TOTAL,
    val startOnBoot: Boolean = true,
    val enabled: Set<Indicator> = Indicator.defaults,
    val memoryView: MemoryView = MemoryView.ANDROID,
    val startPage: AppPage = AppPage.OVERVIEW,
    val budgets: Budgets = Budgets(),
    /** Target of the opt-in latency probe. */
    val latencyHost: String = "1.1.1.1",
    val latencyPort: Int = 53,
    /** The values of the overview's live card. */
    val headerValues: Set<HeaderValue> = HeaderValue.defaults,
    /** The values of the notification title, at most [NotificationValue.MAX]. */
    val notificationValues: Set<NotificationValue> = NotificationValue.defaults,
    /**
     * The pinned notification with live values and the status bar icon. When off, the service
     * keeps running (Android requires a notification for that) but shows only a static line on
     * a minimal-importance channel, without an icon in the status bar.
     */
    val liveNotification: Boolean = true,
    /**
     * Whether the live notification shows on the lock screen. When off, a locked device does not
     * show it at all; the values appear after unlocking.
     */
    val lockScreenValues: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** The provider the speed test card was last set to; see [activeSpeedTestProvider]. */
    val speedTestProvider: SpeedTestProvider = SpeedTestProvider.LIBRESPEED,
    /** The LibreSpeed server picked from the list; null until the user picks one. */
    val libreSpeedServer: LibreSpeedServer? = null,
    /** The custom speed test target; the upload URL is optional. */
    val speedTestDownloadUrl: String = "",
    val speedTestUploadUrl: String = "",
) {
    /**
     * The providers the speed test card offers: LibreSpeed always, and the custom one once it
     * has a usable download URL.
     */
    val speedTestProviders: List<SpeedTestProvider>
        get() = buildList {
            add(SpeedTestProvider.LIBRESPEED)
            if (SpeedTestTarget.custom(speedTestDownloadUrl, speedTestUploadUrl) != null) add(SpeedTestProvider.CUSTOM)
        }

    /** The provider a test runs against: the chosen one while it is offered, LibreSpeed otherwise. */
    val activeSpeedTestProvider: SpeedTestProvider
        get() = speedTestProvider.takeIf { it in speedTestProviders } ?: SpeedTestProvider.LIBRESPEED

    val networkEnabled: Boolean get() = Indicator.NETWORK in enabled
    val memoryEnabled: Boolean get() = Indicator.MEMORY in enabled

    /** The app monitors only while at least one indicator is switched on. */
    val anyIndicatorEnabled: Boolean get() = enabled.isNotEmpty()

    fun enabledFor(indicator: Indicator): Boolean = indicator in enabled

    /** The indicators that are switched off. */
    val disabled: Set<Indicator> get() = Indicator.values().filterNotTo(LinkedHashSet()) { it in enabled }

    /**
     * Whether anything of [area] is being recorded: at least one of its indicators is on and
     * [supported] by the device. An inactive area's page is greyed out in the app.
     */
    fun areaActive(area: Area, supported: (Indicator) -> Boolean = { true }): Boolean =
        Indicator.values().any { it.area == area && enabledFor(it) && supported(it) }

    fun withIndicator(indicator: Indicator, enabled: Boolean): Settings =
        copy(enabled = if (enabled) this.enabled + indicator else this.enabled - indicator)

    /**
     * The icon content to show: the selected one when its indicator is on, otherwise the first
     * content whose indicator is on. Keeps the status bar from showing a permanent 0 for a
     * disabled metric.
     */
    fun iconContentToShow(): IconContent? =
        iconContent.takeIf { enabledFor(it.indicator) } ?: IconContent.values().firstOrNull { enabledFor(it.indicator) }
}

private val Context.dataStore by preferencesDataStore(name = "settings")

/**
 * The stored settings. The app uses the [Context] constructor; the [DataStore] one exists so a
 * unit test can run against a throw-away store.
 */
class SettingsRepository internal constructor(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.dataStore)

    private val unitKey = stringPreferencesKey("unit")
    private val iconContentKey = stringPreferencesKey("icon_content")
    private val startOnBootKey = booleanPreferencesKey("start_on_boot")
    private val memoryViewKey = stringPreferencesKey("memory_view")
    private val startPageKey = stringPreferencesKey("start_page")
    private val budgetMobileMonthKey = longPreferencesKey("budget_mobile_month")
    private val budgetMobileDayKey = longPreferencesKey("budget_mobile_day")
    private val budgetWifiMonthKey = longPreferencesKey("budget_wifi_month")
    private val budgetWifiDayKey = longPreferencesKey("budget_wifi_day")
    private val billingDayKey = intPreferencesKey("budget_billing_day")
    private val warnedBudgetsKey = stringSetPreferencesKey("budget_warned")
    private val latencyHostKey = stringPreferencesKey("latency_host")
    private val headerValuesKey = stringSetPreferencesKey("header_values")
    private val notificationValuesKey = stringSetPreferencesKey("notification_values")
    private val latencyPortKey = intPreferencesKey("latency_port")
    private val themeModeKey = stringPreferencesKey("theme_mode")
    private val liveNotificationKey = booleanPreferencesKey("live_notification")
    private val lockScreenValuesKey = booleanPreferencesKey("lock_screen_values")
    private val btNoAutoConnectKey = stringSetPreferencesKey("bt_no_autoconnect")
    private val onboardingDoneKey = booleanPreferencesKey("onboarding_done")
    private val speedTestProviderKey = stringPreferencesKey("speed_test_provider")
    private val libreNameKey = stringPreferencesKey("speed_test_libre_name")
    private val libreServerKey = stringPreferencesKey("speed_test_libre_server")
    private val libreDownloadKey = stringPreferencesKey("speed_test_libre_dl")
    private val libreUploadKey = stringPreferencesKey("speed_test_libre_ul")
    private val librePingKey = stringPreferencesKey("speed_test_libre_ping")
    private val speedTestDownloadUrlKey = stringPreferencesKey("speed_test_download_url")
    private val speedTestUploadUrlKey = stringPreferencesKey("speed_test_upload_url")

    /**
     * The stored settings. A preferences file that cannot be read (corruption surfaces as an
     * IOException) yields the defaults, so a collector never dies on it.
     */
    val settings: Flow<Settings> = store.data
        .map { prefs ->
            val defaults = Settings()
            Settings(
                unit = enumOrDefault(prefs[unitKey], defaults.unit),
                iconContent = IconContent.fromStoredName(prefs[iconContentKey]) ?: defaults.iconContent,
                startOnBoot = prefs[startOnBootKey] ?: defaults.startOnBoot,
                enabled = Indicator.values().filterTo(LinkedHashSet()) {
                    prefs[booleanPreferencesKey(it.storedKey)] ?: it.defaultEnabled
                },
                memoryView = enumOrDefault(prefs[memoryViewKey], defaults.memoryView),
                startPage = enumOrDefault(prefs[startPageKey], defaults.startPage),
                budgets = Budgets(
                    mobileMonthlyBytes = prefs[budgetMobileMonthKey],
                    mobileDailyBytes = prefs[budgetMobileDayKey],
                    wifiMonthlyBytes = prefs[budgetWifiMonthKey],
                    wifiDailyBytes = prefs[budgetWifiDayKey],
                    billingDay = prefs[billingDayKey] ?: defaults.budgets.billingDay,
                ),
                latencyHost = prefs[latencyHostKey]?.takeIf { it.isNotBlank() } ?: defaults.latencyHost,
                latencyPort = prefs[latencyPortKey]?.takeIf { it in 1..65535 } ?: defaults.latencyPort,
                headerValues = prefs[headerValuesKey]?.mapNotNullTo(LinkedHashSet()) { name ->
                    HeaderValue.values().firstOrNull { it.name == name }
                } ?: defaults.headerValues,
                notificationValues = prefs[notificationValuesKey]?.mapNotNullTo(LinkedHashSet()) { name ->
                    NotificationValue.values().firstOrNull { it.name == name }
                } ?: defaults.notificationValues,
                liveNotification = prefs[liveNotificationKey] ?: defaults.liveNotification,
                lockScreenValues = prefs[lockScreenValuesKey] ?: defaults.lockScreenValues,
                themeMode = enumOrDefault(prefs[themeModeKey], defaults.themeMode),
                speedTestProvider = enumOrDefault(prefs[speedTestProviderKey], defaults.speedTestProvider),
                libreSpeedServer = prefs[libreServerKey]?.takeIf { it.isNotBlank() }?.let { server ->
                    LibreSpeedServer(
                        name = prefs[libreNameKey] ?: server,
                        server = server,
                        downloadPath = prefs[libreDownloadKey] ?: "garbage.php",
                        uploadPath = prefs[libreUploadKey] ?: "empty.php",
                        pingPath = prefs[librePingKey] ?: "empty.php",
                    )
                },
                speedTestDownloadUrl = prefs[speedTestDownloadUrlKey] ?: defaults.speedTestDownloadUrl,
                speedTestUploadUrl = prefs[speedTestUploadUrlKey] ?: defaults.speedTestUploadUrl,
            )
        }
        .catch { emit(Settings()) }

    /** The budget warnings already shown, as "scope:period:periodStart:threshold" keys. */
    val warnedBudgetKeys: Flow<Set<String>> = store.data
        .map { it[warnedBudgetsKey] ?: emptySet() }
        .catch { emit(emptySet()) }

    /**
     * The Bluetooth devices (addresses) the user does not want to connect on their own. The app
     * cannot block a connect, so it reports one with a notification. Kept apart from [Settings]
     * so a device being removed from the Bluetooth list does not drop the mark.
     */
    val btNoAutoConnect: Flow<Set<String>> = store.data
        .map { it[btNoAutoConnectKey] ?: emptySet() }
        .catch { emit(emptySet()) }

    suspend fun setBtNoAutoConnect(address: String, marked: Boolean) = store.edit { prefs ->
        val current = prefs[btNoAutoConnectKey] ?: emptySet()
        prefs[btNoAutoConnectKey] = if (marked) current + address else current - address
    }

    /**
     * Whether the setup assistant was finished or skipped; null when it was never decided, which
     * is either a fresh install or an update from a version without the assistant. A file that
     * cannot be read counts as done, so a broken store does not force the assistant on the user.
     */
    val onboardingDone: Flow<Boolean?> = store.data
        .map { it[onboardingDoneKey] }
        .catch { emit(true) }

    suspend fun setOnboardingDone(done: Boolean) = store.edit { it[onboardingDoneKey] = done }

    suspend fun setWarnedBudgetKeys(keys: Set<String>) = store.edit { it[warnedBudgetsKey] = keys }

    suspend fun setHeaderValue(value: HeaderValue, shown: Boolean) = store.edit { prefs ->
        val current = prefs[headerValuesKey]?.mapNotNullTo(LinkedHashSet()) { name ->
            HeaderValue.values().firstOrNull { it.name == name }
        } ?: HeaderValue.defaults
        prefs[headerValuesKey] = (if (shown) current + value else current - value).map { it.name }.toSet()
    }

    /** Adds or removes a title value; a third one is refused, the UI greys the boxes out before that. */
    suspend fun setNotificationValue(value: NotificationValue, shown: Boolean) = store.edit { prefs ->
        val current = prefs[notificationValuesKey]?.mapNotNullTo(LinkedHashSet()) { name ->
            NotificationValue.values().firstOrNull { it.name == name }
        } ?: NotificationValue.defaults
        val next = if (shown) current + value else current - value
        if (next.size <= NotificationValue.MAX) prefs[notificationValuesKey] = next.map { it.name }.toSet()
    }

    suspend fun setLatencyTarget(host: String, port: Int) = store.edit {
        it[latencyHostKey] = host.trim()
        it[latencyPortKey] = port.coerceIn(1, 65535)
    }

    suspend fun setBudgets(budgets: Budgets) = store.edit { prefs ->
        fun put(key: Preferences.Key<Long>, value: Long?) {
            if (value == null || value <= 0) prefs.remove(key) else prefs[key] = value
        }
        put(budgetMobileMonthKey, budgets.mobileMonthlyBytes)
        put(budgetMobileDayKey, budgets.mobileDailyBytes)
        put(budgetWifiMonthKey, budgets.wifiMonthlyBytes)
        put(budgetWifiDayKey, budgets.wifiDailyBytes)
        prefs[billingDayKey] = budgets.billingDay.coerceIn(1, 28)
    }

    suspend fun setUnit(unit: SpeedUnit) = store.edit { it[unitKey] = unit.name }

    suspend fun setIconContent(content: IconContent) = store.edit { it[iconContentKey] = content.name }

    suspend fun setStartOnBoot(enabled: Boolean) = store.edit { it[startOnBootKey] = enabled }

    suspend fun setMemoryView(view: MemoryView) = store.edit { it[memoryViewKey] = view.name }

    suspend fun setStartPage(page: AppPage) = store.edit { it[startPageKey] = page.name }

    suspend fun setThemeMode(mode: ThemeMode) = store.edit { it[themeModeKey] = mode.name }

    suspend fun setLiveNotification(enabled: Boolean) = store.edit { it[liveNotificationKey] = enabled }

    suspend fun setLockScreenValues(shown: Boolean) = store.edit { it[lockScreenValuesKey] = shown }

    suspend fun setSpeedTestProvider(provider: SpeedTestProvider) = store.edit { it[speedTestProviderKey] = provider.name }

    /** Adds a catalog provider to the ones the speed test card offers, or takes it away again. */
    suspend fun setLibreSpeedServer(server: LibreSpeedServer) = store.edit {
        it[libreNameKey] = server.name
        it[libreServerKey] = server.server
        it[libreDownloadKey] = server.downloadPath
        it[libreUploadKey] = server.uploadPath
        it[librePingKey] = server.pingPath
    }

    suspend fun setSpeedTestUrls(downloadUrl: String, uploadUrl: String) = store.edit {
        it[speedTestDownloadUrlKey] = downloadUrl.trim()
        it[speedTestUploadUrlKey] = uploadUrl.trim()
    }

    suspend fun setIndicatorEnabled(indicator: Indicator, enabled: Boolean) =
        store.edit { it[booleanPreferencesKey(indicator.storedKey)] = enabled }

    private inline fun <reified E : Enum<E>> enumOrDefault(name: String?, default: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: default
}
