package de.cubicmeta.mon.history.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import de.cubicmeta.mon.history.Bucket
import de.cubicmeta.mon.history.Tier

@Entity(tableName = "bucket", primaryKeys = ["tier", "start_ms"])
data class BucketEntity(
    @ColumnInfo(name = "tier") val tier: Int,
    @ColumnInfo(name = "start_ms") val startMs: Long,
    @ColumnInfo(name = "rx_mobile") val rxMobile: Long,
    @ColumnInfo(name = "tx_mobile") val txMobile: Long,
    @ColumnInfo(name = "rx_other") val rxOther: Long,
    @ColumnInfo(name = "tx_other") val txOther: Long,
    @ColumnInfo(name = "peak_rx_bps") val peakRxBps: Long,
    @ColumnInfo(name = "peak_tx_bps") val peakTxBps: Long,
)

fun BucketEntity.toBucket() = Bucket(
    Tier.fromId(tier), startMs, rxMobile, txMobile, rxOther, txOther, peakRxBps, peakTxBps,
)

fun Bucket.toEntity() = BucketEntity(
    tier.id, startMs, rxMobile, txMobile, rxOther, txOther, peakRxBps, peakTxBps,
)
