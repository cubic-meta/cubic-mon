package de.cubicmeta.mon.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.alarm.AlarmMonitor
import de.cubicmeta.mon.budget.BudgetMonitor
import de.cubicmeta.mon.container
import de.cubicmeta.mon.history.Bucket
import de.cubicmeta.mon.sampling.GaugeReading
import de.cubicmeta.mon.sampling.LiveSpeed
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Samples the traffic counters, records them into the history and keeps the status bar
 * notification up to date. Ticks every second while the screen is on, every 30 s otherwise.
 * The loop itself lives in [MonitorLoop] so it can be tested with a fake clock.
 */
class MonitorService : LifecycleService() {
    private val container by lazy { applicationContext.container }
    private lateinit var notifications: NotificationFactory

    @Volatile
    private var screenOn = true
    private val wake = Channel<Unit>(Channel.CONFLATED)

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            screenOn = intent.action == Intent.ACTION_SCREEN_ON
            container.screenOn = screenOn
            if (screenOn) wake.trySend(Unit)
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        notifications = NotificationFactory(this).apply { createChannel() }
        ServiceCompat.startForeground(
            this, NotificationFactory.NOTIFICATION_ID, notifications.initial(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            },
        )
        screenOn = getSystemService(PowerManager::class.java).isInteractive
        container.screenOn = screenOn
        ContextCompat.registerReceiver(
            this, screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        lifecycleScope.launch { run() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        unregisterReceiver(screenReceiver)
        container.bluetooth.stop()
        // The scope is cancelled after super.onDestroy(); persist what is still in memory.
        // The database writes must not run on the main thread, and they must survive the
        // scope cancellation, hence a plain thread with a bounded join.
        val flushThread = Thread {
            runBlocking(NonCancellable) {
                container.history.flush()
                container.gaugeHistory.flush()
                container.seriesHistory.flush()
            }
        }
        flushThread.start()
        try {
            flushThread.join(FLUSH_JOIN_MS)
        } finally {
            super.onDestroy()
        }
    }

    private suspend fun run() {
        val settingsFlow = container.settings.settings
        // Sample only with the stored settings: the defaults would tick a metric the user
        // switched off, and the first notification would show the wrong content.
        val first = awaitFirstSettings(settingsFlow, FIRST_SETTINGS_TIMEOUT_MS)
        if (first == null) {
            // A store that never answers must not keep a foreground service running.
            stopSelf()
            return
        }
        val settings = settingsFlow.stateIn(lifecycleScope, SharingStarted.Eagerly, first)
        settings.onEach {
            container.latencyTarget = it.latencyHost to it.latencyPort
            container.bluetooth.sync(it.enabledFor(Indicator.BLUETOOTH))
        }.launchIn(lifecycleScope)
        val manager = NotificationManagerCompat.from(this)
        // The loop refreshes the notification only while the screen is on; a service started at
        // boot with the live values off must not keep the "Measuring…" placeholder until then.
        if (!first.liveNotification && manager.areNotificationsEnabled()) {
            manager.notify(NotificationFactory.NOTIFICATION_ID, notifications.minimal())
        }
        val alarms = container.alarms.alarms.stateIn(lifecycleScope, SharingStarted.Eagerly, emptyList())
        MonitorLoop(
            wallClock = container.wallClock,
            screenOn = { screenOn },
            wake = wake,
            settings = settings,
            sampler = container.newSampler(),
            gaugeSampler = container.newGaugeSampler(),
            seriesSampler = container.newSeriesSampler(),
            history = container.history.asHistorySink(),
            gaugeHistory = container.gaugeHistory.asGaugeSink(),
            seriesHistory = container.seriesHistory.asSeriesSink(),
            publishSpeed = { container.liveSpeed.update(it) },
            publishGauge = { container.gauge.update(it) },
            publishSeries = { container.liveSeries.update(it) },
            currentTransport = { container.transport.current() },
            notifications = notifications.asNotificationSink(),
            postNotification = { update ->
                val notification = update.notification
                if (notification != null && manager.areNotificationsEnabled()) {
                    manager.notify(NotificationFactory.NOTIFICATION_ID, notification)
                }
            },
            stopSelf = { stopSelf() },
            interfaces = container.newInterfaceSampler(),
            publishInterfaces = { container.liveInterfaces.update(it) },
            bluetooth = object : BluetoothSink {
                override suspend fun everyMinute(nowMs: Long, settings: Settings) =
                    container.bluetooth.everyMinute(settings.enabledFor(Indicator.BLUETOOTH), nowMs)
            },
            budgets = BudgetMonitor(
                days = { container.history.days(it) },
                warnedKeys = { container.settings.warnedBudgetKeys.first() },
                saveWarned = { container.settings.setWarnedBudgetKeys(it) },
                notify = { status, threshold ->
                    if (manager.areNotificationsEnabled()) {
                        manager.notify(NotificationFactory.budgetNotificationId(status), notifications.budgetWarning(status, threshold))
                    }
                },
            ),
            alarms = AlarmMonitor(
                alarms = { alarms.value },
                saveState = { id, firing, last -> container.alarms.saveState(id, firing, last) },
                notify = { alarm, value ->
                    if (manager.areNotificationsEnabled()) {
                        manager.notify(NotificationFactory.alarmNotificationId(alarm), notifications.alarmWarning(alarm, value, settings.value))
                    }
                },
            ),
        ).run()
    }

    companion object {
        /**
         * True while a service instance is alive. The system can kill a foreground service, so
         * the UI uses this to re-arm it when indicators are switched on.
         */
        @Volatile
        var isRunning = false
            private set

        private const val FIRST_SETTINGS_TIMEOUT_MS = 5_000L
        private const val FLUSH_JOIN_MS = 2_000L

        /**
         * The first value of the settings store, or null when it stays silent for
         * [timeoutMs]. A store whose file is unreadable completes through its catch, so the
         * timeout only covers a store that never emits at all.
         */
        internal suspend fun awaitFirstSettings(source: Flow<Settings>, timeoutMs: Long): Settings? =
            withTimeoutOrNull(timeoutMs) { source.first() }

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, MonitorService::class.java))
        }
    }
}
