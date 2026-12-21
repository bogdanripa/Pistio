package app.pistio.core.routing

import app.pistio.core.activity.DayEntry
import app.pistio.core.activity.LiftQueue
import app.pistio.core.activity.QueueLevel
import app.pistio.core.community.LiveReportStyle
import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.max

/** One ride up a lift as a tapped lift shows it: "10:42 · 3 min wait". [entry]: its row in the day's timeline, or -1. */
data class LiftRideWait(val boardedAt: Double, val wait: Double, val line: String, val level: QueueLevel, val entry: Int = -1)

/**
 * What a tapped lift says about its queue, compactly: the wait expected there now (live, usual for this half
 * hour, or your own usual) and your measured rides on it that day. The day screen no longer lists every queue;
 * this is where they show, next to the lift they belong to.
 */
data class LiftWaitInfo(
    /** "Live: ~4 min wait" / "Usually ~4 min at 11:00" / "You usually wait ~2 min at 11:00"; null: nothing measured. */
    val expected: String?,
    /** How bad [expected] is, for its colour dot. */
    val expectedLevel: QueueLevel?,
    /** Where [expected] comes from ([WaitSource.key]), "" when null. */
    val source: String,
    /** Your rides on the lift that day, oldest first. */
    val rides: List<LiftRideWait>,
) {
    val isEmpty: Boolean get() = expected == null && rides.isEmpty()

    companion object {
        /** "10:42 · 3 min wait" / "10:42 · walk-on". */
        fun rideLine(boardedAt: Double, wait: Double, sp: Speech, zone: TimeZone): String {
            val w = LiveReportStyle.wait(wait, sp)
            return if (QueueLevel.of(wait) == QueueLevel.NONE) "${clock(boardedAt, zone)} · $w"
            else "${clock(boardedAt, zone)} · " + sp.t("$w wait", "$w de așteptat")
        }

        /** Today's measured queues at [liftId] (the recording's `liftQueues`), oldest first. */
        fun rides(queues: List<LiftQueue>, liftId: String, sp: Speech): List<LiftRideWait> =
            rides(queues, liftId, sp, TimeZone.currentSystemDefault())

        fun rides(queues: List<LiftQueue>, liftId: String, sp: Speech, zone: TimeZone): List<LiftRideWait> =
            queues.filter { it.liftId == liftId }.sortedBy { it.boardedAt }
                .map { LiftRideWait(it.boardedAt, it.wait, rideLine(it.boardedAt, it.wait, sp, zone), it.level) }

        /** A past day's rides on [liftId] from its timeline (each lift row's wait is that ride's measured queue). */
        fun dayRides(entries: List<DayEntry>, liftId: String, sp: Speech): List<LiftRideWait> =
            dayRides(entries, liftId, sp, TimeZone.currentSystemDefault())

        fun dayRides(entries: List<DayEntry>, liftId: String, sp: Speech, zone: TimeZone): List<LiftRideWait> =
            entries.withIndex().filter { (_, e) -> e.isLift && e.way?.id == liftId }
                .map { (i, e) -> LiftRideWait(e.start, e.wait, rideLine(e.start, e.wait, sp, zone), QueueLevel.of(e.wait), i) }

        /**
         * The live map's lift sheet: the wait expected at [way] if you set off now (what the router uses), and,
         * while a day is recording, your measured rides on it today ([today]: the recording's queues, else null).
         */
        fun of(way: MapWay, profile: SkierProfile, conditions: RoutingConditions, today: List<LiftQueue>?, sp: Speech): LiftWaitInfo {
            val rides = today?.let { rides(it, way.id, sp, conditions.zone) } ?: emptyList()
            val t = way.liftType ?: return LiftWaitInfo(null, null, "", rides)
            val e = LiftWaits.estimate(way, t, profile, conditions, 0.0)
            val queue = max(0.0, e.seconds - LiftWaits.LOADING)
            val w = LiveReportStyle.wait(queue, sp)
            val at = LiftWaits.slotClock(e.at, conditions.zone)
            val about = if (QueueLevel.of(queue) == QueueLevel.NONE) w else "~$w"
            val line = when (e.source) {
                WaitSource.LIVE -> sp.t("Live: $about wait", "Acum: $about de așteptat")
                WaitSource.USUAL -> sp.t("Usually $about at $at", "De obicei $about la $at")
                WaitSource.OWN -> sp.t("You usually wait $about at $at", "De obicei aștepți $about la $at")
                else -> null
            }
            return LiftWaitInfo(line, line?.let { QueueLevel.of(queue) }, if (line != null) e.source.key else "", rides)
        }

        private fun clock(epoch: Double, zone: TimeZone): String {
            val t = Instant.fromEpochMilliseconds((epoch * 1000).toLong()).toLocalDateTime(zone)
            return "${t.hour.toString().padStart(2, '0')}:${t.minute.toString().padStart(2, '0')}"
        }
    }
}
