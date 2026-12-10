package de.cubicmeta.mon.speedtest

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

/** The blocking HTTP calls a test is made of; [UrlConnectionHttp] is the real one. */
interface SpeedTestHttp {
    /** Fetches [url], handing every chunk's size to [onBytes] while [active] holds. Throws on errors. */
    fun download(url: String, onBytes: (Int) -> Unit, active: () -> Boolean)

    /** Posts [size] bytes to [url], handing every written chunk's size to [onBytes] while [active] holds. */
    fun upload(url: String, size: Int, onBytes: (Int) -> Unit, active: () -> Boolean)

    /**
     * Nanoseconds from sending a small request to [url] until its response headers arrive. With
     * [firstByteOnly] the request asks for one byte (Range), for a large file as the target.
     */
    fun ping(url: String, firstByteOnly: Boolean): Long

    /**
     * Closes every connection still open, from another thread. Writes have no timeout, so an
     * upload to a server that stopped reading would otherwise block for minutes.
     */
    fun abortAll()
}

/**
 * Runs one test: a series of small requests for the latency, then a fixed time of downloading and
 * one of uploading over several parallel connections. Each transfer phase skips its first
 * seconds (TCP slow start, TLS handshakes) and measures the rest, as browser speed tests do.
 */
class SpeedTestEngine(
    private val http: SpeedTestHttp,
    private val nanoClock: () -> Long = System::nanoTime,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val config: Config = Config(),
) {
    data class Config(
        val pings: Int = 10,
        /** The ping phase stops after this long even if pings are missing (unanswered ones time out). */
        val pingPhaseNs: Long = 5_000_000_000L,
        val phaseNs: Long = 8_000_000_000L,
        val warmUpNs: Long = 2_000_000_000L,
        val streams: Int = 4,
        val uploadChunkBytes: Int = 1_000_000,
        /** Ends a phase early on very fast links, so a test never uses more than about 2 × this. */
        val maxBytesPerPhase: Long = 400_000_000L,
        val progressEveryNs: Long = 200_000_000L,
        /** A connection gives up after this many failed requests in a row. */
        val maxFailuresInRow: Int = 3,
        /** How long after a phase's end connections may take to finish before they are closed. */
        val graceMs: Long = 1_000,
    )

    private class Mark(val ns: Long, val bytes: Long)

    private class Transfer(val bitsPerSecond: Long?, val bytes: Long, val error: Throwable?)

    /** Throws an [IOException] when no phase transferred anything, e.g. the server is unreachable. */
    suspend fun run(target: SpeedTestTarget, onProgress: (SpeedTestProgress) -> Unit): SpeedTestResult {
        val (ping, jitter) = measurePing(target, onProgress)
        val down = transfer(SpeedTestPhase.DOWNLOAD, onProgress) { active, onBytes ->
            http.download(target.downloadUrl, onBytes, active)
        }
        val up = target.uploadUrl?.let { url ->
            transfer(SpeedTestPhase.UPLOAD, onProgress) { active, onBytes ->
                http.upload(url, config.uploadChunkBytes, onBytes, active)
            }
        }
        if (down.bitsPerSecond == null && up?.bitsPerSecond == null) {
            val cause = down.error ?: up?.error
            throw IOException(cause?.message ?: "No data could be transferred", cause)
        }
        return SpeedTestResult(
            pingUs = ping,
            jitterUs = jitter,
            downloadBps = down.bitsPerSecond,
            uploadBps = up?.bitsPerSecond,
            downloadBytes = down.bytes,
            uploadBytes = up?.bytes ?: 0,
        )
    }

    /** Median round trip and jitter (mean change between consecutive pings) in microseconds. */
    private suspend fun measurePing(target: SpeedTestTarget, onProgress: (SpeedTestProgress) -> Unit): Pair<Long?, Long?> {
        val samples = mutableListOf<Long>()
        val total = config.pings + 1
        onProgress(SpeedTestProgress(SpeedTestPhase.PING, 0f))
        val start = nanoClock()
        for (i in 0 until total) {
            coroutineContext.ensureActive()
            if (nanoClock() - start > config.pingPhaseNs) break
            val ns = try {
                withContext(io) { http.ping(target.pingUrl, target.pingFirstByteOnly) }
            } catch (e: IOException) {
                null
            }
            // The first request also sets up the connection and TLS, so it is not a round trip.
            if (i > 0 && ns != null) samples += ns / 1_000
            onProgress(SpeedTestProgress(SpeedTestPhase.PING, (i + 1).toFloat() / total))
        }
        if (samples.isEmpty()) return null to null
        val sorted = samples.sorted()
        val median = if (sorted.size % 2 == 1) sorted[sorted.size / 2] else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2
        val jitter = if (samples.size < 2) null else samples.zipWithNext { a, b -> kotlin.math.abs(a - b) }.average().toLong()
        onProgress(SpeedTestProgress(SpeedTestPhase.PING, 1f, pingUs = median))
        return median to jitter
    }

    private suspend fun transfer(
        phase: SpeedTestPhase,
        onProgress: (SpeedTestProgress) -> Unit,
        request: (active: () -> Boolean, onBytes: (Int) -> Unit) -> Unit,
    ): Transfer {
        val bytes = AtomicLong()
        val start = nanoClock()
        val deadline = start + config.phaseNs
        val warmUpAt = start + config.warmUpNs
        val warm = AtomicReference<Mark?>(null)
        val lastByteNs = AtomicLong(start)
        val lastReport = AtomicLong(start)
        val lastError = AtomicReference<Throwable?>(null)
        val failures = AtomicInteger()
        onProgress(SpeedTestProgress(phase, 0f))

        fun rate(now: Long, total: Long): Long? {
            val mark = warm.get()
            // Reverted uploads (below) can leave the total under the warm-up mark; then the whole phase counts.
            val useMark = mark != null && now > mark.ns && total > mark.bytes
            val (fromNs, fromBytes) = if (useMark) mark!!.ns to mark.bytes else start to 0L
            val ns = now - fromNs
            return if (ns <= 0 || total <= fromBytes) null else ((total - fromBytes) * 8 * 1_000_000_000.0 / ns).toLong()
        }

        coroutineScope {
            val workers = List(config.streams) {
                launch(io) {
                    val active = { isActive && nanoClock() < deadline && bytes.get() < config.maxBytesPerPhase }
                    var inRow = 0
                    while (active() && inRow < config.maxFailuresInRow) {
                        var mine = 0L
                        try {
                            request(active) { n ->
                                mine += n
                                val total = bytes.addAndGet(n.toLong())
                                val now = nanoClock()
                                lastByteNs.set(now)
                                if (now >= warmUpAt && warm.get() == null) warm.compareAndSet(null, Mark(now, total))
                                val last = lastReport.get()
                                if (now - last >= config.progressEveryNs && lastReport.compareAndSet(last, now)) {
                                    val fraction = ((now - start).toFloat() / config.phaseNs).coerceIn(0f, 1f)
                                    onProgress(SpeedTestProgress(phase, fraction, rate(now, total)))
                                }
                            }
                            inRow = 0
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // IOExceptions mostly; a broken server can also make the HTTP stack throw others.
                            inRow++
                            failures.incrementAndGet()
                            lastError.set(e)
                            // Written is not received: an upload the server never confirmed does not count.
                            // Downloaded bytes did arrive, so they stay.
                            if (phase == SpeedTestPhase.UPLOAD) bytes.addAndGet(-mine)
                        }
                    }
                }
            }
            // Real time on purpose: it guards against blocked sockets, which a fake clock cannot.
            val watchdog = launch {
                delay(config.phaseNs / 1_000_000 + config.graceMs)
                http.abortAll()
            }
            workers.joinAll()
            watchdog.cancel()
        }
        coroutineContext.ensureActive()
        val total = bytes.get()
        val bps = if (total == 0L) null else rate(lastByteNs.get(), total)
        onProgress(SpeedTestProgress(phase, 1f, bps))
        return Transfer(bps, total, lastError.get())
    }
}
