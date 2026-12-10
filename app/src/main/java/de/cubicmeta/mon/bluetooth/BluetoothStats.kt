package de.cubicmeta.mon.bluetooth

import de.cubicmeta.mon.history.db.BtBattery
import de.cubicmeta.mon.history.db.BtSession

/** The profiles a device can be connected with, as bits of [de.cubicmeta.mon.history.db.BtDevice.profiles]. */
enum class BtProfile(val bit: Int) {
    A2DP(1),
    HEADSET(2),
    LE_AUDIO(4),
    HEARING_AID(8),
    GATT(16);

    companion object {
        fun of(bits: Int): List<BtProfile> = entries.filter { bits and it.bit != 0 }
    }
}

/** What a device snapshot from the system says about it; the part of `BluetoothDevice` the app keeps. */
data class BtDeviceInfo(
    val address: String,
    val name: String?,
    val alias: String?,
    val majorClass: Int?,
    val type: Int,
    val bonded: Boolean,
)

/** The derived figures of the Bluetooth page; pure so they can be tested without a device. */
object BluetoothStats {
    /** Time connected within `[fromMs, nowMs]`; a running session counts up to [nowMs]. */
    fun connectedMs(sessions: List<BtSession>, fromMs: Long, nowMs: Long): Long = sessions.sumOf { s ->
        val start = maxOf(s.startMs, fromMs)
        val end = minOf(s.endMs ?: nowMs, nowMs)
        (end - start).coerceAtLeast(0)
    }

    /** Connections that started at or after [fromMs]. */
    fun connectionsSince(sessions: List<BtSession>, fromMs: Long): Int = sessions.count { it.startMs >= fromMs }

    /** The newest session, or null. */
    fun lastSession(sessions: List<BtSession>): BtSession? = sessions.maxByOrNull { it.startMs }

    fun durationMs(session: BtSession, nowMs: Long): Long = ((session.endMs ?: nowMs) - session.startMs).coerceAtLeast(0)

    /**
     * Percent points lost per hour during the newest discharge: the run of levels since the
     * newest session started (or all [points] without one) back to the last rise, which marks
     * a charge in between. Null with less than [MIN_SPAN_MS] of data or no drop at all, since
     * a device that reports in 10 % steps needs a while to show a slope.
     */
    fun drainPerHour(points: List<BtBattery>, sessionStartMs: Long?): Double? {
        val run = points.filter { sessionStartMs == null || it.timeMs >= sessionStartMs }.sortedBy { it.timeMs }
        if (run.size < 2) return null
        var firstIndex = run.lastIndex
        while (firstIndex > 0 && run[firstIndex - 1].level >= run[firstIndex].level) firstIndex--
        val first = run[firstIndex]
        val last = run.last()
        val spanMs = last.timeMs - first.timeMs
        if (spanMs < MIN_SPAN_MS) return null
        val drop = first.level - last.level
        if (drop <= 0) return null
        return drop * HOUR_MS.toDouble() / spanMs
    }

    /**
     * The battery points as chart segments: one per session, so the line does not bridge the
     * gap between two connections (the device may have been charged in its case meanwhile).
     * Points outside every session (written by an older build, or a session that was pruned)
     * form their own segments by gaps of more than [MAX_GAP_MS].
     */
    fun segments(points: List<BtBattery>, sessions: List<BtSession>, nowMs: Long): List<List<BtBattery>> {
        if (points.isEmpty()) return emptyList()
        val sorted = points.sortedBy { it.timeMs }
        val ranges = sessions.map { it.startMs to (it.endMs ?: nowMs) }
        fun sessionOf(t: Long): Int = ranges.indexOfFirst { (s, e) -> t in s..e }
        val result = mutableListOf<MutableList<BtBattery>>()
        var previous: BtBattery? = null
        var previousSession = -2
        for (p in sorted) {
            val session = sessionOf(p.timeMs)
            val split = previous == null ||
                session != previousSession ||
                (session == -1 && p.timeMs - previous.timeMs > MAX_GAP_MS)
            if (split) result += mutableListOf<BtBattery>()
            result.last() += p
            previous = p
            previousSession = session
        }
        return result
    }

    /**
     * [segments], each held at its last level up to the end of its session (or [nowMs] while it
     * runs): a device reports only changes, so its level is known to have stayed until then.
     */
    fun chartSegments(points: List<BtBattery>, sessions: List<BtSession>, nowMs: Long): List<List<BtBattery>> =
        segments(points, sessions, nowMs).map { segment ->
            val last = segment.last()
            val session = sessions.firstOrNull { segment.first().timeMs in it.startMs..(it.endMs ?: nowMs) }
            val end = session?.let { it.endMs ?: nowMs }
            if (end != null && end > last.timeMs) segment + last.copy(timeMs = end) else segment
        }

    /**
     * Only paired devices are recorded. An unpaired one can open an ACL link on its own (a pairing
     * attempt from a stranger nearby), and its self-chosen name would then sit in the device list.
     */
    fun worthRecording(info: BtDeviceInfo): Boolean = info.bonded

    const val HOUR_MS = 3_600_000L
    const val DAY_MS = 24 * HOUR_MS
    const val MIN_SPAN_MS = 30 * 60_000L
    const val MAX_GAP_MS = 2 * HOUR_MS
}
