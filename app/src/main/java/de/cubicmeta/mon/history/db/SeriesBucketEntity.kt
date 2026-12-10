package de.cubicmeta.mon.history.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import de.cubicmeta.mon.history.SeriesBucket
import de.cubicmeta.mon.history.SeriesId
import de.cubicmeta.mon.history.Tier

/** One row per series, tier and bucket start; the index keeps pruning by tier cheap. */
@Entity(
    tableName = "series_bucket",
    primaryKeys = ["series_id", "tier", "start_ms"],
    indices = [Index("tier", "start_ms")],
)
data class SeriesBucketEntity(
    @ColumnInfo(name = "series_id") val seriesId: Int,
    @ColumnInfo(name = "tier") val tier: Int,
    @ColumnInfo(name = "start_ms") val startMs: Long,
    @ColumnInfo(name = "weighted_value_ms") val weightedValueMs: Long,
    @ColumnInfo(name = "weight_ms") val weightMs: Long,
    @ColumnInfo(name = "min_value") val min: Long,
    @ColumnInfo(name = "max_value") val max: Long,
)

/** Null for a series this build does not know. */
fun SeriesBucketEntity.toBucket(): SeriesBucket? = SeriesId.fromId(seriesId)?.let {
    SeriesBucket(it, Tier.fromId(tier), startMs, weightedValueMs, weightMs, min, max)
}

fun SeriesBucket.toEntity() = SeriesBucketEntity(
    series.id, tier.id, startMs, weightedValueMs, weightMs, min, max,
)
