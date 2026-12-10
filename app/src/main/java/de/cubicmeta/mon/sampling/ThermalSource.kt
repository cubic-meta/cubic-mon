package de.cubicmeta.mon.sampling

import android.content.Context
import android.os.Build
import android.os.PowerManager
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.history.SeriesId

/**
 * The system's thermal status (API 29) and the forecast headroom (API 30; 1.0 = throttling
 * threshold). Both are binder calls and the headroom API is rate-limited by the platform, so
 * they are asked every 10 s. `/sys/class/thermal` is blocked for apps, which is why there is
 * no per-sensor temperature here.
 */
class ThermalSource(
    private val status: (() -> Int?)?,
    private val headroom: (() -> Float?)?,
    intervalMs: Long = INTERVAL_MS,
) : IndicatorSource {
    override val indicator = Indicator.CPU

    private val throttle = Throttle(intervalMs)

    override fun availability() = if (status == null && headroom == null) Availability.UNSUPPORTED else Availability.OK

    override fun sample(nowMs: Long): List<SeriesValue> {
        if (!throttle.due(nowMs)) return emptyList()
        return buildList {
            status?.invoke()?.let { add(SeriesValue(SeriesId.THERMAL_STATUS, it.toLong())) }
            headroom?.invoke()?.takeIf { !it.isNaN() && it >= 0 }?.let {
                add(SeriesValue(SeriesId.THERMAL_HEADROOM_PERMILLE, (it * 1_000).toLong()))
            }
        }
    }

    override fun reset() = throttle.reset()

    companion object {
        const val INTERVAL_MS = 10_000L

        fun android(context: Context): ThermalSource {
            val pm = context.applicationContext.getSystemService(PowerManager::class.java)
            val status = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pm != null) {
                { pm.currentThermalStatus }
            } else {
                null
            }
            val headroom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && pm != null) {
                { pm.getThermalHeadroom(HEADROOM_FORECAST_S) }
            } else {
                null
            }
            return ThermalSource(status, headroom)
        }

        private const val HEADROOM_FORECAST_S = 10
    }
}
