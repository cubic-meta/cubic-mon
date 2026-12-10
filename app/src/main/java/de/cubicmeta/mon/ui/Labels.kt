package de.cubicmeta.mon.ui

import androidx.annotation.StringRes
import de.cubicmeta.mon.Area
import de.cubicmeta.mon.HeaderValue
import de.cubicmeta.mon.IconContent
import de.cubicmeta.mon.NotificationValue
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.R
import de.cubicmeta.mon.alarm.AlarmMetric

@get:StringRes
val Indicator.label: Int
    get() = when (this) {
        Indicator.NETWORK -> R.string.indicator_network
        Indicator.MEMORY -> R.string.indicator_memory
        Indicator.BATTERY -> R.string.indicator_battery
        Indicator.CPU -> R.string.indicator_cpu
        Indicator.STORAGE -> R.string.indicator_storage
        Indicator.SIGNAL -> R.string.indicator_signal
        Indicator.SCREEN -> R.string.indicator_screen
        Indicator.LATENCY -> R.string.indicator_latency
        Indicator.BLUETOOTH -> R.string.indicator_bluetooth
    }

@get:StringRes
val IconContent.label: Int
    get() = when (this) {
        IconContent.TOTAL -> R.string.icon_total
        IconContent.DOWNLOAD -> R.string.icon_download
        IconContent.UPLOAD -> R.string.icon_upload
        IconContent.MEMORY -> R.string.icon_memory
        IconContent.BATTERY_PERCENT -> R.string.icon_battery_percent
        IconContent.BATTERY_CURRENT -> R.string.icon_battery_current
        IconContent.CPU_PERCENT -> R.string.icon_cpu_percent
    }

@get:StringRes
val HeaderValue.label: Int
    get() = when (this) {
        HeaderValue.NETWORK -> R.string.header_network
        HeaderValue.MEMORY -> R.string.header_memory
        HeaderValue.CPU -> R.string.header_cpu
    }

@get:StringRes
val NotificationValue.label: Int
    get() = when (this) {
        NotificationValue.NETWORK -> R.string.header_network
        NotificationValue.MEMORY -> R.string.header_memory
        NotificationValue.BATTERY -> R.string.notification_battery
        NotificationValue.CPU -> R.string.header_cpu
    }

@get:StringRes
val Area.label: Int
    get() = when (this) {
        Area.BATTERY -> R.string.area_battery
        Area.CPU -> R.string.area_cpu
        Area.MEMORY -> R.string.area_memory
        Area.NETWORK -> R.string.area_network
        Area.BLUETOOTH -> R.string.area_bluetooth
    }

@get:StringRes
val AlarmMetric.label: Int
    get() = when (this) {
        AlarmMetric.BATTERY_LEVEL -> R.string.alarm_metric_battery_level
        AlarmMetric.BATTERY_CURRENT -> R.string.alarm_metric_battery_current
        AlarmMetric.BATTERY_TEMPERATURE -> R.string.alarm_metric_battery_temperature
        AlarmMetric.BATTERY_VOLTAGE -> R.string.alarm_metric_battery_voltage
        AlarmMetric.BATTERY_CHARGING -> R.string.alarm_metric_battery_charging
        AlarmMetric.SCREEN_ON -> R.string.alarm_metric_screen_on
        AlarmMetric.CPU_FREQUENCY -> R.string.alarm_metric_cpu_frequency
        AlarmMetric.CPU_CLUSTER_0 -> R.string.alarm_metric_cpu_cluster_0
        AlarmMetric.CPU_CLUSTER_1 -> R.string.alarm_metric_cpu_cluster_1
        AlarmMetric.CPU_CLUSTER_2 -> R.string.alarm_metric_cpu_cluster_2
        AlarmMetric.CPU_CLUSTER_3 -> R.string.alarm_metric_cpu_cluster_3
        AlarmMetric.THERMAL_STATUS -> R.string.alarm_metric_thermal_status
        AlarmMetric.THERMAL_HEADROOM -> R.string.alarm_metric_thermal_headroom
        AlarmMetric.RAM_USED -> R.string.alarm_metric_ram_used
        AlarmMetric.SWAP_USED -> R.string.alarm_metric_swap_used
        AlarmMetric.LOW_MEMORY -> R.string.alarm_metric_low_memory
        AlarmMetric.STORAGE_FREE -> R.string.alarm_metric_storage_free
        AlarmMetric.NET_DOWN -> R.string.alarm_metric_net_down
        AlarmMetric.NET_UP -> R.string.alarm_metric_net_up
        AlarmMetric.WIFI_RSSI -> R.string.alarm_metric_wifi_rssi
        AlarmMetric.WIFI_LINK -> R.string.alarm_metric_wifi_link
        AlarmMetric.MOBILE_DBM -> R.string.alarm_metric_mobile_dbm
        AlarmMetric.MOBILE_LEVEL -> R.string.alarm_metric_mobile_level
        AlarmMetric.LATENCY -> R.string.alarm_metric_latency
        AlarmMetric.PACKET_LOSS -> R.string.alarm_metric_packet_loss
        AlarmMetric.BLUETOOTH_ON -> R.string.alarm_metric_bluetooth_on
        AlarmMetric.BLUETOOTH_CONNECTED -> R.string.alarm_metric_bluetooth_connected
    }
