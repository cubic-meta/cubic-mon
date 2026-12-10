package de.cubicmeta.mon.alarm

import de.cubicmeta.mon.history.db.AlarmDao
import de.cubicmeta.mon.history.db.AlarmEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** The stored alarms; rows of a metric this build does not know are skipped. */
class AlarmRepository(private val dao: AlarmDao) {
    val alarms: Flow<List<Alarm>> = dao.observe().map { rows -> rows.mapNotNull { it.toAlarm() } }

    /** Inserts a new alarm (id 0) or replaces an existing one; an edit starts unfired. */
    suspend fun save(alarm: Alarm) {
        dao.upsert(AlarmEntity.of(alarm.definition))
    }

    suspend fun delete(id: Long) = dao.delete(id)

    suspend fun setEnabled(id: Long, enabled: Boolean) = dao.setEnabled(id, enabled)

    suspend fun saveState(id: Long, firing: Boolean, lastNotifiedMs: Long?) = dao.setState(id, firing, lastNotifiedMs)
}
