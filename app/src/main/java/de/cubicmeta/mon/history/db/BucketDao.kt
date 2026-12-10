package de.cubicmeta.mon.history.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
abstract class BucketDao {
    @Query(
        """
        UPDATE bucket SET
            rx_mobile = rx_mobile + :rxMobile,
            tx_mobile = tx_mobile + :txMobile,
            rx_other = rx_other + :rxOther,
            tx_other = tx_other + :txOther,
            peak_rx_bps = MAX(peak_rx_bps, :peakRxBps),
            peak_tx_bps = MAX(peak_tx_bps, :peakTxBps)
        WHERE tier = :tier AND start_ms = :startMs
        """
    )
    protected abstract suspend fun addTo(
        tier: Int, startMs: Long,
        rxMobile: Long, txMobile: Long, rxOther: Long, txOther: Long,
        peakRxBps: Long, peakTxBps: Long,
    ): Int

    @Insert
    protected abstract suspend fun insert(bucket: BucketEntity)

    /**
     * Adds the byte counts to existing rows (keeping the higher peaks) or inserts new ones.
     * Done by hand because ON CONFLICT DO UPDATE needs SQLite 3.24 (API 30+).
     */
    @Transaction
    open suspend fun upsertAdd(buckets: List<BucketEntity>) {
        for (b in buckets) {
            val updated = addTo(
                b.tier, b.startMs, b.rxMobile, b.txMobile, b.rxOther, b.txOther,
                b.peakRxBps, b.peakTxBps,
            )
            if (updated == 0) insert(b)
        }
    }

    @Query("SELECT * FROM bucket WHERE tier = :tier AND start_ms >= :fromMs ORDER BY start_ms")
    abstract fun observe(tier: Int, fromMs: Long): Flow<List<BucketEntity>>

    @Query("SELECT * FROM bucket WHERE tier = :tier AND start_ms >= :fromMs ORDER BY start_ms")
    abstract suspend fun getFrom(tier: Int, fromMs: Long): List<BucketEntity>

    @Query("SELECT * FROM bucket WHERE tier = :tier AND start_ms = :startMs")
    abstract suspend fun get(tier: Int, startMs: Long): BucketEntity?

    @Query("DELETE FROM bucket WHERE tier = :tier AND start_ms < :beforeMs")
    abstract suspend fun deleteOlderThan(tier: Int, beforeMs: Long): Int

    @Query("SELECT COUNT(*) FROM bucket WHERE tier = :tier")
    abstract suspend fun count(tier: Int): Int
}
