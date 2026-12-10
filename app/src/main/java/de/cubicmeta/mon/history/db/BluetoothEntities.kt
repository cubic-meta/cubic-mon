package de.cubicmeta.mon.history.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One Bluetooth device the phone was connected to, with what the app last learned about it.
 * Name and class are refreshed on every connect; [lastBattery] is the last level the device
 * reported (0–100), null while it never reported one.
 */
@Entity(tableName = "bt_device")
data class BtDevice(
    @PrimaryKey @ColumnInfo(name = "address") val address: String,
    @ColumnInfo(name = "name") val name: String?,
    @ColumnInfo(name = "alias") val alias: String?,
    /** `BluetoothClass.majorDeviceClass`, null when the device did not send a class. */
    @ColumnInfo(name = "major_class") val majorClass: Int?,
    /** `BluetoothDevice.getType()`: classic, LE, dual or unknown. */
    @ColumnInfo(name = "type") val type: Int,
    @ColumnInfo(name = "bonded") val bonded: Boolean,
    /** The profiles connected last time, as [de.cubicmeta.mon.bluetooth.BtProfile] bits. */
    @ColumnInfo(name = "profiles") val profiles: Int,
    @ColumnInfo(name = "first_seen_ms") val firstSeenMs: Long,
    @ColumnInfo(name = "last_connected_ms") val lastConnectedMs: Long?,
    @ColumnInfo(name = "last_disconnected_ms") val lastDisconnectedMs: Long?,
    @ColumnInfo(name = "last_battery") val lastBattery: Int?,
    @ColumnInfo(name = "last_battery_ms") val lastBatteryMs: Long?,
    /**
     * The last time the device was seen connected, written once a minute while it is. A
     * session left open by a killed process is closed at this time.
     */
    @ColumnInfo(name = "last_seen_ms") val lastSeenMs: Long?,
) {
    val displayName: String get() = alias?.takeIf { it.isNotBlank() } ?: name?.takeIf { it.isNotBlank() } ?: address
}

/** One connection of a device, from the ACL connect to the disconnect; [endMs] is null while it lasts. */
@Entity(
    tableName = "bt_session",
    primaryKeys = ["address", "start_ms"],
    indices = [Index("end_ms")],
)
data class BtSession(
    @ColumnInfo(name = "address") val address: String,
    @ColumnInfo(name = "start_ms") val startMs: Long,
    @ColumnInfo(name = "end_ms") val endMs: Long?,
)

/** A battery level a device reported; written only when it differs from the previous one. */
@Entity(tableName = "bt_battery", primaryKeys = ["address", "time_ms"])
data class BtBattery(
    @ColumnInfo(name = "address") val address: String,
    @ColumnInfo(name = "time_ms") val timeMs: Long,
    @ColumnInfo(name = "level") val level: Int,
)
