package de.cubicmeta.mon.speedtest

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class SpeedTestEngineTest {
    /**
     * Moves a fake clock forward with every chunk, so a rate follows from the chunk size and
     * the time per chunk. One stream on an unconfined dispatcher keeps it deterministic.
     */
    private class FakeHttp(
        val chunk: Int = 100_000,
        val nsPerChunk: Long = 10_000_000,
        val pingsNs: List<Long> = listOf(50_000_000, 20_000_000, 22_000_000, 18_000_000, 20_000_000),
        val downloadFails: Boolean = false,
        val uploadFails: Boolean = false,
        val pingFails: Boolean = false,
    ) : SpeedTestHttp {
        var now = 0L
        var pingIndex = 0
        val uploadSizes = mutableListOf<Int>()

        private fun transfer(size: Int, onBytes: (Int) -> Unit, active: () -> Boolean) {
            var left = size
            while (left > 0) {
                val n = minOf(chunk, left)
                now += nsPerChunk
                onBytes(n)
                left -= n
                if (!active()) return
            }
        }

        override fun download(url: String, onBytes: (Int) -> Unit, active: () -> Boolean) {
            now += 1_000_000
            if (downloadFails) throw IOException("HTTP 403")
            transfer(1_000_000, onBytes, active)
        }

        override fun upload(url: String, size: Int, onBytes: (Int) -> Unit, active: () -> Boolean) {
            now += 1_000_000
            if (uploadFails) throw IOException("HTTP 502")
            uploadSizes += size
            transfer(size, onBytes, active)
        }

        override fun ping(url: String, firstByteOnly: Boolean): Long {
            if (pingFails) throw IOException("refused")
            return pingsNs[pingIndex++ % pingsNs.size]
        }

        var aborted = 0

        override fun abortAll() {
            aborted++
        }
    }

    /** Answers every request at once with a little data; tests override what they need. */
    private open class FakeHttpBase : SpeedTestHttp {
        var now = 0L
        var pings = 0

        override fun download(url: String, onBytes: (Int) -> Unit, active: () -> Boolean) {
            now += 10_000_000
            onBytes(100_000)
        }

        override fun upload(url: String, size: Int, onBytes: (Int) -> Unit, active: () -> Boolean) {
            now += 10_000_000
            onBytes(size)
        }

        override fun ping(url: String, firstByteOnly: Boolean): Long = 1_000_000

        override fun abortAll() = Unit
    }

    private val config = SpeedTestEngine.Config(
        pings = 4,
        phaseNs = 1_000_000_000,
        warmUpNs = 200_000_000,
        streams = 1,
        uploadChunkBytes = 500_000,
    )

    private fun engine(http: FakeHttp, cfg: SpeedTestEngine.Config = config) =
        SpeedTestEngine(http, nanoClock = { http.now }, io = Dispatchers.Unconfined, config = cfg)

    private val target = SpeedTestTarget("test", "https://t/ping", "https://t/down", "https://t/up")

    @Test
    fun ratesFollowFromBytesOverTimeAfterTheWarmUp() = runBlocking {
        val http = FakeHttp()
        val result = engine(http).run(target) {}
        // 100 kB per 10 ms is 10 MB/s = 80 Mb/s; request overheads of 1 ms per MB lower it slightly.
        val down = result.downloadBps!!
        val up = result.uploadBps!!
        assertTrue("download $down", down in 78_000_000..80_000_000)
        assertTrue("upload $up", up in 76_000_000..80_000_000)
        assertTrue(result.downloadBytes in 9_000_000..11_000_000L)
        assertTrue(http.uploadSizes.all { it == 500_000 })
    }

    @Test
    fun pingSkipsTheFirstRequestAndTakesTheMedian() = runBlocking {
        val result = engine(FakeHttp()).run(target) {}
        // Samples after the 50 ms connection setup: 20, 22, 18, 20 → median 20 ms.
        assertEquals(20_000L, result.pingUs)
        // |22-20| + |18-22| + |20-18| = 8 over 3 steps.
        assertEquals(2_666L, result.jitterUs)
    }

    @Test
    fun failingPingsLeaveTheLatencyEmptyButStillMeasure() = runBlocking {
        val result = engine(FakeHttp(pingFails = true)).run(target) {}
        assertNull(result.pingUs)
        assertNull(result.jitterUs)
        assertTrue(result.downloadBps!! > 0)
    }

    @Test
    fun noUploadUrlSkipsTheUploadPhase() = runBlocking {
        val http = FakeHttp()
        val phases = mutableListOf<SpeedTestPhase>()
        val result = engine(http).run(target.copy(uploadUrl = null)) { phases += it.phase }
        assertNull(result.uploadBps)
        assertEquals(0L, result.uploadBytes)
        assertTrue(http.uploadSizes.isEmpty())
        assertEquals(listOf(SpeedTestPhase.PING, SpeedTestPhase.DOWNLOAD), phases.distinct())
    }

    @Test
    fun aFailingUploadKeepsTheDownloadResult() = runBlocking {
        val result = engine(FakeHttp(uploadFails = true)).run(target) {}
        assertTrue(result.downloadBps!! > 0)
        assertNull(result.uploadBps)
    }

    @Test
    fun nothingTransferredThrowsWithTheServerError() = runBlocking {
        try {
            engine(FakeHttp(downloadFails = true, uploadFails = true)).run(target) {}
            fail("should have thrown")
        } catch (e: IOException) {
            assertEquals("HTTP 403", e.message)
        }
    }

    @Test
    fun theByteCapEndsAPhaseEarly() = runBlocking {
        val http = FakeHttp()
        val result = engine(http, config.copy(maxBytesPerPhase = 2_000_000)).run(target) {}
        assertEquals(2_000_000L, result.downloadBytes)
    }

    @Test
    fun progressRisesWithinAPhaseAndEndsAtOne() = runBlocking {
        val seen = mutableListOf<SpeedTestProgress>()
        engine(FakeHttp()).run(target) { seen += it }
        val download = seen.filter { it.phase == SpeedTestPhase.DOWNLOAD }
        assertEquals(download.map { it.fraction }.sorted(), download.map { it.fraction })
        assertEquals(1f, download.last().fraction)
        assertTrue(download.last().bitsPerSecond!! > 0)
        assertEquals(20_000L, seen.last { it.phase == SpeedTestPhase.PING }.pingUs)
    }

    @Test
    fun aStalledUploadIsAbortedShortlyAfterThePhaseEnds() = runBlocking {
        val released = java.util.concurrent.CountDownLatch(1)
        val http = object : SpeedTestHttp {
            override fun download(url: String, onBytes: (Int) -> Unit, active: () -> Boolean) {
                while (active()) {
                    onBytes(1_000)
                    Thread.sleep(5)
                }
            }

            // Writes a little, then blocks like a socket whose peer stopped reading.
            override fun upload(url: String, size: Int, onBytes: (Int) -> Unit, active: () -> Boolean) {
                onBytes(1_000)
                released.await()
                throw IOException("Socket closed")
            }

            override fun ping(url: String, firstByteOnly: Boolean) = 1_000_000L

            override fun abortAll() = released.countDown()
        }
        val cfg = config.copy(phaseNs = 300_000_000, warmUpNs = 0, streams = 2, graceMs = 200)
        val start = System.nanoTime()
        val result = SpeedTestEngine(http, config = cfg).run(target) {}
        val seconds = (System.nanoTime() - start) / 1e9
        assertTrue("took $seconds s", seconds < 2.0)
        assertTrue(result.downloadBps!! > 0)
        // Both uploads were cut off before the server answered, so neither counts.
        assertEquals(0L, result.uploadBytes)
        assertNull(result.uploadBps)
    }

    @Test
    fun slowPingsEndThePingPhaseEarly() = runBlocking {
        val http = object : FakeHttpBase() {
            override fun ping(url: String, firstByteOnly: Boolean): Long {
                pings++
                now += 2_000_000_000
                return 30_000_000
            }
        }
        val result = SpeedTestEngine(http, nanoClock = { http.now }, io = Dispatchers.Unconfined, config = config).run(target) {}
        // 2 s per ping and a 5 s budget: the setup ping plus two more fit, then the phase ends.
        assertEquals(3, http.pings)
        assertEquals(30_000L, result.pingUs)
    }

    @Test
    fun customTargetsNeedHttps() {
        assertNull(SpeedTestTarget.custom("http://example.org/file.bin", ""))
        assertNull(SpeedTestTarget.custom("", ""))
        val t = SpeedTestTarget.custom(" https://example.org/100MB.bin ", "ftp://x")!!
        assertEquals("example.org", t.label)
        assertEquals("https://example.org/100MB.bin", t.downloadUrl)
        assertNull(t.uploadUrl)
        assertTrue(t.pingFirstByteOnly)
    }

    @Test
    fun libreSpeedPathsAreJoinedWithOneSlash() {
        val t = LibreSpeedServer("x", "https://a.example/backend/", "/garbage.php", "empty.php", "empty.php").toTarget()
        assertEquals("https://a.example/backend/garbage.php?ckSize=25", t.downloadUrl)
        assertEquals("https://a.example/backend/empty.php", t.uploadUrl)
    }
}
