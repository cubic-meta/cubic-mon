package de.cubicmeta.mon.ui

import androidx.annotation.StringRes
import de.cubicmeta.mon.R
import de.cubicmeta.mon.history.SeriesUnit
import de.cubicmeta.mon.util.Formatters
import java.util.Locale

/** Text for the stored integers of every [SeriesUnit]; pure, so the pages' lines are testable. */
object SeriesFormat {
    fun of(unit: SeriesUnit, value: Double, locale: Locale = Locale.getDefault()): String = when (unit) {
        SeriesUnit.PERCENT -> String.format(locale, "%.0f %%", value)
        SeriesUnit.PERMILLE, SeriesUnit.FLAG -> String.format(locale, "%.0f %%", value / 10)
        SeriesUnit.MICROAMPERE -> String.format(locale, "%.0f mA", value / 1_000)
        SeriesUnit.DECI_CELSIUS -> String.format(locale, "%.1f °C", value / 10)
        SeriesUnit.MILLIVOLT -> String.format(locale, "%.2f V", value / 1_000)
        SeriesUnit.KILOHERTZ -> frequency(value, locale)
        SeriesUnit.LEVEL -> String.format(locale, "%.0f", value)
        SeriesUnit.KILOBYTE -> Formatters.bytes((value * 1_024).toLong(), locale).toString()
        SeriesUnit.DBM -> String.format(locale, "%.0f dBm", value)
        SeriesUnit.MBPS -> String.format(locale, "%.0f Mb/s", value)
        SeriesUnit.MILLISECONDS -> String.format(locale, "%.0f ms", value)
    }

    fun of(unit: SeriesUnit, value: Long, locale: Locale = Locale.getDefault()): String = of(unit, value.toDouble(), locale)

    /** "1.84 GHz" from 1 GHz up, "610 MHz" below. */
    fun frequency(khz: Double, locale: Locale = Locale.getDefault()): String =
        if (khz >= 1_000_000) String.format(locale, "%.2f GHz", khz / 1_000_000) else String.format(locale, "%.0f MHz", khz / 1_000)

    /** The name of a `PowerManager` thermal status level. */
    @StringRes
    fun thermalStatus(level: Long): Int = when (level) {
        0L -> R.string.thermal_none
        1L -> R.string.thermal_light
        2L -> R.string.thermal_moderate
        3L -> R.string.thermal_severe
        4L -> R.string.thermal_critical
        5L -> R.string.thermal_emergency
        else -> R.string.thermal_shutdown
    }

    /** "78 % · −420 mA · 31.2 °C", with a charging mark; parts that are missing are left out. */
    fun batteryLine(levelPercent: Long?, currentUa: Long?, tempDeciC: Long?, charging: Boolean, locale: Locale = Locale.getDefault()): String =
        listOfNotNull(
            levelPercent?.let { of(SeriesUnit.PERCENT, it, locale) + if (charging) " ⚡" else "" },
            currentUa?.let { of(SeriesUnit.MICROAMPERE, it, locale) },
            tempDeciC?.let { of(SeriesUnit.DECI_CELSIUS, it, locale) },
        ).joinToString(SEPARATOR)

    /** "45 % · 1.84 GHz · Nominal". */
    fun cpuLine(permille: Long?, fastestKhz: Long?, thermalName: String?, locale: Locale = Locale.getDefault()): String =
        listOfNotNull(
            permille?.let { of(SeriesUnit.PERMILLE, it, locale) },
            fastestKhz?.let { frequency(it.toDouble(), locale) },
            thermalName,
        ).joinToString(SEPARATOR)

    /** "Wi-Fi −61 dBm · Mobile −95 dBm". */
    fun signalLine(wifiLabel: String, wifiDbm: Long?, mobileLabel: String, mobileDbm: Long?, locale: Locale = Locale.getDefault()): String? =
        listOfNotNull(
            wifiDbm?.let { "$wifiLabel ${of(SeriesUnit.DBM, it, locale)}" },
            mobileDbm?.let { "$mobileLabel ${of(SeriesUnit.DBM, it, locale)}" },
        ).takeIf { it.isNotEmpty() }?.joinToString(SEPARATOR)

    const val SEPARATOR = " · "
}
