package de.cubicmeta.mon.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.TypefaceSpan
import java.util.Locale
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import de.cubicmeta.mon.IconContent
import de.cubicmeta.mon.R
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.AppPage
import de.cubicmeta.mon.alarm.Alarm
import de.cubicmeta.mon.ui.AlarmFormat
import de.cubicmeta.mon.ui.label
import de.cubicmeta.mon.budget.BudgetPeriod
import de.cubicmeta.mon.budget.BudgetScope
import de.cubicmeta.mon.budget.BudgetStatus
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.NotificationValue
import de.cubicmeta.mon.history.Bucket
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.sampling.LiveSeries
import kotlin.math.abs
import java.text.DateFormat
import java.util.Date
import de.cubicmeta.mon.sampling.GaugeReading
import de.cubicmeta.mon.sampling.LiveSpeed
import de.cubicmeta.mon.sampling.Transport
import de.cubicmeta.mon.ui.MainActivity
import de.cubicmeta.mon.util.FormattedValue
import de.cubicmeta.mon.util.Formatters
import de.cubicmeta.mon.util.SpeedUnit

/** A built notification plus the key that describes everything the user sees on it. */
data class NotificationUpdate(
    val notification: Notification?,
    val key: String,
)

class NotificationFactory(private val context: Context) {
    private val renderer = SpeedIconRenderer()
    private var lastIconText: String? = null
    private var lastIcon: IconCompat? = null

    fun createChannel() {
        // IMPORTANCE_DEFAULT (without sound or vibration): System UI, e.g. on Pixel, hides
        // the status bar icons of silent notifications, which would defeat the app.
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.channel_description)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        // Importance cannot be changed on an existing channel, so the old low-importance one is replaced.
        manager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        manager.createNotificationChannel(channel)
        // With the live values switched off the service still needs a notification; IMPORTANCE_MIN
        // keeps it out of the status bar and folds it at the bottom of the shade.
        manager.createNotificationChannel(
            NotificationChannel(
                MINIMAL_CHANNEL_ID,
                context.getString(R.string.minimal_channel_name),
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = context.getString(R.string.minimal_channel_description)
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
                setShowBadge(false)
            },
        )
        // Budget warnings are rare and should be heard, so they keep the default sound.
        manager.createNotificationChannel(
            NotificationChannel(
                BUDGET_CHANNEL_ID,
                context.getString(R.string.budget_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.budget_channel_description) },
        )
        // Alarms the user set up are meant to be noticed, so they keep the default sound too.
        manager.createNotificationChannel(
            NotificationChannel(
                ALARM_CHANNEL_ID,
                context.getString(R.string.alarm_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.alarm_channel_description) },
        )
    }

    /**
     * "Battery temperature above 42.0 °C" with the current value; a tap opens the page of the
     * metric. Each alarm has its own notification, so a repeat replaces the previous one.
     */
    fun alarmWarning(alarm: Alarm, value: Long, settings: Settings): Notification {
        val label = context.getString(alarm.metric.label)
        val duration = AlarmFormat.duration(alarm.minDurationMs)
        val title: String
        val text: String
        if (alarm.metric.isFlag) {
            title = context.getString(if (alarm.isAbove(value)) R.string.alarm_title_on else R.string.alarm_title_off, label)
            text = context.getString(R.string.alarm_text_flag, duration)
        } else {
            val limit = if (alarm.isAbove(value)) alarm.upper!! else alarm.lower!!
            title = context.getString(
                if (alarm.isAbove(value)) R.string.alarm_title_above else R.string.alarm_title_below,
                label, AlarmFormat.value(alarm.metric, limit, settings.unit),
            )
            text = context.getString(R.string.alarm_text, AlarmFormat.value(alarm.metric, value, settings.unit), duration)
        }
        val page = AppPage.entries.first { it.area == alarm.metric.indicator.area }
        val open = PendingIntent.getActivity(
            context, ALARM_NOTIFICATION_BASE + alarm.id.toInt(),
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_PAGE, page.name),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(context, ALARM_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mon)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(open)
            .setColor(ContextCompat.getColor(context, R.color.brand_teal))
            .setExtras(Bundle().apply {
                putCharSequence(Notification.EXTRA_TITLE, title)
                putCharSequence(Notification.EXTRA_TEXT, text)
            })
            .build()
    }

    /** "Mobile data: 83 % of the monthly budget" with the used/limit figures and the reset date. */
    fun budgetWarning(status: BudgetStatus, thresholdPercent: Int): Notification {
        val scope = context.getString(
            if (status.scope == BudgetScope.MOBILE) R.string.budget_scope_mobile else R.string.budget_scope_wifi,
        )
        val period = context.getString(
            if (status.period == BudgetPeriod.MONTH) R.string.budget_period_month else R.string.budget_period_day,
        )
        val title = context.getString(R.string.budget_warning_title, scope, maxOf(status.percent, thresholdPercent), period)
        val text = context.getString(
            R.string.budget_warning_text,
            Formatters.bytes(status.usedBytes).toString(), Formatters.bytes(status.limitBytes).toString(),
            DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(status.periodEndMs)),
        )
        return NotificationCompat.Builder(context, BUDGET_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mon)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(openApp())
            .setColor(ContextCompat.getColor(context, R.color.brand_teal))
            .setExtras(Bundle().apply {
                putCharSequence(Notification.EXTRA_TITLE, title)
                putCharSequence(Notification.EXTRA_TEXT, text)
            })
            .build()
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    /** The static stand-in for the live notification when the user switched the live values off. */
    fun minimal(): Notification {
        val title = context.getString(R.string.notification_minimal_title)
        val text = context.getString(R.string.notification_minimal_text)
        return NotificationCompat.Builder(context, MINIMAL_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mon)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp())
            .setColor(ContextCompat.getColor(context, R.color.brand_teal))
            .build()
    }

    /** Placeholder shown until the first sample is available. */
    fun initial(): Notification = builder()
        .setSmallIcon(R.drawable.ic_stat_mon)
        .setContentTitle(context.getString(R.string.notification_starting))
        .build()

    /**
     * Builds the notification for one tick together with its refresh key. The key covers
     * everything the user sees — title, body and the status bar icon — so the service can
     * skip the IPC only when the notification is truly unchanged.
     *
     * [transport] is the tracked network, not the transport of the last speed reading: with the
     * network indicator off there is no speed, yet the body must still name the network the
     * device is on.
     */
    fun build(
        speed: LiveSpeed?,
        gauge: GaugeReading?,
        today: Bucket?,
        settings: Settings,
        transport: Transport,
        series: LiveSeries? = null,
    ): NotificationUpdate {
        // Nothing live to render: one fixed key, so the loop posts it once and then stays quiet.
        if (!settings.liveNotification) return NotificationUpdate(minimal(), MINIMAL_KEY)
        val icon = iconText(iconValue(speed, gauge, settings, series), settings)
        val level = series?.get(SeriesId.BATTERY_LEVEL)?.takeIf { settings.enabledFor(Indicator.BATTERY) }
        val charging = (series?.get(SeriesId.BATTERY_CHARGING) ?: 0) > 0
        val cpu = series?.get(SeriesId.CPU_FREQ_PERMILLE)?.takeIf { settings.enabledFor(Indicator.CPU) }
        // Every part has a fixed width, so a changing value never moves the characters next to it.
        val available = linkedMapOf(
            NotificationValue.NETWORK to if (settings.networkEnabled && speed != null) {
                "↓ ${fixedRate(speed.rxBps, settings.unit)}  ↑ ${fixedRate(speed.txBps, settings.unit)}"
            } else {
                null
            },
            NotificationValue.MEMORY to if (settings.memoryEnabled && gauge != null) "RAM ${fixedPercent(percent(gauge.permille(settings.memoryView)))}" else null,
            NotificationValue.BATTERY to level?.let { "BAT ${fixedPercent(it)}" },
            NotificationValue.CPU to cpu?.let { "CPU ${fixedPercent(percent(it))}" },
        )
        val chosen = titleParts(available, settings.notificationValues)
        var title = buildTitle(chosen)
        // The charging mark goes last, where it cannot push anything around when it comes and goes.
        if (charging && NotificationValue.BATTERY in chosen) title += "⚡"
        val transportLabel = context.getString(transportLabel(transport))
        val text = if (today == null) transportLabel else context.getString(
            R.string.notification_today, transportLabel,
            Formatters.bytes(today.rx).toString(), Formatters.bytes(today.tx).toString(),
        )
        val notification = builder()
            .apply { if (!settings.lockScreenValues) hideOnLockScreen() }
            .setSmallIcon(icon(icon))
            .setContentTitle(monospace(title))
            .setContentText(text)
            // The service compares the key, not the extras; the extras keep the notification
            // self-describing for accessibility and any listener that reads the built object.
            .setExtras(Bundle().apply {
                putCharSequence(Notification.EXTRA_TITLE, title)
                putCharSequence(Notification.EXTRA_TEXT, text)
            })
            .build()
        return NotificationUpdate(notification, refreshKey(icon.toString(), title, text, settings.lockScreenValues))
    }

    private fun percent(permille: Long): Long = (permille + 5) / 10

    /** The title in a monospace face: the padded parts only line up when every glyph has one width. */
    private fun monospace(text: String): CharSequence = SpannableString(text).apply {
        setSpan(TypefaceSpan("monospace"), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    /**
     * The status bar icon, cached per rendered text. If the bitmap cannot be created
     * (e.g. out of memory) the static app icon is used so the notification is still
     * posted instead of throwing and killing the tick.
     */
    private fun icon(text: FormattedValue): IconCompat {
        val key = text.toString()
        lastIcon?.takeIf { key == lastIconText }?.let { return it }
        val rendered = runCatching { IconCompat.createWithBitmap(renderer.render(text)) }.getOrNull()
            ?: return IconCompat.createWithResource(context, R.drawable.ic_stat_mon)
        lastIcon = rendered
        lastIconText = key
        return rendered
    }

    /**
     * Left out of a secure lock screen altogether. VISIBILITY_PRIVATE would not do: Android shows
     * private notifications in full unless the user chose to hide sensitive content, which is
     * not the default.
     */
    private fun NotificationCompat.Builder.hideOnLockScreen() {
        setVisibility(NotificationCompat.VISIBILITY_SECRET)
    }

    private fun builder(): NotificationCompat.Builder {
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp())
            .setColor(ContextCompat.getColor(context, R.color.brand_teal))
    }

    companion object {
        const val CHANNEL_ID = "speed_status"
        const val BUDGET_CHANNEL_ID = "budget_warnings"
        const val ALARM_CHANNEL_ID = "alarms"
        const val MINIMAL_CHANNEL_ID = "background_minimal"
        private const val LEGACY_CHANNEL_ID = "speed"

        /** The refresh key of [minimal]; a live key always holds two line breaks, so they never collide. */
        const val MINIMAL_KEY = "minimal"
        const val NOTIFICATION_ID = 1
        private const val BUDGET_NOTIFICATION_BASE = 100
        private const val ALARM_NOTIFICATION_BASE = 1_000

        /** One notification per alarm, clear of the status and budget ids. */
        fun alarmNotificationId(alarm: Alarm): Int = ALARM_NOTIFICATION_BASE + alarm.id.toInt()

        /** One notification per budget, so a daily and a monthly warning can both stand. */
        fun budgetNotificationId(status: BudgetStatus): Int =
            BUDGET_NOTIFICATION_BASE + status.scope.ordinal * BudgetPeriod.entries.size + status.period.ordinal
        const val TITLE_STOPPED = "Monitoring stopped"

        /**
         * Pure so it can be unit tested; the order is network, memory, battery, CPU. A title
         * holds at most [MAX_TITLE_PARTS] parts: the first two that are switched on, so the line
         * keeps one stable shape instead of filling up and wrapping.
         */
        fun buildTitle(speedText: String?, memText: String?, batteryText: String? = null, cpuText: String? = null): String =
            buildTitle(
                titleParts(
                    linkedMapOf(
                        NotificationValue.NETWORK to speedText, NotificationValue.MEMORY to memText,
                        NotificationValue.BATTERY to batteryText, NotificationValue.CPU to cpuText,
                    ),
                    NotificationValue.entries.toSet(),
                ),
            )

        fun buildTitle(parts: Map<NotificationValue, String>): String =
            if (parts.isEmpty()) TITLE_STOPPED else parts.values.joinToString("  ")

        /**
         * The parts to show: the selected values that are available, in the fixed order network,
         * memory, battery, CPU, at most [MAX_TITLE_PARTS]. When none of the selected ones is
         * available (their indicators are off) the first available ones stand in, so the title
         * never reads "stopped" while something is being measured.
         */
        fun titleParts(available: Map<NotificationValue, String?>, selected: Set<NotificationValue>): Map<NotificationValue, String> {
            val present = available.filterValues { it != null }.mapValues { it.value!! }
            val chosen = present.filterKeys { it in selected }
            return (if (chosen.isEmpty()) present else chosen).entries.take(MAX_TITLE_PARTS).associate { it.key to it.value }
        }

        const val MAX_TITLE_PARTS = NotificationValue.MAX

        /**
         * A rate in a fixed 8-character shape, "1.2 kB/s", " 12 kB/s", "500 B/s ": the value is
         * at most three characters (the formatter keeps three significant digits) and the unit
         * is padded to four, so the title never changes width as the numbers move.
         */
        fun fixedRate(bytesPerSecond: Long, unit: SpeedUnit, locale: Locale = Locale.getDefault()): String {
            val formatted = Formatters.rate(bytesPerSecond.toDouble(), unit, locale)
            return formatted.value.padStart(VALUE_WIDTH) + " " + formatted.unit.padEnd(UNIT_WIDTH)
        }

        /** "  7%", " 79%", "100%": always four characters. */
        fun fixedPercent(percent: Long): String = percent.toString().padStart(VALUE_WIDTH) + "%"

        private const val VALUE_WIDTH = 3
        private const val UNIT_WIDTH = 4

        /**
         * Everything a tick can change on the notification. Switching the icon content
         * setting changes only the icon, so it must be part of the key or the status bar
         * icon would never update while title and body stay identical.
         */
        fun refreshKey(iconText: String, title: String, text: String, lockScreenValues: Boolean = true): String =
            "$iconText\n$title\n$text" + if (lockScreenValues) "" else "\nprivate"

        /**
         * The raw value the icon shows: a rate for the network contents, permille*1000 for memory
         * (in the memory view the settings select).
         * Uses [Settings.iconContentToShow], so a content whose indicator is switched off falls
         * back to an enabled one instead of showing a permanent 0.
         */
        fun iconValue(speed: LiveSpeed?, gauge: GaugeReading?, settings: Settings, series: LiveSeries? = null): Long =
            when (settings.iconContentToShow()) {
                IconContent.TOTAL, null -> speed?.let { it.rxBps + it.txBps } ?: 0
                IconContent.DOWNLOAD -> speed?.rxBps ?: 0
                IconContent.UPLOAD -> speed?.txBps ?: 0
                IconContent.MEMORY -> gauge?.permille(settings.memoryView)?.times(1_000) ?: 0
                IconContent.BATTERY_PERCENT -> series?.get(SeriesId.BATTERY_LEVEL)?.times(10_000) ?: 0
                IconContent.CPU_PERCENT -> series?.get(SeriesId.CPU_FREQ_PERMILLE)?.times(1_000) ?: 0
                IconContent.BATTERY_CURRENT -> series?.get(SeriesId.BATTERY_CURRENT_UA) ?: 0
            }

        fun transportLabel(transport: Transport) = when (transport) {
            Transport.WIFI -> R.string.transport_wifi
            Transport.MOBILE -> R.string.transport_mobile
            Transport.ETHERNET -> R.string.transport_ethernet
            Transport.VPN -> R.string.transport_vpn
            Transport.OTHER -> R.string.transport_other
            Transport.NONE -> R.string.transport_none
        }

        /**
         * The status bar icon shows a rate for the network contents, a percentage for the
         * gauge contents, judged on the content that [Settings.iconContentToShow] picks. Pure so
         * it can be unit tested; gauge values arrive permille * 1000.
         */
        fun iconText(iconValue: Long, settings: Settings): FormattedValue = when (settings.iconContentToShow()) {
            IconContent.MEMORY, IconContent.BATTERY_PERCENT, IconContent.CPU_PERCENT ->
                FormattedValue(((iconValue / 1_000 + 5) / 10).toString(), "%")
            // The magnitude only: the sign is the charging state, which the title shows.
            IconContent.BATTERY_CURRENT -> FormattedValue((abs(iconValue) / 1_000).toString(), "mA")
            else -> Formatters.rate(iconValue.toDouble(), settings.unit)
        }
    }
}
