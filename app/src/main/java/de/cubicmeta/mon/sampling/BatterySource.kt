package de.cubicmeta.mon.sampling

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.history.SeriesId
import kotlin.math.abs

/** What the sticky battery broadcast and [BatteryManager] report; null fields were absent. */
data class BatteryReading(
    val level: Int,
    val scale: Int,
    val charging: Boolean,
    val tempDeciC: Int?,
    val voltageMv: Int?,
    /** Raw `BATTERY_PROPERTY_CURRENT_NOW`; unit and sign differ between OEMs. */
    val currentRaw: Int?,
)

/**
 * Battery level, charging flag, temperature, voltage and current. The sticky
 * `ACTION_BATTERY_CHANGED` broadcast is read without registering a receiver, which is a cheap
 * binder-free lookup, so it runs every tick.
 */
class BatterySource(private val read: () -> BatteryReading?) : IndicatorSource {
    override val indicator = Indicator.BATTERY

    override fun availability() = Availability.OK

    override fun sample(nowMs: Long): List<SeriesValue> = read()?.let { values(it) } ?: emptyList()

    companion object {
        fun android(context: Context): BatterySource {
            val app = context.applicationContext
            val manager = app.getSystemService(BatteryManager::class.java)
            return BatterySource {
                val intent = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return@BatterySource null
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
                BatteryReading(
                    level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
                    scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1),
                    charging = status == BatteryManager.BATTERY_STATUS_CHARGING,
                    tempDeciC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE },
                    voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE },
                    currentRaw = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                        ?.takeIf { it != Int.MIN_VALUE },
                )
            }
        }

        internal fun values(r: BatteryReading): List<SeriesValue> = buildList {
            if (r.level >= 0 && r.scale > 0) add(SeriesValue(SeriesId.BATTERY_LEVEL, r.level * 100L / r.scale))
            add(SeriesValue(SeriesId.BATTERY_CHARGING, if (r.charging) 1_000 else 0))
            r.tempDeciC?.let { add(SeriesValue(SeriesId.BATTERY_TEMP_DECI_C, it.toLong())) }
            r.voltageMv?.let { add(SeriesValue(SeriesId.BATTERY_VOLTAGE_MV, it.toLong())) }
            r.currentRaw?.let { raw -> normaliseCurrent(raw, r.charging)?.let { add(SeriesValue(SeriesId.BATTERY_CURRENT_UA, it)) } }
        }

        /**
         * The battery current in µA, negative while discharging. The API says µA with positive
         * meaning "into the battery", but some OEMs report mA and some flip the sign, so a small
         * magnitude is taken as mA and the sign follows the charging flag.
         */
        internal fun normaliseCurrent(raw: Int, charging: Boolean): Long? {
            if (raw == Int.MIN_VALUE) return null
            val micro = if (abs(raw) < MA_THRESHOLD) raw.toLong() * 1_000 else raw.toLong()
            val magnitude = abs(micro)
            return if (charging) magnitude else -magnitude
        }

        private const val MA_THRESHOLD = 10_000
    }
}
