package de.cubicmeta.mon

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import de.cubicmeta.mon.speedtest.SpeedTestProvider
import de.cubicmeta.mon.speedtest.SpeedTestTarget
import de.cubicmeta.mon.speedtest.SpeedTestDirectory
import de.cubicmeta.mon.util.SpeedUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The settings store behind the service and the UI: the round trip of every setter, the mapping
 * of stored names (the removed CPU icon option must fall back to the total speed), and the
 * recovery from a preferences file that cannot be read — the flow must yield the
 * defaults instead of crashing the collector. Runs on the JVM: DataStore needs no Android parts.
 */
class SettingsRepositoryTest {
    private val scope = CoroutineScope(Job())
    private val tempDir = Files.createTempDirectory("settings-test").toFile()

    @After
    fun tearDown() {
        scope.cancel()
        tempDir.deleteRecursively()
    }

    private fun repository(name: String) = SettingsRepository(
        PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { File(tempDir, "$name.preferences_pb") },
        ),
    )

    @Test
    fun `an empty store yields the defaults`() = runTest {
        val settings = repository("empty").settings.first()
        assertEquals(SpeedUnit.BYTES, settings.unit)
        assertEquals(IconContent.TOTAL, settings.iconContent)
        assertTrue(settings.startOnBoot)
        assertTrue(settings.networkEnabled)
        assertTrue(settings.memoryEnabled)
        assertEquals(MemoryView.ANDROID, settings.memoryView)
        assertEquals(AppPage.OVERVIEW, settings.startPage)
        assertEquals(ThemeMode.SYSTEM, settings.themeMode)
        assertTrue(settings.liveNotification)
        assertTrue(settings.lockScreenValues)
    }

    @Test
    fun `the lock screen switch round-trips`() = runTest {
        val repo = repository("lock_screen")
        repo.setLockScreenValues(false)
        assertEquals(false, repo.settings.first().lockScreenValues)
        repo.setLockScreenValues(true)
        assertEquals(true, repo.settings.first().lockScreenValues)
    }

    @Test
    fun `the live notification switch round-trips`() = runTest {
        val repo = repository("live_notification")
        repo.setLiveNotification(false)
        assertEquals(false, repo.settings.first().liveNotification)
        repo.setLiveNotification(true)
        assertEquals(true, repo.settings.first().liveNotification)
    }

    @Test
    fun `the theme mode round-trips`() = runTest {
        val repo = repository("theme")
        repo.setThemeMode(ThemeMode.DARK)
        assertEquals(ThemeMode.DARK, repo.settings.first().themeMode)
        repo.setThemeMode(ThemeMode.LIGHT)
        assertEquals(ThemeMode.LIGHT, repo.settings.first().themeMode)
    }

    @Test
    fun `setters round-trip through the store`() = runTest {
        val repo = repository("round-trip")
        repo.setUnit(SpeedUnit.BITS)
        repo.setIconContent(IconContent.MEMORY)
        repo.setStartOnBoot(false)
        repo.setIndicatorEnabled(Indicator.NETWORK, false)
        repo.setIndicatorEnabled(Indicator.MEMORY, true)
        repo.setMemoryView(MemoryView.KERNEL)
        repo.setStartPage(AppPage.MEMORY)

        val settings = repo.settings.first()
        assertEquals(MemoryView.KERNEL, settings.memoryView)
        assertEquals(AppPage.MEMORY, settings.startPage)
        assertEquals(SpeedUnit.BITS, settings.unit)
        assertEquals(IconContent.MEMORY, settings.iconContent)
        assertFalse(settings.startOnBoot)
        assertFalse(settings.networkEnabled)
        assertTrue(settings.memoryEnabled)
    }

    @Test
    fun `devices marked as no auto-connect are added and removed one by one`() = runTest {
        val repo = repository("bt-no-autoconnect")
        assertEquals(emptySet<String>(), repo.btNoAutoConnect.first())
        repo.setBtNoAutoConnect("AA:BB", true)
        repo.setBtNoAutoConnect("CC:DD", true)
        repo.setBtNoAutoConnect("AA:BB", false)
        assertEquals(setOf("CC:DD"), repo.btNoAutoConnect.first())
        // Not part of the settings, so the rest stays at the defaults.
        assertEquals(Settings(), repo.settings.first())
    }

    @Test
    fun `the indicator setter only touches its own flag`() = runTest {
        val repo = repository("single-flag")
        repo.setIndicatorEnabled(Indicator.MEMORY, false)
        val settings = repo.settings.first()
        assertTrue(settings.networkEnabled)
        assertFalse(settings.memoryEnabled)
    }

    @Test
    fun `the flow re-reads after every write`() = runTest {
        val repo = repository("re-read")
        repo.setIndicatorEnabled(Indicator.NETWORK, false)
        assertFalse(repo.settings.first().networkEnabled)
        repo.setIndicatorEnabled(Indicator.NETWORK, true)
        assertTrue(repo.settings.first().networkEnabled)
    }

    @Test
    fun `a pre-generic network_enabled key is honoured and new indicators get their defaults`() = runTest {
        // The 1.x app wrote "network_enabled"/"memory_enabled"; the generic reader must read them
        // unchanged, and switches it has never seen start at their own default.
        val store = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { File(tempDir, "legacy.preferences_pb") },
        )
        store.edit { it[booleanPreferencesKey("network_enabled")] = false }
        val settings = SettingsRepository(store).settings.first()
        assertFalse(settings.networkEnabled)
        assertTrue(settings.memoryEnabled)
        assertTrue(settings.enabledFor(Indicator.BATTERY))
        assertFalse("latency is opt-in", settings.enabledFor(Indicator.LATENCY))
    }

    @Test
    fun `the overview values default to network and memory and round-trip, including an empty set`() = runTest {
        val repo = repository("header")
        assertEquals(setOf(HeaderValue.NETWORK, HeaderValue.MEMORY), repo.settings.first().headerValues)
        repo.setHeaderValue(HeaderValue.CPU, true)
        repo.setHeaderValue(HeaderValue.NETWORK, false)
        assertEquals(setOf(HeaderValue.MEMORY, HeaderValue.CPU), repo.settings.first().headerValues)
        repo.setHeaderValue(HeaderValue.MEMORY, false)
        repo.setHeaderValue(HeaderValue.CPU, false)
        assertEquals(emptySet<HeaderValue>(), repo.settings.first().headerValues)
    }

    @Test
    fun `the notification values default to network and CPU and never exceed two`() = runTest {
        val repo = repository("notification")
        assertEquals(setOf(NotificationValue.NETWORK, NotificationValue.CPU), repo.settings.first().notificationValues)
        repo.setNotificationValue(NotificationValue.MEMORY, true) // a third one is refused
        assertEquals(setOf(NotificationValue.NETWORK, NotificationValue.CPU), repo.settings.first().notificationValues)
        repo.setNotificationValue(NotificationValue.CPU, false)
        repo.setNotificationValue(NotificationValue.MEMORY, true)
        assertEquals(setOf(NotificationValue.NETWORK, NotificationValue.MEMORY), repo.settings.first().notificationValues)
    }

    @Test
    fun `the removed CPU icon option falls back to the total speed`() {
        // An installed app can still hold the stored name "CPU"; the reader must map it.
        assertEquals(IconContent.TOTAL, IconContent.fromStoredName("CPU"))
        assertEquals(IconContent.MEMORY, IconContent.fromStoredName("MEMORY"))
        assertEquals(null, IconContent.fromStoredName("NOPE"))
    }

    @Test
    fun `an unreadable preferences file yields the defaults instead of an exception`() = runTest {
        val file = File(tempDir, "corrupt.preferences_pb")
        file.writeBytes(byteArrayOf(0, 1, 2, 3, 'x'.code.toByte(), 0x7F, -128, 0x0A, 0x00, 0x01))
        val repo = SettingsRepository(
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }),
        )
        assertEquals(Settings(), repo.settings.first())
    }

    @Test
    fun `the setup assistant flag is unset at first and round-trips`() = runTest {
        val repo = repository("onboarding")
        assertEquals(null, repo.onboardingDone.first())
        repo.setOnboardingDone(true)
        assertEquals(true, repo.onboardingDone.first())
        repo.setOnboardingDone(false)
        assertEquals(false, repo.onboardingDone.first())
    }

    @Test
    fun `an unreadable preferences file counts as set up`() = runTest {
        val file = File(tempDir, "corrupt-onboarding.preferences_pb")
        file.writeBytes(byteArrayOf(0, 1, 2, 3, 'x'.code.toByte(), 0x7F, -128, 0x0A, 0x00, 0x01))
        val repo = SettingsRepository(
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }),
        )
        assertEquals(true, repo.onboardingDone.first())
    }

    @Test
    fun `only LibreSpeed is offered until a custom https URL is set`() = runTest {
        val repo = repository("providers")
        assertEquals(listOf(SpeedTestProvider.LIBRESPEED), repo.settings.first().speedTestProviders)

        repo.setSpeedTestUrls("https://example.org/file.bin", "")
        assertEquals(listOf(SpeedTestProvider.LIBRESPEED, SpeedTestProvider.CUSTOM), repo.settings.first().speedTestProviders)

        repo.setSpeedTestUrls("http://example.org/not-https.bin", "")
        assertEquals(listOf(SpeedTestProvider.LIBRESPEED), repo.settings.first().speedTestProviders)
    }

    @Test
    fun `a chosen provider that is no longer offered falls back to LibreSpeed`() = runTest {
        val repo = repository("provider_fallback")
        repo.setSpeedTestUrls("https://example.org/file.bin", "")
        repo.setSpeedTestProvider(SpeedTestProvider.CUSTOM)
        assertEquals(SpeedTestProvider.CUSTOM, repo.settings.first().activeSpeedTestProvider)

        repo.setSpeedTestUrls("", "")
        val removed = repo.settings.first()
        assertEquals(SpeedTestProvider.LIBRESPEED, removed.activeSpeedTestProvider)
        // The choice itself is kept, so setting a URL again brings it back.
        assertEquals(SpeedTestProvider.CUSTOM, removed.speedTestProvider)
    }

    @Test
    fun `every described provider works as the custom provider when its URLs are pasted`() = runTest {
        val repo = repository("known_providers")
        SpeedTestDirectory.entries.forEach { entry ->
            assertEquals(true, SpeedTestTarget.isHttps(entry.website))
            repo.setSpeedTestUrls(entry.downloadUrl, entry.uploadUrl.orEmpty())
            val s = repo.settings.first()
            val target = SpeedTestTarget.custom(s.speedTestDownloadUrl, s.speedTestUploadUrl)
            assertEquals(entry.downloadUrl, target?.downloadUrl)
            assertEquals(entry.uploadUrl, target?.uploadUrl)
        }
    }

    @Test
    fun `a pasted LibreSpeed backend is pinged at empty php, a plain file by its first byte`() {
        val libre = SpeedTestTarget.custom("https://example.org/backend/garbage.php?ckSize=25", "https://example.org/backend/empty.php")
        assertEquals("https://example.org/backend/empty.php", libre?.pingUrl)
        assertEquals(false, libre?.pingFirstByteOnly)

        val file = SpeedTestTarget.custom("https://example.org/1G.iso", "https://example.org/")
        assertEquals("https://example.org/1G.iso", file?.pingUrl)
        assertEquals(true, file?.pingFirstByteOnly)

        val noUpload = SpeedTestTarget.custom("https://example.org/garbage.php", "")
        assertEquals("https://example.org/garbage.php", noUpload?.pingUrl)
        assertEquals(true, noUpload?.pingFirstByteOnly)
    }

    @Test
    fun `a stored provider this build no longer knows reads as LibreSpeed`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(tempDir, "old_provider.preferences_pb") })
        store.edit {
            it[stringPreferencesKey("speed_test_provider")] = "CLOUDFLARE"
            // Written by builds that still had providers to add with one tap; ignored now.
            it[stringSetPreferencesKey("speed_test_added")] = setOf("CLOUDFLARE", "WILHELM_TEL")
        }
        val settings = SettingsRepository(store).settings.first()
        assertEquals(SpeedTestProvider.LIBRESPEED, settings.speedTestProvider)
        assertEquals(listOf(SpeedTestProvider.LIBRESPEED), settings.speedTestProviders)
    }
}
