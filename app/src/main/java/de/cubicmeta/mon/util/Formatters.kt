package de.cubicmeta.mon.util

import java.util.Locale
import kotlin.math.abs

enum class SpeedUnit { BYTES, BITS }

/** A value/unit pair, kept separate so the status bar icon can draw them on two lines. */
data class FormattedValue(val value: String, val unit: String) {
    override fun toString() = "$value $unit"
}

object Formatters {
    private val byteRateUnits = listOf("B/s", "kB/s", "MB/s", "GB/s", "TB/s")
    private val bitRateUnits = listOf("b/s", "kb/s", "Mb/s", "Gb/s", "Tb/s")
    private val byteUnits = listOf("B", "kB", "MB", "GB", "TB", "PB")

    fun rate(bytesPerSecond: Double, unit: SpeedUnit, locale: Locale = Locale.getDefault()): FormattedValue =
        when (unit) {
            SpeedUnit.BYTES -> scale(bytesPerSecond, byteRateUnits, locale)
            SpeedUnit.BITS -> scale(bytesPerSecond * 8, bitRateUnits, locale)
        }

    fun bytes(bytes: Long, locale: Locale = Locale.getDefault()): FormattedValue =
        scale(bytes.toDouble(), byteUnits, locale)

    /** "< 1 min", "42 min", "1 h 28 min", "3 d 4 h": the two largest parts, rounded down. */
    fun duration(ms: Long): String {
        val minutes = ms.coerceAtLeast(0) / 60_000
        val hours = minutes / 60
        val days = hours / 24
        return when {
            minutes < 1 -> "< 1 min"
            hours < 1 -> "$minutes min"
            days < 1 -> if (minutes % 60 == 0L) "$hours h" else "$hours h ${minutes % 60} min"
            else -> if (hours % 24 == 0L) "$days d" else "$days d ${hours % 24} h"
        }
    }

    /**
     * Scales [raw] by powers of 1000 and keeps at most three significant digits:
     * one decimal below 10, none above, so the text fits the status bar icon.
     */
    private fun scale(raw: Double, units: List<String>, locale: Locale): FormattedValue {
        var value = if (raw.isFinite()) abs(raw) else 0.0
        var index = 0
        // 999.6 would round to "1000", so switch to the next unit before that happens.
        while (value >= 999.5 && index < units.lastIndex) {
            value /= 1000
            index++
        }
        val text = when {
            index == 0 -> String.format(locale, "%.0f", value)
            value < 9.95 -> String.format(locale, "%.1f", value)
            else -> String.format(locale, "%.0f", value)
        }
        return FormattedValue(text, units[index])
    }
}
