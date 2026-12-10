package de.cubicmeta.mon.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.R
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.history.SeriesBucket
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.history.SeriesUnit
import de.cubicmeta.mon.sampling.LiveSeries
import androidx.compose.ui.unit.dp

/** Battery level, current, temperature and voltage, live and over time, plus screen-on time. */
@Composable
fun BatteryPage(
    live: LiveSeries?,
    settings: Settings,
    state: HistoryState?,
    range: HistoryRange,
    onRangeChange: (HistoryRange) -> Unit,
    /** The alarms card of the page, placed above the permissions. */
    alarms: @Composable () -> Unit = {},
) {
    val locale = LocalLocale.current.platformLocale
    val enabled = settings.enabledFor(Indicator.BATTERY)
    // While the indicator is off the card stays, with "N/A" instead of the values; the banner
    // on top of the page says why.
    val charging = live?.get(SeriesId.BATTERY_CHARGING)?.let { it > 0 } ?: false
    LiveCard(
        label = when {
            !enabled -> stringResource(R.string.indicator_battery)
            charging -> stringResource(R.string.battery_charging)
            else -> stringResource(R.string.battery_discharging)
        },
        extra = extra@{
            if (!enabled) return@extra
            val facts = listOfNotNull(
                live?.get(SeriesId.BATTERY_VOLTAGE_MV)?.let { SeriesFormat.of(SeriesUnit.MILLIVOLT, it, locale) },
                batteryDrainPerHour(state, range)?.let { stringResource(R.string.battery_drain, String.format(locale, "%.1f %%", it)) },
            )
            if (facts.isNotEmpty()) FactsLine(facts.joinToString(SeriesFormat.SEPARATOR))
        },
    ) {
        BigValue(stringResource(R.string.battery_level), live?.get(SeriesId.BATTERY_LEVEL)?.toString(), "%", chartColor(0), off = !enabled)
        BigValue(
            stringResource(R.string.battery_current),
            live?.get(SeriesId.BATTERY_CURRENT_UA)?.let { (it / 1_000).toString() }, "mA", chartColor(1),
            info = SeriesId.BATTERY_CURRENT_UA.info,
            off = !enabled,
        )
        BigValue(
            stringResource(R.string.battery_temperature),
            live?.get(SeriesId.BATTERY_TEMP_DECI_C)?.let { String.format(locale, "%.1f", it / 10.0) }, "°C", chartColor(2),
            off = !enabled,
        )
    }

    HistoryHeading(range, onRangeChange)
    val level = SeriesSpec(SeriesId.BATTERY_LEVEL, stringResource(R.string.battery_level), chartColor(0), area = true)
    val current = SeriesSpec(SeriesId.BATTERY_CURRENT_UA, stringResource(R.string.battery_current), chartColor(1))
    val temperature = SeriesSpec(SeriesId.BATTERY_TEMP_DECI_C, stringResource(R.string.battery_temperature), chartColor(2))
    val voltage = SeriesSpec(SeriesId.BATTERY_VOLTAGE_MV, stringResource(R.string.battery_voltage), chartColor(3))
    val chargingSpec = SeriesSpec(SeriesId.BATTERY_CHARGING, stringResource(R.string.battery_charging_share), chartColor(3))
    val screen = SeriesSpec(SeriesId.SCREEN_ON, stringResource(R.string.screen_on), chartColor(1), area = true)
    if (showsHistory(Indicator.BATTERY, settings, state, range)) {
        ChartCard(stringResource(R.string.battery_level), state, range, listOf(level), SeriesUnit.PERCENT)
        ChartCard(stringResource(R.string.battery_current), state, range, listOf(current), SeriesUnit.MICROAMPERE)
        ChartCard(stringResource(R.string.battery_temperature), state, range, listOf(temperature), SeriesUnit.DECI_CELSIUS)
    }
    if (showsHistory(Indicator.SCREEN, settings, state, range)) {
        ChartCard(stringResource(R.string.screen_on), state, range, listOf(screen), SeriesUnit.FLAG, height = 160.dp)
    }
    SeriesSummaryCard(
        state, range,
        listOf(
            level to SeriesUnit.PERCENT, current to SeriesUnit.MICROAMPERE, temperature to SeriesUnit.DECI_CELSIUS,
            voltage to SeriesUnit.MILLIVOLT, chargingSpec to SeriesUnit.FLAG, screen to SeriesUnit.FLAG,
        ),
        off = settings.disabled,
    )
    alarms()
    PermissionCard(rows = emptyList())
}

/**
 * Percent points lost per hour over the visible range, from the first to the last level
 * bucket. Null with fewer than two buckets or when the battery charged at any point in the
 * range, since a charge in between makes the slope meaningless.
 */
internal fun batteryDrainPerHour(level: List<SeriesBucket>, charging: List<SeriesBucket>): Double? {
    if (level.size < 2) return null
    if (charging.any { it.max > 0 }) return null
    val first = level.first()
    val last = level.last()
    val hours = (last.startMs - first.startMs).toDouble() / 3_600_000
    if (hours <= 0) return null
    return (first.avg - last.avg) / hours
}

@Composable
private fun batteryDrainPerHour(state: HistoryState?, range: HistoryRange): Double? {
    val current = state?.takeIf { it.range == range } ?: return null
    return batteryDrainPerHour(
        current.series[SeriesId.BATTERY_LEVEL].orEmpty(),
        current.series[SeriesId.BATTERY_CHARGING].orEmpty(),
    )?.takeIf { it > 0 }
}
