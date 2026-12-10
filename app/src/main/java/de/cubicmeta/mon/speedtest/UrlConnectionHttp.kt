package de.cubicmeta.mon.speedtest

import org.json.JSONArray
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Random
import java.util.concurrent.ConcurrentHashMap

/**
 * [SpeedTestHttp] on the platform's HttpURLConnection, which pools keep-alive connections, so
 * the pings after the first one measure a round trip rather than a TLS handshake. No cookies,
 * no caching, and a [userAgent] of the app's name and version instead of the platform's, which
 * names the phone model and its build.
 */
class UrlConnectionHttp(
    private val userAgent: String = "cubic-mon",
    private val connectTimeoutMs: Int = 5_000,
    private val readTimeoutMs: Int = 5_000,
    /** A ping slower than this is not a round trip worth waiting for; it is dropped. */
    private val pingTimeoutMs: Int = 2_000,
) : SpeedTestHttp {
    /** Random rather than zeros, so a compressing proxy cannot inflate the upload rate. */
    private val payload = ByteArray(CHUNK).also { Random().nextBytes(it) }

    private val inFlight = ConcurrentHashMap.newKeySet<HttpURLConnection>()

    override fun abortAll() {
        inFlight.toList().forEach { runCatching { it.disconnect() } }
    }

    /** Runs [block] on a new connection that [abortAll] can close; the connection is forgotten afterwards. */
    private inline fun <T> connection(url: String, method: String, block: (HttpURLConnection) -> T): T {
        val conn = open(url, method)
        inFlight += conn
        try {
            return block(conn)
        } catch (e: IOException) {
            conn.disconnect()
            throw e
        } finally {
            inFlight -= conn
        }
    }

    private fun open(url: String, method: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            useCaches = false
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Cache-Control", "no-cache")
            // Compressed test data would make the measured rate meaningless.
            setRequestProperty("Accept-Encoding", "identity")
        }

    private fun HttpURLConnection.checkStatus() {
        val code = responseCode
        if (code !in 200..299) {
            errorStream?.close()
            throw IOException("HTTP $code from ${url.host}")
        }
    }

    override fun download(url: String, onBytes: (Int) -> Unit, active: () -> Boolean) = connection(url, "GET") { conn ->
        conn.checkStatus()
        val buffer = ByteArray(CHUNK)
        conn.inputStream.use { input ->
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                onBytes(n)
                if (!active()) {
                    // Stops the server from sending the rest instead of draining it.
                    conn.disconnect()
                    break
                }
            }
        }
    }

    override fun upload(url: String, size: Int, onBytes: (Int) -> Unit, active: () -> Boolean) = connection(url, "POST") { conn ->
        conn.doOutput = true
        conn.setFixedLengthStreamingMode(size)
        conn.setRequestProperty("Content-Type", "application/octet-stream")
        conn.outputStream.use { out ->
            var left = size
            while (left > 0) {
                val n = minOf(left, payload.size)
                out.write(payload, 0, n)
                left -= n
                onBytes(n)
                if (!active()) {
                    conn.disconnect()
                    return@connection
                }
            }
        }
        conn.checkStatus()
        conn.inputStream.use(::drain)
    }

    override fun ping(url: String, firstByteOnly: Boolean): Long = connection(url, "GET") { conn ->
        conn.connectTimeout = pingTimeoutMs
        conn.readTimeout = pingTimeoutMs
        if (firstByteOnly) conn.setRequestProperty("Range", "bytes=0-0")
        val start = System.nanoTime()
        conn.checkStatus()
        val ns = System.nanoTime() - start
        if (firstByteOnly && conn.responseCode != HttpURLConnection.HTTP_PARTIAL) {
            // The server ignored the range and is sending the whole file; drop the connection.
            conn.disconnect()
        } else {
            conn.inputStream.use(::drain)
        }
        ns
    }

    private fun drain(input: InputStream) {
        val buffer = ByteArray(1024)
        while (input.read(buffer) >= 0) Unit
    }

    /** The public LibreSpeed servers, https only (the app permits no cleartext traffic). */
    fun libreSpeedServers(): List<LibreSpeedServer> = connection(LIBRESPEED_SERVER_LIST, "GET") { conn ->
        conn.checkStatus()
        parseLibreSpeedServers(conn.inputStream.use { readLimited(it, MAX_SERVER_LIST_BYTES) }.toString(Charsets.UTF_8))
    }

    companion object {
        private const val CHUNK = 64 * 1024
        const val LIBRESPEED_SERVER_LIST = "https://librespeed.org/backend-servers/servers.php"

        /** The real list is a few kilobytes; anything near this is not a server list. */
        const val MAX_SERVER_LIST_BYTES = 1_000_000

        /** Reads [input] to its end, or throws once it exceeds [maxBytes]. */
        internal fun readLimited(input: InputStream, maxBytes: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (out.size() + n > maxBytes) throw IOException("Server list too large")
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        }

        /** Parses LibreSpeed's server list; protocol-relative servers become https, http ones are dropped. */
        fun parseLibreSpeedServers(json: String): List<LibreSpeedServer> {
            val array = try {
                JSONArray(json)
            } catch (e: org.json.JSONException) {
                throw IOException("Unexpected server list", e)
            }
            return (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val raw = o.optString("server").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val server = if (raw.startsWith("//")) "https:$raw" else raw
                if (!SpeedTestTarget.isHttps(server)) return@mapNotNull null
                LibreSpeedServer(
                    name = o.optString("name").ifBlank { SpeedTestTarget.hostOf(server) },
                    server = server,
                    downloadPath = o.optString("dlURL").ifBlank { "garbage.php" },
                    uploadPath = o.optString("ulURL").ifBlank { "empty.php" },
                    pingPath = o.optString("pingURL").ifBlank { "empty.php" },
                )
            }.sortedBy { it.name.lowercase() }
        }
    }
}
