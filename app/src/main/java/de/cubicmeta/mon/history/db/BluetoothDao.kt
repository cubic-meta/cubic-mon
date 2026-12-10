package de.cubicmeta.mon.history.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
abstract class BluetoothDao {
    @Query("SELECT * FROM bt_device")
    abstract fun observeDevices(): Flow<List<BtDevice>>

    @Query("SELECT * FROM bt_device WHERE address = :address")
    abstract fun observeDevice(address: String): Flow<BtDevice?>

    @Query("SELECT * FROM bt_device WHERE address = :address")
    abstract suspend fun device(address: String): BtDevice?

    @Query("SELECT * FROM bt_device")
    abstract suspend fun devices(): List<BtDevice>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertDevice(device: BtDevice): Long

    @Update
    protected abstract suspend fun updateDevice(device: BtDevice)

    /** Inserts or replaces; done by hand because ON CONFLICT DO UPDATE needs SQLite 3.24 (API 30+). */
    @Transaction
    open suspend fun putDevice(device: BtDevice) {
        if (insertDevice(device) == -1L) updateDevice(device)
    }

    @Query("SELECT * FROM bt_session WHERE end_ms IS NULL")
    abstract suspend fun openSessions(): List<BtSession>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertSession(session: BtSession)

    @Query("UPDATE bt_session SET end_ms = :endMs WHERE address = :address AND end_ms IS NULL")
    abstract suspend fun closeSessions(address: String, endMs: Long): Int

    /** Sessions that overlap `[fromMs, now]`, newest first. */
    @Query("SELECT * FROM bt_session WHERE end_ms IS NULL OR end_ms >= :fromMs ORDER BY start_ms DESC")
    abstract fun observeSessions(fromMs: Long): Flow<List<BtSession>>

    @Query("SELECT * FROM bt_session WHERE address = :address AND (end_ms IS NULL OR end_ms >= :fromMs) ORDER BY start_ms DESC")
    abstract fun observeSessions(address: String, fromMs: Long): Flow<List<BtSession>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertBattery(battery: BtBattery)

    @Query("SELECT * FROM bt_battery WHERE address = :address AND time_ms >= :fromMs ORDER BY time_ms")
    abstract fun observeBattery(address: String, fromMs: Long): Flow<List<BtBattery>>

    /** The last level before [beforeMs], so a chart can start with the level the window opened at. */
    @Query("SELECT * FROM bt_battery WHERE address = :address AND time_ms < :beforeMs ORDER BY time_ms DESC LIMIT 1")
    abstract fun observeBatteryBefore(address: String, beforeMs: Long): Flow<BtBattery?>

    @Query("DELETE FROM bt_battery WHERE time_ms < :beforeMs")
    abstract suspend fun deleteBatteryOlderThan(beforeMs: Long): Int

    @Query("DELETE FROM bt_session WHERE end_ms IS NOT NULL AND end_ms < :beforeMs")
    abstract suspend fun deleteSessionsOlderThan(beforeMs: Long): Int

    @Query("DELETE FROM bt_device WHERE address = :address")
    protected abstract suspend fun deleteDeviceRow(address: String)

    @Query("DELETE FROM bt_session WHERE address = :address")
    protected abstract suspend fun deleteSessionsOf(address: String)

    @Query("DELETE FROM bt_battery WHERE address = :address")
    protected abstract suspend fun deleteBatteryOf(address: String)

    @Query(
        "DELETE FROM bt_battery WHERE address IN " +
            "(SELECT address FROM bt_device WHERE bonded = 0 AND address NOT IN (SELECT address FROM bt_session))",
    )
    protected abstract suspend fun deleteBatteryOfUnpairedWithoutSessions()

    @Query("DELETE FROM bt_device WHERE bonded = 0 AND address NOT IN (SELECT address FROM bt_session)")
    protected abstract suspend fun deleteUnpairedWithoutSessionsRows(): Int

    /**
     * Removes unpaired devices that have no session left, with their battery points. Older
     * builds recorded unpaired devices with a name; they leave once their sessions aged out.
     */
    @Transaction
    open suspend fun deleteUnpairedWithoutSessions(): Int {
        deleteBatteryOfUnpairedWithoutSessions()
        return deleteUnpairedWithoutSessionsRows()
    }

    /** Forgets a device with its sessions and battery history. */
    @Transaction
    open suspend fun deleteDevice(address: String) {
        deleteSessionsOf(address)
        deleteBatteryOf(address)
        deleteDeviceRow(address)
    }
}
