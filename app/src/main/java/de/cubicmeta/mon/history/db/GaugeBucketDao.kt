package de.cubicmeta.mon.history.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
abstract class GaugeBucketDao {
    @Query(
        """
        UPDATE gauge_bucket SET
            mem_weighted_kb_ms = mem_weighted_kb_ms + :memWeightedKbMs,
            mem_weight_ms = mem_weight_ms + :memWeightMs,
            mem_peak_kb = MAX(mem_peak_kb, :memPeakKb),
            split_weight_ms = split_weight_ms + :splitWeightMs,
            total_kb_ms = total_kb_ms + :totalKbMs,
            free_kb_ms = free_kb_ms + :freeKbMs,
            cache_kb_ms = cache_kb_ms + :cacheKbMs,
            mapped_kb_ms = mapped_kb_ms + :mappedKbMs,
            anon_kb_ms = anon_kb_ms + :anonKbMs,
            kernel_kb_ms = kernel_kb_ms + :kernelKbMs,
            android_peak_kb = MAX(android_peak_kb, :androidPeakKb)
        WHERE tier = :tier AND start_ms = :startMs
        """
    )
    protected abstract suspend fun addTo(
        tier: Int, startMs: Long,
        memWeightedKbMs: Long, memWeightMs: Long, memPeakKb: Long,
        splitWeightMs: Long, totalKbMs: Long, freeKbMs: Long, cacheKbMs: Long,
        mappedKbMs: Long, anonKbMs: Long, kernelKbMs: Long, androidPeakKb: Long,
    ): Int

    @Insert
    protected abstract suspend fun insert(bucket: GaugeBucketEntity)

    /**
     * Adds the gauge weights to existing rows (keeping the higher peaks) or inserts new ones.
     * Done by hand because ON CONFLICT DO UPDATE needs SQLite 3.24 (API 30+).
     */
    @Transaction
    open suspend fun upsertAdd(buckets: List<GaugeBucketEntity>) {
        for (b in buckets) {
            val updated = addTo(
                b.tier, b.startMs,
                b.memWeightedKbMs, b.memWeightMs, b.memPeakKb,
                b.splitWeightMs, b.totalKbMs, b.freeKbMs, b.cacheKbMs,
                b.mappedKbMs, b.anonKbMs, b.kernelKbMs, b.androidPeakKb,
            )
            if (updated == 0) insert(b)
        }
    }

    @Query("SELECT * FROM gauge_bucket WHERE tier = :tier AND start_ms >= :fromMs ORDER BY start_ms")
    abstract fun observe(tier: Int, fromMs: Long): Flow<List<GaugeBucketEntity>>

    @Query("DELETE FROM gauge_bucket WHERE tier = :tier AND start_ms < :beforeMs")
    abstract suspend fun deleteOlderThan(tier: Int, beforeMs: Long): Int

    @Query("SELECT COUNT(*) FROM gauge_bucket WHERE tier = :tier")
    abstract suspend fun count(tier: Int): Int
}
