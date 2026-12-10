package de.cubicmeta.mon.history.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * A stretch of time in which an indicator was switched off, so the charts can tell "switched
 * off" from "no data". [indicator] is the [de.cubicmeta.mon.Indicator] name; [endMs] is null
 * while the indicator is still off.
 */
@Entity(tableName = "indicator_off", primaryKeys = ["indicator", "start_ms"])
data class IndicatorOffPeriod(
    @ColumnInfo(name = "indicator") val indicator: String,
    @ColumnInfo(name = "start_ms") val startMs: Long,
    @ColumnInfo(name = "end_ms") val endMs: Long?,
)

@Dao
interface IndicatorOffDao {
    /** The periods that reach into the time from [fromMs] on, open ones included. */
    @Query("SELECT * FROM indicator_off WHERE end_ms IS NULL OR end_ms > :fromMs ORDER BY start_ms")
    fun observeFrom(fromMs: Long): kotlinx.coroutines.flow.Flow<List<IndicatorOffPeriod>>

    @Query("SELECT * FROM indicator_off WHERE end_ms IS NULL")
    suspend fun open(): List<IndicatorOffPeriod>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(period: IndicatorOffPeriod)

    @Query("UPDATE indicator_off SET end_ms = :endMs WHERE indicator = :indicator AND end_ms IS NULL")
    suspend fun close(indicator: String, endMs: Long)
}
