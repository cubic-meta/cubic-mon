package de.cubicmeta.mon.history

import de.cubicmeta.mon.Indicator

/** How a series' stored integer is to be read. */
enum class SeriesUnit {
    PERCENT,
    PERMILLE,
    MICROAMPERE,
    DECI_CELSIUS,
    MILLIVOLT,
    FLAG,
    KILOHERTZ,
    LEVEL,
    KILOBYTE,
    DBM,
    MBPS,
    MILLISECONDS,
}

/**
 * Every gauge-style value the app keeps a history of, apart from RAM, which has its own table
 * with stacked bands. [id] is what the database stores: never renumber, only append.
 *
 * [finestTier] is the finest tier a series is kept in; a slowly changing value such as free
 * storage at one-second resolution would only be noise and rows. [maxPlausible] bounds the
 * absolute value: anything beyond it is dropped as garbage, which also keeps the weighted sum
 * of a day bucket (value × 86 400 000 ms) inside a Long.
 */
enum class SeriesId(
    val id: Int,
    val indicator: Indicator,
    val finestTier: Tier,
    val unit: SeriesUnit,
    val maxPlausible: Long,
) {
    BATTERY_LEVEL(1, Indicator.BATTERY, Tier.TEN_SECONDS, SeriesUnit.PERCENT, 100),
    BATTERY_CURRENT_UA(2, Indicator.BATTERY, Tier.TEN_SECONDS, SeriesUnit.MICROAMPERE, 100_000_000),
    BATTERY_TEMP_DECI_C(3, Indicator.BATTERY, Tier.TEN_SECONDS, SeriesUnit.DECI_CELSIUS, 10_000),
    BATTERY_VOLTAGE_MV(4, Indicator.BATTERY, Tier.TEN_SECONDS, SeriesUnit.MILLIVOLT, 1_000_000),
    BATTERY_CHARGING(5, Indicator.BATTERY, Tier.TEN_SECONDS, SeriesUnit.FLAG, 1_000),

    CPU_FREQ_PERMILLE(10, Indicator.CPU, Tier.SECOND, SeriesUnit.PERMILLE, 1_000),
    CPU_CLUSTER_0_KHZ(11, Indicator.CPU, Tier.SECOND, SeriesUnit.KILOHERTZ, 100_000_000),
    CPU_CLUSTER_1_KHZ(12, Indicator.CPU, Tier.SECOND, SeriesUnit.KILOHERTZ, 100_000_000),
    CPU_CLUSTER_2_KHZ(13, Indicator.CPU, Tier.SECOND, SeriesUnit.KILOHERTZ, 100_000_000),
    CPU_CLUSTER_3_KHZ(14, Indicator.CPU, Tier.SECOND, SeriesUnit.KILOHERTZ, 100_000_000),
    THERMAL_STATUS(15, Indicator.CPU, Tier.TEN_SECONDS, SeriesUnit.LEVEL, 10),
    THERMAL_HEADROOM_PERMILLE(16, Indicator.CPU, Tier.TEN_SECONDS, SeriesUnit.PERMILLE, 100_000),

    SWAP_USED_KB(20, Indicator.MEMORY, Tier.MINUTE, SeriesUnit.KILOBYTE, 100_000_000_000),
    LOW_MEMORY(21, Indicator.MEMORY, Tier.TEN_SECONDS, SeriesUnit.FLAG, 1_000),
    STORAGE_FREE_KB(22, Indicator.STORAGE, Tier.MINUTE, SeriesUnit.KILOBYTE, 100_000_000_000),

    WIFI_RSSI_DBM(30, Indicator.SIGNAL, Tier.TEN_SECONDS, SeriesUnit.DBM, 1_000),
    WIFI_LINK_MBPS(31, Indicator.SIGNAL, Tier.TEN_SECONDS, SeriesUnit.MBPS, 1_000_000),
    MOBILE_DBM(32, Indicator.SIGNAL, Tier.TEN_SECONDS, SeriesUnit.DBM, 1_000),
    MOBILE_LEVEL(33, Indicator.SIGNAL, Tier.TEN_SECONDS, SeriesUnit.LEVEL, 10),

    LATENCY_MS(40, Indicator.LATENCY, Tier.TEN_SECONDS, SeriesUnit.MILLISECONDS, 100_000),
    LOSS_PERMILLE(41, Indicator.LATENCY, Tier.TEN_SECONDS, SeriesUnit.PERMILLE, 1_000),

    SCREEN_ON(50, Indicator.SCREEN, Tier.MINUTE, SeriesUnit.FLAG, 1_000),

    BLUETOOTH_ON(60, Indicator.BLUETOOTH, Tier.MINUTE, SeriesUnit.FLAG, 1_000),
    BLUETOOTH_CONNECTED(61, Indicator.BLUETOOTH, Tier.MINUTE, SeriesUnit.LEVEL, 1_000);

    /** The tiers this series is stored in: [finestTier] and every coarser one. */
    val tiers: List<Tier> get() = Tier.entries.filter { it.ordinal >= finestTier.ordinal }

    companion object {
        private val byId = entries.associateBy { it.id }

        /** Null for an id this build does not know (a row written by a newer version). */
        fun fromId(id: Int): SeriesId? = byId[id]

        fun forIndicator(indicator: Indicator): List<SeriesId> = entries.filter { it.indicator == indicator }
    }
}
