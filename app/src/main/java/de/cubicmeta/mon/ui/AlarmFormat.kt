package de.cubicmeta.mon.ui

import de.cubicmeta.mon.alarm.AlarmMetric
import de.cubicmeta.mon.util.Formatters
import de.cubicmeta.mon.util.SpeedUnit
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/** Text for alarm values and limits; pure, so the conversions are unit testable. */
object AlarmFormat {
    /** A stored value as the app shows it elsewhere: "42.0 °C", "1.2 MB/s", "81 %". */
    fun value(metric: AlarmMetric, stored: Long, speedUnit: SpeedUnit, locale: Locale = Locale.getDefault()): String =
        when (val unit = metric.unit) {
            null -> Formatters.rate(stored.toDouble(), speedUnit, locale).toString()
            else -> SeriesFormat.of(unit, stored, locale)
        }

    /** "10 s" below a minute, "5 min", "1 h" above. */
    fun duration(ms: Long): String = if (ms < 60_000) "${ms / 1_000} s" else Formatters.duration(ms)

    /** A limit for the edit field in the display unit: at most two decimals, no trailing zeros. */
    fun field(metric: AlarmMetric, stored: Long, speedUnit: SpeedUnit): String =
        BigDecimal(metric.toDisplay(stored, speedUnit)).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

    /** What the user typed: comma or point, a minus sign, or empty for no limit. */
    fun parse(text: String): Double? = text.trim().replace(',', '.').replace('−', '-').takeIf { it.isNotEmpty() }?.toDoubleOrNull()
}
