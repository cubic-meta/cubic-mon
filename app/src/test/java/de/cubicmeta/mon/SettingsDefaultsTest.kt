package de.cubicmeta.mon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsDefaultsTest {
    @Test
    fun `both indicators are on by default`() {
        val s = Settings()
        assertTrue(s.networkEnabled)
        assertTrue(s.memoryEnabled)
    }

    @Test
    fun `an indicator can be turned off on its own`() {
        val s = Settings(enabled = setOf(Indicator.NETWORK))
        assertTrue(s.networkEnabled)
        assertFalse(s.memoryEnabled)
    }

    @Test
    fun `the service has work when at least one indicator is on`() {
        assertTrue(Settings().anyIndicatorEnabled)
        assertFalse(Settings(enabled = emptySet()).anyIndicatorEnabled)
    }

    @Test
    fun `the icon content falls back to an enabled indicator`() {
        assertEquals(IconContent.MEMORY, Settings(iconContent = IconContent.MEMORY).iconContentToShow())
        assertEquals(IconContent.TOTAL, Settings(iconContent = IconContent.MEMORY, enabled = setOf(Indicator.NETWORK)).iconContentToShow())
        assertEquals(IconContent.MEMORY, Settings(iconContent = IconContent.UPLOAD, enabled = setOf(Indicator.MEMORY)).iconContentToShow())
        assertEquals(IconContent.UPLOAD, Settings(iconContent = IconContent.UPLOAD).iconContentToShow())
        assertEquals(null, Settings(enabled = emptySet()).iconContentToShow())
        assertEquals(IconContent.CPU_PERCENT, Settings(iconContent = IconContent.CPU_PERCENT).iconContentToShow())
        assertEquals(IconContent.MEMORY, Settings(iconContent = IconContent.CPU_PERCENT, enabled = setOf(Indicator.MEMORY)).iconContentToShow())
        assertEquals(IconContent.BATTERY_PERCENT, Settings(iconContent = IconContent.TOTAL, enabled = setOf(Indicator.BATTERY)).iconContentToShow())
    }

    @Test
    fun `bluetooth is opt-in below Android 12, where no permission dialog asks`() {
        assertFalse(Indicator.BLUETOOTH.defaultEnabledOn(30))
        assertTrue(Indicator.BLUETOOTH.defaultEnabledOn(31))
        assertFalse(Indicator.LATENCY.defaultEnabledOn(37))
        assertTrue(Indicator.NETWORK.defaultEnabledOn(26))
    }
}
