package de.cubicmeta.mon.alarm

import de.cubicmeta.mon.service.AlarmSink

/**
 * Checks every alarm on each tick of the loop. The timers are kept here; whether an alarm fires
 * and when it last notified is written back through [saveState], only when that changes. Editing
 * an alarm (any change of its [Alarm.definition]) starts its evaluation afresh.
 */
class AlarmMonitor(
    private val alarms: () -> List<Alarm>,
    private val saveState: suspend (id: Long, firing: Boolean, lastNotifiedMs: Long?) -> Unit,
    private val notify: (alarm: Alarm, value: Long) -> Unit,
) : AlarmSink {
    private val states = HashMap<Long, Pair<Alarm, AlarmState>>()

    override suspend fun check(nowMs: Long, values: Map<AlarmMetric, Long>) {
        val current = alarms()
        if (current.isEmpty() && states.isEmpty()) return
        states.keys.retainAll(current.mapTo(HashSet()) { it.id })
        for (alarm in current) {
            val known = states[alarm.id]?.takeIf { it.first == alarm.definition }?.second
            val previous = known ?: AlarmState(firing = alarm.firing, lastNotifiedMs = alarm.lastNotifiedMs)
            val value = values[alarm.metric]
            val step = AlarmEvaluator.step(alarm, previous, value, nowMs)
            states[alarm.id] = alarm.definition to step.state
            if (step.state.firing != alarm.firing || step.state.lastNotifiedMs != alarm.lastNotifiedMs) {
                saveState(alarm.id, step.state.firing, step.state.lastNotifiedMs)
            }
            if (step.notify && value != null) notify(alarm, value)
        }
    }
}
