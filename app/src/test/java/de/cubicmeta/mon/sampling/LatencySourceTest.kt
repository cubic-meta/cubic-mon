package de.cubicmeta.mon.sampling

import de.cubicmeta.mon.history.SeriesId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The probe runs on an unconfined dispatcher here, so it completes inside the tick that starts it. */
@OptIn(ExperimentalCoroutinesApi::class)
class LatencySourceTest {
    private var elapsed = 0L
    private var online = true
    private var connectMs: Long? = 42
    private val targets = mutableListOf<Pair<String, Int>>()

    private fun source(scope: CoroutineScope) = LatencySource(
        scope = scope,
        target = { "example.org" to 443 },
        online = { online },
        elapsedClock = { elapsed },
        io = UnconfinedTestDispatcher(),
        connect = { host, port, _ -> targets += host to port; connectMs },
        intervalMs = 30_000,
    )

    @Test
    fun `a successful probe yields latency and zero loss on the next tick`() = runTest {
        val source = source(this)
        assertTrue(source.sample(0).isEmpty())
        val values = source.sample(1_000)
        assertEquals(mapOf(SeriesId.LATENCY_MS to 42L, SeriesId.LOSS_PERMILLE to 0L), values.associate { it.series to it.value })
        assertTrue(values.all { it.point })
        assertTrue("delivered once", source.sample(2_000).isEmpty())
        assertEquals(listOf("example.org" to 443), targets)
    }

    @Test
    fun `a failed probe is a lost one`() = runTest {
        connectMs = null
        val source = source(this)
        source.sample(0)
        assertEquals(listOf(SeriesValue(SeriesId.LOSS_PERMILLE, 1_000, point = true)), source.sample(1_000))
    }

    @Test
    fun `probes keep their spacing`() = runTest {
        val source = source(this)
        source.sample(0)
        elapsed = 29_000
        source.sample(29_000)
        assertEquals(1, targets.size)
        elapsed = 30_000
        source.sample(30_000)
        assertEquals(2, targets.size)
    }

    @Test
    fun `nothing is sent while offline`() = runTest {
        online = false
        val source = source(this)
        source.sample(0)
        assertTrue(targets.isEmpty())
        assertTrue(source.sample(1_000).isEmpty())
    }
}
