package de.cubicmeta.mon.bluetooth

import de.cubicmeta.mon.history.db.BluetoothDao
import de.cubicmeta.mon.history.db.BtBattery
import de.cubicmeta.mon.history.db.BtDevice
import de.cubicmeta.mon.history.db.BtSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The Bluetooth history: devices, their connection sessions and the battery levels they
 * reported. Every write is idempotent, because the same connect can arrive twice (the manifest
 * receiver and the service's receiver both get it) and a reconcile may repeat what an event
 * already recorded. One mutex serialises the writers.
 */
class BluetoothRepository(private val dao: BluetoothDao, private val clock: () -> Long) {
    private val mutex = Mutex()

    val devices: Flow<List<BtDevice>> = dao.observeDevices()

    fun device(address: String): Flow<BtDevice?> = dao.observeDevice(address)

    /** Sessions of all devices overlapping `[fromMs, now]`, newest first. */
    fun sessions(fromMs: Long): Flow<List<BtSession>> = dao.observeSessions(fromMs)

    fun sessions(address: String, fromMs: Long): Flow<List<BtSession>> = dao.observeSessions(address, fromMs)

    /**
     * The levels from [fromMs] on, led by the last level before it moved to [fromMs], so a
     * chart starts at the level the window opened with.
     */
    fun battery(address: String, fromMs: Long): Flow<List<BtBattery>> =
        combine(dao.observeBatteryBefore(address, fromMs), dao.observeBattery(address, fromMs)) { before, points ->
            listOfNotNull(before?.copy(timeMs = fromMs)) + points
        }

    /** Stores a connect; true when it opened a new session (not a repeat report of a running one). */
    suspend fun onConnected(info: BtDeviceInfo, profiles: Int, nowMs: Long = clock()): Boolean = mutex.withLock {
        val old = dao.device(info.address)
        val open = dao.openSessions().any { it.address == info.address }
        if (!open) dao.insertSession(BtSession(info.address, nowMs, null))
        dao.putDevice(
            merge(old, info, nowMs).copy(
                lastConnectedMs = if (open) old?.lastConnectedMs ?: nowMs else nowMs,
                profiles = profiles,
                lastSeenMs = nowMs,
            ),
        )
        !open
    }

    suspend fun onDisconnected(info: BtDeviceInfo, nowMs: Long = clock()) = mutex.withLock {
        val old = dao.device(info.address)
        dao.closeSessions(info.address, nowMs)
        dao.putDevice(merge(old, info, nowMs).copy(lastDisconnectedMs = nowMs, lastSeenMs = nowMs, profiles = 0))
    }

    /** Stores a reported level; a new history point only when it changed or the session is new. */
    suspend fun onBattery(info: BtDeviceInfo, level: Int, nowMs: Long = clock()) = mutex.withLock {
        if (level !in 0..100) return@withLock
        val old = dao.device(info.address)
        val sessionStart = dao.openSessions().firstOrNull { it.address == info.address }?.startMs
        val lastMs = old?.lastBatteryMs
        val changed = old?.lastBattery != level || lastMs == null || (sessionStart != null && lastMs < sessionStart)
        if (changed) dao.insertBattery(BtBattery(info.address, nowMs, level))
        dao.putDevice(merge(old, info, nowMs).copy(lastBattery = level, lastBatteryMs = nowMs))
    }

    suspend fun onProfiles(address: String, profiles: Int) = mutex.withLock {
        val old = dao.device(address) ?: return@withLock
        if (old.profiles != profiles) dao.putDevice(old.copy(profiles = profiles))
    }

    /** Marks the connected devices as seen, so a session cut off by a killed process ends close to the truth. */
    suspend fun heartbeat(addresses: Collection<String>, nowMs: Long = clock()) = mutex.withLock {
        for (address in addresses) {
            val old = dao.device(address) ?: continue
            dao.putDevice(old.copy(lastSeenMs = nowMs))
        }
    }

    /**
     * Brings the stored sessions in line with what is connected right now: an open session of a
     * device that is gone ends at [staleEndMs], or at its last heartbeat when that is null (the
     * process was dead, so the real end is unknown); a connected device without one gets one.
     */
    suspend fun reconcile(connected: Map<BtDeviceInfo, Int>, nowMs: Long = clock(), staleEndMs: Long? = null) {
        val byAddress = connected.keys.associateBy { it.address }
        val stale = mutex.withLock { dao.openSessions().filter { it.address !in byAddress } }
        for (session in stale) {
            mutex.withLock {
                val device = dao.device(session.address)
                val end = (staleEndMs ?: device?.lastSeenMs ?: session.startMs).coerceIn(session.startMs, nowMs)
                dao.closeSessions(session.address, end)
                if (device != null) dao.putDevice(device.copy(lastDisconnectedMs = end, profiles = 0))
            }
        }
        for ((info, profiles) in connected) onConnected(info, profiles, nowMs)
    }

    suspend fun prune(nowMs: Long = clock()) = mutex.withLock {
        val cutoff = nowMs - RETENTION_MS
        dao.deleteBatteryOlderThan(cutoff)
        dao.deleteSessionsOlderThan(cutoff)
        dao.deleteUnpairedWithoutSessions()
    }

    suspend fun forget(address: String) = mutex.withLock { dao.deleteDevice(address) }

    private fun merge(old: BtDevice?, info: BtDeviceInfo, nowMs: Long): BtDevice = BtDevice(
        address = info.address,
        // A snapshot taken with the adapter off (or while the permission is being revoked) lacks
        // name, class and type; it must not overwrite what an earlier snapshot learned.
        name = info.name ?: old?.name,
        alias = info.alias ?: old?.alias,
        majorClass = info.majorClass ?: old?.majorClass,
        type = info.type.takeIf { it != TYPE_UNKNOWN } ?: old?.type ?: TYPE_UNKNOWN,
        bonded = info.bonded,
        profiles = old?.profiles ?: 0,
        firstSeenMs = old?.firstSeenMs ?: nowMs,
        lastConnectedMs = old?.lastConnectedMs,
        lastDisconnectedMs = old?.lastDisconnectedMs,
        lastBattery = old?.lastBattery,
        lastBatteryMs = old?.lastBatteryMs,
        lastSeenMs = old?.lastSeenMs,
    )

    companion object {
        /** `BluetoothDevice.DEVICE_TYPE_UNKNOWN`, kept here so the repository stays free of Android types. */
        const val TYPE_UNKNOWN = 0

        /** Sessions and battery points are kept a bit over a year; devices until the user removes them. */
        const val RETENTION_MS = 400 * BluetoothStats.DAY_MS
    }
}
