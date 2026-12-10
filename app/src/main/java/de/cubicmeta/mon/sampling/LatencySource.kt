package de.cubicmeta.mon.sampling

import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.history.SeriesId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Opt-in reachability probe: a TCP connect to the configured host every [intervalMs] while
 * the device is online and the screen is on. The connect time is the latency; a failure is a
 * lost probe. Probes run on [io] and hand their result to the next tick, so the loop never
 * waits on the network. Results are point values, so bucket averages are per-probe statistics.
 */
class LatencySource(
    private val scope: CoroutineScope,
    private val target: () -> Pair<String, Int>,
    private val online: () -> Boolean,
    private val elapsedClock: () -> Long,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val connect: suspend (host: String, port: Int, timeoutMs: Long) -> Long? = ::tcpConnectMs,
    private val intervalMs: Long = INTERVAL_MS,
) : IndicatorSource {
    override val indicator = Indicator.LATENCY

    private class Result(val ms: Long?)

    @Volatile
    private var pending: Result? = null

    @Volatile
    private var inFlight: Job? = null
    private var lastStartElapsed: Long? = null

    override fun availability() = Availability.OK

    override fun sample(nowMs: Long): List<SeriesValue> {
        val values = pending?.let { result ->
            pending = null
            val ms = result.ms
            if (ms != null) {
                listOf(SeriesValue(SeriesId.LATENCY_MS, ms, point = true), SeriesValue(SeriesId.LOSS_PERMILLE, 0, point = true))
            } else {
                listOf(SeriesValue(SeriesId.LOSS_PERMILLE, 1_000, point = true))
            }
        } ?: emptyList()

        val elapsed = elapsedClock()
        val due = lastStartElapsed?.let { elapsed - it >= intervalMs } ?: true
        // The job may finish before the assignment below (a fast dispatcher), so completion is
        // read from the job itself instead of being signalled back.
        if (inFlight?.isActive != true && due && online()) {
            lastStartElapsed = elapsed
            val (host, port) = target()
            inFlight = scope.launch(io) {
                val ms = runCatching { connect(host, port, TIMEOUT_MS) }.getOrNull()
                pending = Result(ms)
            }
        }
        return values
    }

    override fun reset() {
        lastStartElapsed = null
    }

    companion object {
        const val INTERVAL_MS = 30_000L
        const val TIMEOUT_MS = 3_000L
        const val DEFAULT_HOST = "1.1.1.1"
        const val DEFAULT_PORT = 53

        /** Connect time in ms, or null when the name does not resolve or the connect fails. */
        suspend fun tcpConnectMs(host: String, port: Int, timeoutMs: Long): Long? = withContext(Dispatchers.IO) {
            // Name resolution is not part of the measurement; a failure counts as loss.
            val address = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return@withContext null
            val start = System.nanoTime()
            val ok = Socket().use { socket ->
                runCatching { socket.connect(InetSocketAddress(address, port), timeoutMs.toInt()) }.isSuccess
            }
            if (ok) (System.nanoTime() - start) / 1_000_000 else null
        }
    }
}
