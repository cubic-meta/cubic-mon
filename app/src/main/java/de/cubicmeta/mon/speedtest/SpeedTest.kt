package de.cubicmeta.mon.speedtest

import de.cubicmeta.mon.sampling.Transport

/**
 * The services a speed test can run against. None of them needs an account, an SDK or an API
 * key; each test is a few plain HTTPS requests that the user starts by hand. [id] is stored
 * with every result and must never change.
 */
enum class SpeedTestProvider(val id: Int) {
    /** Open-source LibreSpeed backends from the public server list. Always available. */
    LIBRESPEED(1),

    // Id 2 belonged to Cloudflare, which is no longer offered. Old results keep the id and show
    // the server name they were stored with; never give the id to another provider.

    /** A download URL (and optionally an upload URL) entered in the settings. */
    CUSTOM(3),

    // Ids 4 (wilhelm.tel) and 5 (testdebit.info) belonged to providers that were built in before
    // the first public release. They are now described in the settings for the user to set up as
    // the custom provider, see [SpeedTestDirectory]; never give the ids to another provider.
    ;

    companion object {
        fun fromId(id: Int): SpeedTestProvider? = entries.firstOrNull { it.id == id }
    }
}

/**
 * A public test server the settings describe, so that the user can set it up as the custom
 * provider: the URLs are shown to copy and the app never contacts these servers on its own
 * account. What is stated here was checked when the release was made and can change.
 */
data class KnownProvider(
    val name: String,
    /** Where the operator describes the service. */
    val website: String,
    /** Whether the service runs on software that is not free software. */
    val proprietary: Boolean,
    /** Whether the operator evaluates or passes on the measurements, beyond ordinary server logs. */
    val tracks: Boolean,
    val downloadUrl: String,
    val uploadUrl: String?,
)

object SpeedTestDirectory {
    val entries: List<KnownProvider> = listOf(
        // The LibreSpeed instance of the German provider wilhelm.tel in Norderstedt.
        KnownProvider(
            name = "wilhelm.tel",
            website = "https://speedtest.wtnet.de/",
            proprietary = false,
            tracks = false,
            downloadUrl = "https://speedtest.wtnet.de/backend/garbage.php?ckSize=25",
            uploadUrl = "https://speedtest.wtnet.de/backend/empty.php",
        ),
        // A server from the testdebit.info directory, hosted by Scaleway in Paris.
        KnownProvider(
            name = "testdebit.info",
            website = "https://testdebit.info/",
            proprietary = true,
            tracks = false,
            downloadUrl = "https://scaleway.testdebit.info/1G.iso",
            uploadUrl = "https://scaleway.testdebit.info/",
        ),
    )
}

/** A LibreSpeed backend: its base URL and the paths of the three endpoints below it. */
data class LibreSpeedServer(
    val name: String,
    val server: String,
    val downloadPath: String = "garbage.php",
    val uploadPath: String = "empty.php",
    val pingPath: String = "empty.php",
) {
    private fun join(path: String) = server.trimEnd('/') + "/" + path.trimStart('/')

    /** garbage.php streams `ckSize` chunks of 1 MB; 25 keeps a single request short. */
    fun toTarget() = SpeedTestTarget(
        label = name,
        pingUrl = join(pingPath),
        downloadUrl = join(downloadPath) + "?ckSize=25",
        uploadUrl = join(uploadPath),
    )
}

/** The three URLs one test uses; [uploadUrl] null skips the upload phase. */
data class SpeedTestTarget(
    val label: String,
    val pingUrl: String,
    val downloadUrl: String,
    val uploadUrl: String?,
    /**
     * Ping by asking for the first byte only (Range: bytes=0-0), for a plain file whose body must
     * not be fetched each time. HEAD would be the obvious choice, but some file hosts never answer it.
     */
    val pingFirstByteOnly: Boolean = false,
) {
    companion object {
        /** A custom target, or null when the download URL is not an https URL. */
        fun custom(downloadUrl: String, uploadUrl: String): SpeedTestTarget? {
            val down = downloadUrl.trim().takeIf(::isHttps) ?: return null
            val up = uploadUrl.trim().takeIf(::isHttps)
            // A LibreSpeed backend ignores the range and streams garbage.php in full, so each ping
            // would open a new connection and measure the handshake. Its empty.php answers with
            // an empty body, which is what LibreSpeed itself pings.
            val libreSpeedPing = up?.takeIf { pathOf(down).endsWith("garbage.php") && pathOf(it).endsWith("empty.php") }
            return SpeedTestTarget(
                label = hostOf(down),
                pingUrl = libreSpeedPing ?: down,
                downloadUrl = down,
                uploadUrl = up,
                pingFirstByteOnly = libreSpeedPing == null,
            )
        }

        /** Android refuses cleartext traffic for this app, so only https URLs can work. */
        fun isHttps(url: String): Boolean = url.startsWith("https://", ignoreCase = true) && url.length > "https://".length

        private fun pathOf(url: String): String = url.substringBefore('?').substringBefore('#')

        fun hostOf(url: String): String = url.substringAfter("://").substringBefore('/').substringBefore('?')
    }
}

enum class SpeedTestPhase { PING, DOWNLOAD, UPLOAD }

/** What the running test reports: the phase, how far it is (0–1) and the rate so far. */
data class SpeedTestProgress(
    val phase: SpeedTestPhase,
    val fraction: Float,
    /** Bits per second over the phase so far; null during the ping phase. */
    val bitsPerSecond: Long? = null,
    /** The median latency, in the last progress of the ping phase. */
    val pingUs: Long? = null,
)

/** The outcome of one finished test. Rates in bits per second; null when the phase was skipped. */
data class SpeedTestResult(
    val pingUs: Long?,
    val jitterUs: Long?,
    val downloadBps: Long?,
    val uploadBps: Long?,
    val downloadBytes: Long,
    val uploadBytes: Long,
)

/** Stable ids for the network a result was measured on; [Transport] ordinals may change. */
object SpeedTestTransport {
    private val ids = mapOf(
        Transport.NONE to 0, Transport.WIFI to 1, Transport.MOBILE to 2,
        Transport.ETHERNET to 3, Transport.VPN to 4, Transport.OTHER to 5,
    )

    fun id(transport: Transport): Int = ids.getValue(transport)

    fun fromId(id: Int): Transport = ids.entries.firstOrNull { it.value == id }?.key ?: Transport.OTHER
}
