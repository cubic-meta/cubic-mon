package de.cubicmeta.mon.history.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AlarmDao {
    @Query("SELECT * FROM alarm ORDER BY id")
    fun observe(): Flow<List<AlarmEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(alarm: AlarmEntity): Long

    @Query("DELETE FROM alarm WHERE id = :id")
    suspend fun delete(id: Long)

    /** Switching an alarm off or on also re-arms it. */
    @Query("UPDATE alarm SET enabled = :enabled, firing = 0, last_notified_ms = NULL WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)

    @Query("UPDATE alarm SET firing = :firing, last_notified_ms = :lastNotifiedMs WHERE id = :id")
    suspend fun setState(id: Long, firing: Boolean, lastNotifiedMs: Long?)
}
