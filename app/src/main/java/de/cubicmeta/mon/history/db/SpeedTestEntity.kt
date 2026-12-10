package de.cubicmeta.mon.history.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * One manually started speed test. Rates are in bits per second, latency and jitter in
 * microseconds; a null rate means the phase was skipped or transferred nothing.
 */
@Entity(tableName = "speed_test")
data class SpeedTestEntity(
    @PrimaryKey @ColumnInfo(name = "time_ms") val timeMs: Long,
    /** [de.cubicmeta.mon.speedtest.SpeedTestProvider.id]. */
    @ColumnInfo(name = "provider") val provider: Int,
    /** The server's name or host, as shown at the time of the test. */
    @ColumnInfo(name = "server") val server: String,
    /** [de.cubicmeta.mon.speedtest.SpeedTestTransport.id] of the network the test ran on. */
    @ColumnInfo(name = "transport") val transport: Int,
    @ColumnInfo(name = "ping_us") val pingUs: Long?,
    @ColumnInfo(name = "jitter_us") val jitterUs: Long?,
    @ColumnInfo(name = "down_bps") val downBps: Long?,
    @ColumnInfo(name = "up_bps") val upBps: Long?,
    @ColumnInfo(name = "down_bytes") val downBytes: Long,
    @ColumnInfo(name = "up_bytes") val upBytes: Long,
    /**
     * The network the test ran on: the Wi-Fi's name where the system told it, or a name the user
     * gave the result afterwards. Null when there is neither.
     */
    @ColumnInfo(name = "network_name") val networkName: String? = null,
)

@Dao
interface SpeedTestDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(result: SpeedTestEntity)

    @Query("SELECT * FROM speed_test ORDER BY time_ms DESC LIMIT :limit")
    fun observeLatest(limit: Int): Flow<List<SpeedTestEntity>>

    /** One page of the results, newest first. */
    @Query("SELECT * FROM speed_test ORDER BY time_ms DESC LIMIT :limit OFFSET :offset")
    fun observePage(limit: Int, offset: Int): Flow<List<SpeedTestEntity>>

    @Query("SELECT COUNT(*) FROM speed_test")
    fun observeCount(): Flow<Int>

    @Query("UPDATE speed_test SET network_name = :name WHERE time_ms = :timeMs")
    suspend fun setNetworkName(timeMs: Long, name: String?)

    @Query("DELETE FROM speed_test")
    suspend fun clear()
}
