package de.cubicmeta.mon.sampling

import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import de.cubicmeta.mon.MemoryView
import de.cubicmeta.mon.history.SeriesId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

enum class Transport { WIFI, MOBILE, ETHERNET, VPN, OTHER, NONE }

data class LiveSpeed(
    val timeMs: Long,
    val rxBps: Long,
    val txBps: Long,
    val transport: Transport,
)

/** Latest measurement, shared between the service and the UI (same process). */
class LiveSpeedHolder {
    private val state = MutableStateFlow<LiveSpeed?>(null)
    val speed: StateFlow<LiveSpeed?> = state.asStateFlow()

    fun update(speed: LiveSpeed) {
        state.value = speed
    }
}

/**
 * The latest memory reading, in the units a gauge sample carries. [memUsedKb] is the kernel
 * figure, [androidUsedKb] the Android one (see [GaugeSample]); [usedKb] picks by the setting.
 */
data class GaugeReading(
    val timeMs: Long,
    val memUsedKb: Long,
    val memTotalKb: Long,
    val androidUsedKb: Long = memUsedKb,
    val split: MemorySplit? = null,
    val swapTotalKb: Long = 0,
    val swapUsedKb: Long = 0,
) {
    val memPermille: Long get() = permilleOf(memUsedKb)

    fun usedKb(view: MemoryView): Long = when (view) {
        MemoryView.ANDROID -> androidUsedKb
        MemoryView.KERNEL -> memUsedKb
    }

    fun permille(view: MemoryView): Long = permilleOf(usedKb(view))

    private fun permilleOf(usedKb: Long): Long = if (memTotalKb > 0) usedKb * 1000 / memTotalKb else 0
}

/** Latest gauge measurement, shared between the service and the UI (same process). */
class GaugeHolder {
    private val state = MutableStateFlow<GaugeReading?>(null)
    val reading: StateFlow<GaugeReading?> = state.asStateFlow()

    fun update(reading: GaugeReading) {
        state.value = reading
    }
}

/**
 * Tracks the connected networks via callbacks. ConnectivityManager.activeNetwork is not used:
 * it returns null for apps without the INTERNET permission, which this app lacked when the
 * tracker was written.
 */
class TransportTracker(connectivity: ConnectivityManager) {
    private val networks = ConcurrentHashMap<Network, NetworkCapabilities>()
    private val interfaces = ConcurrentHashMap<Network, String>()

    init {
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        connectivity.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                networks[network] = caps
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                linkProperties.interfaceName?.let { interfaces[network] = it } ?: interfaces.remove(network)
            }

            override fun onLost(network: Network) {
                networks.remove(network)
                interfaces.remove(network)
            }
        })
    }

    /** The interface name and transport of every tracked network, for the per-interface rates. */
    fun interfaces(): List<Pair<String, Transport>> =
        networks.mapNotNull { (network, caps) -> interfaces[network]?.let { it to transportOf(caps) } }.distinctBy { it.first }

    /** The connected Wi-Fi network, for its signal strength; null when there is none. */
    fun wifiNetwork(): Network? =
        networks.entries.firstOrNull { it.value.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) }?.key

    /** The transport Android would use by default: a VPN on top, then Wi-Fi, Ethernet, mobile. */
    fun current(): Transport {
        val caps = networks.values
        fun has(transport: Int) = caps.any { it.hasTransport(transport) }
        return when {
            caps.isEmpty() -> Transport.NONE
            has(NetworkCapabilities.TRANSPORT_VPN) -> Transport.VPN
            has(NetworkCapabilities.TRANSPORT_WIFI) -> Transport.WIFI
            has(NetworkCapabilities.TRANSPORT_ETHERNET) -> Transport.ETHERNET
            has(NetworkCapabilities.TRANSPORT_CELLULAR) -> Transport.MOBILE
            else -> Transport.OTHER
        }
    }
}

/**
 * The latest value of every series that has reported, for the live cards. Values from
 * throttled sources stay until the next report, so a 10 s thermal reading is not blanked by
 * the 1 s ticks in between.
 */
data class LiveSeries(val timeMs: Long, val values: Map<SeriesId, Long>) {
    operator fun get(series: SeriesId): Long? = values[series]
}

class LiveSeriesHolder {
    private val state = MutableStateFlow<LiveSeries?>(null)
    val latest: StateFlow<LiveSeries?> = state.asStateFlow()

    fun update(sample: SeriesSample) {
        val merged = (state.value?.values ?: emptyMap()) + sample.values.associate { it.series to it.value }
        state.value = LiveSeries(sample.timeMs, merged)
    }
}
