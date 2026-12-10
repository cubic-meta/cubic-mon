package de.cubicmeta.mon.sampling

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.telephony.TelephonyManager
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.history.SeriesId

data class WifiSignal(val rssiDbm: Int?, val linkMbps: Int?)

data class MobileSignal(val dbm: Int?, val level: Int?)

/** The platform side of [SignalSource], replaceable in tests. */
interface SignalReader {
    /** False when neither half can ever deliver on this device. */
    val supported: Boolean

    /** Null when no Wi-Fi network is connected. */
    fun wifi(): WifiSignal?

    /** Null without telephony. */
    fun mobile(): MobileSignal?
}

/**
 * Wi-Fi RSSI and link speed plus the mobile signal, polled every 5 s: all of it is binder
 * traffic and radios do not change faster than that in a way worth storing.
 */
class SignalSource(
    private val reader: SignalReader,
    intervalMs: Long = INTERVAL_MS,
) : IndicatorSource {
    override val indicator = Indicator.SIGNAL

    private val throttle = Throttle(intervalMs)

    override fun availability() = if (reader.supported) Availability.OK else Availability.UNSUPPORTED

    override fun sample(nowMs: Long): List<SeriesValue> {
        if (!throttle.due(nowMs)) return emptyList()
        return buildList {
            reader.wifi()?.let { wifi ->
                wifi.rssiDbm?.takeIf { it in -127..0 }?.let { add(SeriesValue(SeriesId.WIFI_RSSI_DBM, it.toLong())) }
                wifi.linkMbps?.takeIf { it > 0 }?.let { add(SeriesValue(SeriesId.WIFI_LINK_MBPS, it.toLong())) }
            }
            reader.mobile()?.let { mobile ->
                mobile.dbm?.takeIf { it in -160..0 }?.let { add(SeriesValue(SeriesId.MOBILE_DBM, it.toLong())) }
                mobile.level?.takeIf { it >= 0 }?.let { add(SeriesValue(SeriesId.MOBILE_LEVEL, it.toLong())) }
            }
        }
    }

    override fun reset() = throttle.reset()

    companion object {
        const val INTERVAL_MS = 5_000L
    }
}

/**
 * Reads the Wi-Fi signal from the capabilities of the tracked Wi-Fi network (API 29+; RSSI and
 * link speed are not location-sensitive, so no location permission is involved) or, below
 * that, from [WifiManager]; the mobile signal comes from [TelephonyManager] (API 28+).
 */
class AndroidSignalReader(context: Context, private val transport: TransportTracker) : SignalReader {
    private val app = context.applicationContext
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val wifiManager = app.getSystemService(WifiManager::class.java)
    private val telephony = if (app.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) {
        app.getSystemService(TelephonyManager::class.java)
    } else {
        null
    }

    override val supported: Boolean get() = wifiManager != null || telephony != null

    override fun wifi(): WifiSignal? {
        val network = transport.wifiNetwork() ?: return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val caps = connectivity?.getNetworkCapabilities(network) ?: return null
            val info = caps.transportInfo as? WifiInfo
            val rssi = caps.signalStrength.takeIf { it != Int.MIN_VALUE } ?: info?.rssi
            return WifiSignal(rssi, info?.linkSpeed)
        }
        @Suppress("DEPRECATION")
        val info = wifiManager?.connectionInfo ?: return null
        return WifiSignal(info.rssi, info.linkSpeed)
    }

    override fun mobile(): MobileSignal? {
        val tm = telephony ?: return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val strength = runCatching { tm.signalStrength }.getOrNull() ?: return null
        val dbm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            strength.cellSignalStrengths.firstOrNull()?.dbm
        } else {
            null
        }
        return MobileSignal(dbm, strength.level)
    }
}
