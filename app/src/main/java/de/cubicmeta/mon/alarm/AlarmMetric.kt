package de.cubicmeta.mon.alarm

import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.history.SeriesUnit
import de.cubicmeta.mon.util.SpeedUnit
import kotlin.math.roundToLong

/**
 * Every value an alarm can watch: each history series, plus the RAM usage and the network speed,
 * which come from their own pipelines. The database stores the [name]: never rename, only append.
 *
 * Limits are kept as the stored integers of the value (permille, µA, kB, B/s …); the user types
 * them in [displayUnit], and [toStored]/[toDisplay] convert between the two.
 */
enum class AlarmMetric(val indicator: Indicator, val series: SeriesId?) {
    BATTERY_LEVEL(SeriesId.BATTERY_LEVEL),
    BATTERY_CURRENT(SeriesId.BATTERY_CURRENT_UA),
    BATTERY_TEMPERATURE(SeriesId.BATTERY_TEMP_DECI_C),
    BATTERY_VOLTAGE(SeriesId.BATTERY_VOLTAGE_MV),
    BATTERY_CHARGING(SeriesId.BATTERY_CHARGING),
    SCREEN_ON(SeriesId.SCREEN_ON),

    CPU_FREQUENCY(SeriesId.CPU_FREQ_PERMILLE),
    CPU_CLUSTER_0(SeriesId.CPU_CLUSTER_0_KHZ),
    CPU_CLUSTER_1(SeriesId.CPU_CLUSTER_1_KHZ),
    CPU_CLUSTER_2(SeriesId.CPU_CLUSTER_2_KHZ),
    CPU_CLUSTER_3(SeriesId.CPU_CLUSTER_3_KHZ),
    THERMAL_STATUS(SeriesId.THERMAL_STATUS),
    THERMAL_HEADROOM(SeriesId.THERMAL_HEADROOM_PERMILLE),

    RAM_USED(Indicator.MEMORY, null),
    SWAP_USED(SeriesId.SWAP_USED_KB),
    LOW_MEMORY(SeriesId.LOW_MEMORY),
    STORAGE_FREE(SeriesId.STORAGE_FREE_KB),

    NET_DOWN(Indicator.NETWORK, null),
    NET_UP(Indicator.NETWORK, null),
    WIFI_RSSI(SeriesId.WIFI_RSSI_DBM),
    WIFI_LINK(SeriesId.WIFI_LINK_MBPS),
    MOBILE_DBM(SeriesId.MOBILE_DBM),
    MOBILE_LEVEL(SeriesId.MOBILE_LEVEL),
    LATENCY(SeriesId.LATENCY_MS),
    PACKET_LOSS(SeriesId.LOSS_PERMILLE),

    BLUETOOTH_ON(SeriesId.BLUETOOTH_ON),
    BLUETOOTH_CONNECTED(SeriesId.BLUETOOTH_CONNECTED);

    constructor(series: SeriesId) : this(series.indicator, series)

    /** How the stored integer is to be read; null for the network speed, which is in B/s. */
    val unit: SeriesUnit?
        get() = when (this) {
            RAM_USED -> SeriesUnit.PERMILLE
            NET_DOWN, NET_UP -> null
            else -> series!!.unit
        }

    /** An on/off value: the alarm fires while it is on (or off) instead of beyond a number. */
    val isFlag: Boolean get() = unit == SeriesUnit.FLAG

    /** Stored units per display unit; the speed depends on the bytes/bits setting. */
    private fun factor(speedUnit: SpeedUnit): Double = when (unit) {
        null -> if (speedUnit == SpeedUnit.BITS) 1_000_000.0 / 8 else 1_000_000.0
        SeriesUnit.PERCENT, SeriesUnit.LEVEL, SeriesUnit.DBM, SeriesUnit.MBPS, SeriesUnit.MILLISECONDS -> 1.0
        SeriesUnit.PERMILLE, SeriesUnit.FLAG, SeriesUnit.DECI_CELSIUS -> 10.0
        SeriesUnit.MICROAMPERE, SeriesUnit.MILLIVOLT, SeriesUnit.KILOHERTZ -> 1_000.0
        // Shown as GB the way the rest of the app scales: kB × 1024 bytes, then powers of 1000.
        SeriesUnit.KILOBYTE -> 1_000_000_000.0 / 1_024
    }

    /** The text after a limit field: "%", "mA", "°C", "V", "MHz", "GB", "MB/s" … */
    fun displayUnit(speedUnit: SpeedUnit): String = when (unit) {
        null -> if (speedUnit == SpeedUnit.BITS) "Mb/s" else "MB/s"
        SeriesUnit.PERCENT, SeriesUnit.PERMILLE, SeriesUnit.FLAG -> "%"
        SeriesUnit.MICROAMPERE -> "mA"
        SeriesUnit.DECI_CELSIUS -> "°C"
        SeriesUnit.MILLIVOLT -> "V"
        SeriesUnit.KILOHERTZ -> "MHz"
        SeriesUnit.LEVEL -> ""
        SeriesUnit.KILOBYTE -> "GB"
        SeriesUnit.DBM -> "dBm"
        SeriesUnit.MBPS -> "Mb/s"
        SeriesUnit.MILLISECONDS -> "ms"
    }

    fun toStored(display: Double, speedUnit: SpeedUnit): Long = (display * factor(speedUnit)).roundToLong()

    fun toDisplay(stored: Long, speedUnit: SpeedUnit): Double = stored / factor(speedUnit)

    companion object {
        private val bySeries = entries.filter { it.series != null }.associateBy { it.series }

        /** The metric of a history series; every series has one. */
        fun forSeries(series: SeriesId): AlarmMetric? = bySeries[series]

        /** Null for a name this build does not know (written by a newer version). */
        fun fromStoredName(name: String): AlarmMetric? = entries.firstOrNull { it.name == name }

        /** A flag's stored value is 0 or 1000; the middle tells the two apart. */
        const val FLAG_THRESHOLD = 500L
    }
}
