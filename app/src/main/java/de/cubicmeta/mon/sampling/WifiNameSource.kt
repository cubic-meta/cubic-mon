package de.cubicmeta.mon.sampling

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * The name (SSID) of the Wi-Fi the phone is connected to, for the speed test history. Android
 * hands the name out only to apps with the precise location permission and only while location
 * is switched on; without either, [current] is null. The app never reads a position.
 */
class WifiNameSource(context: Context) {
    private val app = context.applicationContext
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val wifiManager = app.getSystemService(WifiManager::class.java)

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** The connected Wi-Fi's name, or null when there is none or the system does not tell. */
    suspend fun current(): String? {
        if (!hasPermission()) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return fromCallback()
        @Suppress("DEPRECATION")
        return cleanSsid(runCatching { wifiManager?.connectionInfo?.ssid }.getOrNull())
    }

    /**
     * From Android 12 on the name is only in the capabilities a callback receives that asked for
     * location-sensitive fields; the capabilities read directly have it removed.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private suspend fun fromCallback(): String? {
        val manager = connectivity ?: return null
        return withTimeoutOrNull(TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                val done = AtomicBoolean(false)
                lateinit var callback: ConnectivityManager.NetworkCallback
                fun finish(name: String?) {
                    if (!done.compareAndSet(false, true)) return
                    runCatching { manager.unregisterNetworkCallback(callback) }
                    if (continuation.isActive) continuation.resume(name)
                }
                callback = object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                    override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                        finish(cleanSsid((capabilities.transportInfo as? WifiInfo)?.ssid))
                    }

                    override fun onUnavailable() = finish(null)
                }
                val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
                runCatching { manager.registerNetworkCallback(request, callback) }.onFailure { finish(null) }
                // No Wi-Fi means no callback at all; the timeout ends the wait and lands here.
                continuation.invokeOnCancellation { finish(null) }
            }
        }
    }

    companion object {
        private const val TIMEOUT_MS = 1_500L

        /** What the system returns when it withholds the name. */
        private const val UNKNOWN_SSID = "<unknown ssid>"

        /** The longest name a result keeps, typed or read. An SSID has at most 32 bytes. */
        const val MAX_NAME_LENGTH = 64

        /**
         * The name as the user knows it: a UTF-8 name comes wrapped in quotes, which are removed;
         * a name that is not UTF-8 comes as hex digits and stays as it is. Null for no name.
         */
        fun cleanSsid(raw: String?): String? {
            val ssid = raw?.trim().orEmpty()
            if (ssid.isEmpty() || ssid == UNKNOWN_SSID) return null
            val unquoted = if (ssid.length >= 2 && ssid.startsWith('"') && ssid.endsWith('"')) ssid.substring(1, ssid.length - 1) else ssid
            return unquoted.takeIf { it.isNotBlank() }?.take(MAX_NAME_LENGTH)
        }
    }
}
