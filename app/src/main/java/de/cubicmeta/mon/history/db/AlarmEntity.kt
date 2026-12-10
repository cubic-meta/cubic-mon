package de.cubicmeta.mon.history.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import de.cubicmeta.mon.alarm.Alarm
import de.cubicmeta.mon.alarm.AlarmMetric

/** One alarm; [metric] is the [AlarmMetric] name. Not part of the history export. */
@Entity(tableName = "alarm")
data class AlarmEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val metric: String,
    val lower: Long?,
    val upper: Long?,
    @ColumnInfo(name = "min_duration_ms") val minDurationMs: Long,
    @ColumnInfo(name = "repeat_every_ms") val repeatEveryMs: Long?,
    val enabled: Boolean,
    val firing: Boolean,
    @ColumnInfo(name = "last_notified_ms") val lastNotifiedMs: Long?,
) {
    fun toAlarm(): Alarm? = AlarmMetric.fromStoredName(metric)?.let {
        Alarm(id, it, lower, upper, minDurationMs, repeatEveryMs, enabled, firing, lastNotifiedMs)
    }

    companion object {
        fun of(alarm: Alarm) = AlarmEntity(
            alarm.id, alarm.metric.name, alarm.lower, alarm.upper, alarm.minDurationMs,
            alarm.repeatEveryMs, alarm.enabled, alarm.firing, alarm.lastNotifiedMs,
        )
    }
}
