package de.cubicmeta.mon.bluetooth

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.cubicmeta.mon.history.db.AppDatabase
import de.cubicmeta.mon.history.db.BtSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The repository against a real in-memory Room database, on the JVM via Robolectric. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BluetoothRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: BluetoothRepository
    private var now = 1_000_000L
    private val headphones = BtDeviceInfo("AA:BB", "Buds", null, 0x0400, 1, bonded = true)

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = BluetoothRepository(db.bluetoothDao()) { now }
    }

    @After
    fun tearDown() = db.close()

    private suspend fun sessions() = repo.sessions(0).first()

    @Test
    fun aConnectStoresTheDeviceAndOpensOneSessionEvenWhenReportedTwice() = runTest {
        assertTrue(repo.onConnected(headphones, profiles = 1, nowMs = 100))
        // The manifest receiver and the service's receiver both see the same connect.
        assertFalse(repo.onConnected(headphones, profiles = 1, nowMs = 105))
        assertEquals(listOf(BtSession("AA:BB", 100, null)), sessions())
        val device = repo.device("AA:BB").first()!!
        assertEquals(100L, device.lastConnectedMs)
        assertEquals("Buds", device.displayName)
        assertEquals(100L, device.firstSeenMs)
    }

    @Test
    fun aDisconnectClosesTheSession() = runTest {
        repo.onConnected(headphones, 1, nowMs = 100)
        repo.onDisconnected(headphones, nowMs = 500)
        assertEquals(listOf(BtSession("AA:BB", 100, 500)), sessions())
        val device = repo.device("AA:BB").first()!!
        assertEquals(500L, device.lastDisconnectedMs)
        assertEquals(0, device.profiles)
    }

    @Test
    fun batteryPointsAreWrittenOnlyOnChangeButTheLastLevelAlwaysMoves() = runTest {
        repo.onConnected(headphones, 1, nowMs = 100)
        repo.onBattery(headphones, 80, nowMs = 200)
        repo.onBattery(headphones, 80, nowMs = 300)
        repo.onBattery(headphones, 70, nowMs = 400)
        assertEquals(listOf(200L to 80, 400L to 70), repo.battery("AA:BB", 0).first().map { it.timeMs to it.level })
        val device = repo.device("AA:BB").first()!!
        assertEquals(70, device.lastBattery)
        assertEquals(400L, device.lastBatteryMs)
    }

    @Test
    fun theSameLevelInANewSessionStartsANewPoint() = runTest {
        repo.onConnected(headphones, 1, nowMs = 100)
        repo.onBattery(headphones, 80, nowMs = 200)
        repo.onDisconnected(headphones, nowMs = 300)
        repo.onConnected(headphones, 1, nowMs = 1_000)
        repo.onBattery(headphones, 80, nowMs = 1_100)
        assertEquals(listOf(200L, 1_100L), repo.battery("AA:BB", 0).first().map { it.timeMs })
    }

    @Test
    fun invalidLevelsAreIgnored() = runTest {
        repo.onConnected(headphones, 1, nowMs = 100)
        repo.onBattery(headphones, -1, nowMs = 200)
        repo.onBattery(headphones, 101, nowMs = 300)
        assertNull(repo.device("AA:BB").first()!!.lastBattery)
    }

    @Test
    fun theBatteryFlowStartsWithTheLevelBeforeTheWindow() = runTest {
        repo.onConnected(headphones, 1, nowMs = 100)
        repo.onBattery(headphones, 90, nowMs = 200)
        repo.onBattery(headphones, 80, nowMs = 900)
        assertEquals(listOf(500L to 90, 900L to 80), repo.battery("AA:BB", 500).first().map { it.timeMs to it.level })
    }

    @Test
    fun reconcileClosesStaleSessionsAtTheLastHeartbeatAndOpensMissingOnes() = runTest {
        val watch = BtDeviceInfo("CC:DD", "Watch", null, 0x0700, 2, bonded = true)
        repo.onConnected(headphones, 1, nowMs = 100)
        repo.heartbeat(listOf("AA:BB"), nowMs = 160)
        // The process died; at the restart only the watch is connected.
        repo.reconcile(mapOf(watch to BtProfile.GATT.bit), nowMs = 1_000)
        val byAddress = sessions().associateBy { it.address }
        assertEquals(160L, byAddress.getValue("AA:BB").endMs)
        assertEquals(BtSession("CC:DD", 1_000, null), byAddress.getValue("CC:DD"))
        assertEquals(160L, repo.device("AA:BB").first()!!.lastDisconnectedMs)
    }

    @Test
    fun reconcileWithAnExplicitEndUsesIt() = runTest {
        repo.onConnected(headphones, 1, nowMs = 100)
        repo.reconcile(emptyMap(), nowMs = 1_000, staleEndMs = 1_000)
        assertEquals(1_000L, sessions().single().endMs)
    }

    @Test
    fun pruneDropsOldClosedSessionsAndPointsButKeepsTheDevice() = runTest {
        repo.onConnected(headphones, 1, nowMs = 100)
        repo.onBattery(headphones, 50, nowMs = 150)
        repo.onDisconnected(headphones, nowMs = 200)
        repo.prune(nowMs = 200 + BluetoothRepository.RETENTION_MS + 1)
        assertEquals(emptyList<BtSession>(), sessions())
        assertEquals(0, repo.battery("AA:BB", 0).first().size)
        assertEquals(50, repo.device("AA:BB").first()!!.lastBattery)
    }

    @Test
    fun pruneDropsUnpairedDevicesOnceTheirSessionsAreGone() = runTest {
        // Recorded by an older build that kept unpaired devices with a name.
        val stranger = BtDeviceInfo("EE:FF", "Stranger", null, null, 2, bonded = false)
        repo.onConnected(stranger, 0, nowMs = 100)
        repo.onBattery(stranger, 40, nowMs = 150)
        repo.onDisconnected(stranger, nowMs = 200)
        repo.onConnected(headphones, 1, nowMs = 100)
        repo.onDisconnected(headphones, nowMs = 200)

        repo.prune(nowMs = 300)
        assertNotNull("still has a session", repo.device("EE:FF").first())

        repo.prune(nowMs = 200 + BluetoothRepository.RETENTION_MS + 1)
        assertNull(repo.device("EE:FF").first())
        assertEquals(0, repo.battery("EE:FF", 0).first().size)
        assertNotNull("paired devices stay", repo.device("AA:BB").first())
    }

    @Test
    fun forgetRemovesEverything() = runTest {
        repo.onConnected(headphones, 1, nowMs = 100)
        repo.onBattery(headphones, 50, nowMs = 150)
        repo.forget("AA:BB")
        assertNull(repo.device("AA:BB").first())
        assertEquals(emptyList<BtSession>(), sessions())
        assertEquals(0, repo.battery("AA:BB", 0).first().size)
    }

    @Test
    fun aSnapshotWithTheAdapterOffKeepsTheKnownType() = runTest {
        repo.onConnected(headphones.copy(type = 2), 1, nowMs = 100)
        // Seen on the Pixel: switching Bluetooth off reports the type as unknown (0).
        repo.onDisconnected(headphones.copy(type = BluetoothRepository.TYPE_UNKNOWN), nowMs = 200)
        assertEquals(2, repo.device("AA:BB").first()!!.type)
    }

    @Test
    fun aSnapshotWithoutNameKeepsTheStoredOne() = runTest {
        repo.onConnected(headphones, 1, nowMs = 100)
        repo.onDisconnected(headphones.copy(name = null), nowMs = 200)
        assertEquals("Buds", repo.device("AA:BB").first()!!.name)
    }
}
