package de.cubicmeta.mon.sampling

import android.net.TrafficStats
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The current rate on one network interface, e.g. `wlan0` on Wi-Fi or `tun0` for a VPN. */
data class InterfaceRate(val name: String, val transport: Transport, val rxBps: Long, val txBps: Long)

/**
 * Live per-interface rates from the interface counters (API 31). Live only: the history keeps
 * the device totals, since a VPN's tunnel and its underlying interface both count there and
 * splitting them retroactively would change the meaning of old rows.
 */
class InterfaceTrafficSampler(
    private val interfaces: () -> List<Pair<String, Transport>>,
    private val counters: (String) -> Pair<Long, Long>?,
    private val elapsedClock: () -> Long,
) {
    private var last: Map<String, Pair<Long, Long>> = emptyMap()
    private var lastElapsedMs: Long? = null

    /** The rates since the previous call; an interface seen for the first time only sets its baseline. */
    fun sample(): List<InterfaceRate> {
        val nowElapsed = elapsedClock()
        val elapsed = lastElapsedMs?.let { nowElapsed - it } ?: 0L
        lastElapsedMs = nowElapsed
        val current = LinkedHashMap<String, Pair<Long, Long>>()
        val rates = ArrayList<InterfaceRate>()
        for ((name, transport) in interfaces()) {
            val now = counters(name) ?: continue
            current[name] = now
            val before = last[name] ?: continue
            if (elapsed <= 0) continue
            rates += InterfaceRate(
                name, transport,
                rxBps = (now.first - before.first).coerceAtLeast(0) * 1_000 / elapsed,
                txBps = (now.second - before.second).coerceAtLeast(0) * 1_000 / elapsed,
            )
        }
        last = current
        return rates
    }

    fun reset() {
        last = emptyMap()
        lastElapsedMs = null
    }

    companion object {
        /** Null below API 31, where there are no per-interface counters for apps. */
        fun android(tracker: TransportTracker, elapsedClock: () -> Long): InterfaceTrafficSampler? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
            return InterfaceTrafficSampler(
                interfaces = { tracker.interfaces() },
                counters = { name ->
                    val rx = TrafficStats.getRxBytes(name)
                    val tx = TrafficStats.getTxBytes(name)
                    if (rx < 0 || tx < 0) null else rx to tx
                },
                elapsedClock = elapsedClock,
            )
        }
    }
}

class LiveInterfacesHolder {
    private val state = MutableStateFlow<List<InterfaceRate>>(emptyList())
    val rates: StateFlow<List<InterfaceRate>> = state.asStateFlow()

    fun update(rates: List<InterfaceRate>) {
        state.value = rates
    }
}

/** The transport of one network's capabilities, in the same priority as [TransportTracker.current]. */
internal fun transportOf(caps: android.net.NetworkCapabilities): Transport = when {
    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) -> Transport.VPN
    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> Transport.WIFI
    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> Transport.ETHERNET
    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> Transport.MOBILE
    else -> Transport.OTHER
}

