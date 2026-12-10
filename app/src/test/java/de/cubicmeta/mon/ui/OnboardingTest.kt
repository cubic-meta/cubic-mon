package de.cubicmeta.mon.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the setup assistant is due, and that it stays within five steps. */
class OnboardingTest {
    @Test
    fun `a fresh install without a stored decision gets the assistant`() {
        assertTrue(needsOnboarding(stored = null, updatedInstall = false))
    }

    @Test
    fun `an update from a version without the assistant skips it`() {
        assertFalse(needsOnboarding(stored = null, updatedInstall = true))
    }

    @Test
    fun `a finished or skipped assistant is not shown again`() {
        assertFalse(needsOnboarding(stored = true, updatedInstall = false))
        assertFalse(needsOnboarding(stored = true, updatedInstall = true))
    }

    @Test
    fun `running it again from the settings shows it even after an update`() {
        assertTrue(needsOnboarding(stored = false, updatedInstall = false))
        assertTrue(needsOnboarding(stored = false, updatedInstall = true))
    }

    @Test
    fun `the assistant has at most five steps`() {
        assertTrue(OnboardingStep.entries.size <= 5)
    }
}
