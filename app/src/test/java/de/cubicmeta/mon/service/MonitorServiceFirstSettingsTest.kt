package de.cubicmeta.mon.service

import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.Settings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The tick loop must not run on the built-in defaults while the stored settings are still
 * loading: a user who switched the network indicator off would be sampled (and get a
 * notification) for the first seconds after boot. The service therefore waits for the first
 * real value from the settings store, with a timeout so a broken store cannot stall it.
 */
class MonitorServiceFirstSettingsTest {
    @Test
    fun `returns the first value the store emits`() = runTest {
        val stored = Settings(enabled = setOf(Indicator.MEMORY))
        val source = flow {
            delay(100)
            emit(stored)
        }
        assertEquals(stored, MonitorService.awaitFirstSettings(source, timeoutMs = 5_000))
    }

    @Test
    fun `returns null when the store stays silent`() = runTest {
        val silent = flow<Settings> { delay(60_000) }
        assertNull(MonitorService.awaitFirstSettings(silent, timeoutMs = 1_000))
    }

    @Test
    fun `returns the value of an immediately available store`() = runTest {
        val stored = Settings()
        assertEquals(stored, MonitorService.awaitFirstSettings(flow { emit(stored) }, timeoutMs = 1_000))
    }
}
