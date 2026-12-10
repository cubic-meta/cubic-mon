package de.cubicmeta.mon.history.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import de.cubicmeta.mon.history.GaugeBucket
import de.cubicmeta.mon.history.Tier

/**
 * The split columns were added in schema version 4 with a default of 0, so rows from before
 * keep working (and report no split, see [GaugeBucket.hasSplit]).
 */
@Entity(tableName = "gauge_bucket", primaryKeys = ["tier", "start_ms"])
data class GaugeBucketEntity(
    @ColumnInfo(name = "tier") val tier: Int,
    @ColumnInfo(name = "start_ms") val startMs: Long,
    @ColumnInfo(name = "mem_weighted_kb_ms") val memWeightedKbMs: Long,
    @ColumnInfo(name = "mem_weight_ms") val memWeightMs: Long,
    @ColumnInfo(name = "mem_peak_kb") val memPeakKb: Long,
    @ColumnInfo(name = "split_weight_ms", defaultValue = "0") val splitWeightMs: Long = 0,
    @ColumnInfo(name = "total_kb_ms", defaultValue = "0") val totalKbMs: Long = 0,
    @ColumnInfo(name = "free_kb_ms", defaultValue = "0") val freeKbMs: Long = 0,
    @ColumnInfo(name = "cache_kb_ms", defaultValue = "0") val cacheKbMs: Long = 0,
    @ColumnInfo(name = "mapped_kb_ms", defaultValue = "0") val mappedKbMs: Long = 0,
    @ColumnInfo(name = "anon_kb_ms", defaultValue = "0") val anonKbMs: Long = 0,
    @ColumnInfo(name = "kernel_kb_ms", defaultValue = "0") val kernelKbMs: Long = 0,
    @ColumnInfo(name = "android_peak_kb", defaultValue = "0") val androidPeakKb: Long = 0,
)

fun GaugeBucketEntity.toBucket() = GaugeBucket(
    Tier.fromId(tier), startMs,
    memWeightedKbMs, memWeightMs, memPeakKb,
    splitWeightMs, totalKbMs, freeKbMs, cacheKbMs, mappedKbMs, anonKbMs, kernelKbMs, androidPeakKb,
)

fun GaugeBucket.toEntity() = GaugeBucketEntity(
    tier.id, startMs,
    memWeightedKbMs, memWeightMs, memPeakKb,
    splitWeightMs, totalKbMs, freeKbMs, cacheKbMs, mappedKbMs, anonKbMs, kernelKbMs, androidPeakKb,
)
