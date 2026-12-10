package de.cubicmeta.mon.history.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
abstract class SeriesBucketDao {
    @Query(
        """
        UPDATE series_bucket SET
            weighted_value_ms = weighted_value_ms + :weightedValueMs,
            weight_ms = weight_ms + :weightMs,
            min_value = MIN(min_value, :min),
            max_value = MAX(max_value, :max)
        WHERE series_id = :seriesId AND tier = :tier AND start_ms = :startMs
        """
    )
    protected abstract suspend fun addTo(
        seriesId: Int, tier: Int, startMs: Long,
        weightedValueMs: Long, weightMs: Long, min: Long, max: Long,
    ): Int

    @Insert
    protected abstract suspend fun insert(bucket: SeriesBucketEntity)

    /**
     * Adds the weights to existing rows (widening the extremes) or inserts new ones. Done by
     * hand because ON CONFLICT DO UPDATE needs SQLite 3.24 (API 30+).
     */
    @Transaction
    open suspend fun upsertAdd(buckets: List<SeriesBucketEntity>) {
        for (b in buckets) {
            val updated = addTo(b.seriesId, b.tier, b.startMs, b.weightedValueMs, b.weightMs, b.min, b.max)
            if (updated == 0) insert(b)
        }
    }

    @Query(
        "SELECT * FROM series_bucket WHERE series_id IN (:seriesIds) AND tier = :tier AND start_ms >= :fromMs " +
            "ORDER BY series_id, start_ms",
    )
    abstract fun observe(seriesIds: List<Int>, tier: Int, fromMs: Long): Flow<List<SeriesBucketEntity>>

    @Query("DELETE FROM series_bucket WHERE tier = :tier AND start_ms < :beforeMs")
    abstract suspend fun deleteOlderThan(tier: Int, beforeMs: Long): Int

    @Query("SELECT COUNT(*) FROM series_bucket WHERE tier = :tier")
    abstract suspend fun count(tier: Int): Int
}
