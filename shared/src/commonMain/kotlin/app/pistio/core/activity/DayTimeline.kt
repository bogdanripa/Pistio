package app.pistio.core.activity

import app.pistio.core.TrackPoint
import app.pistio.core.i18n.Speech
import app.pistio.core.map.LiftKind
import app.pistio.core.map.MapWay
import app.pistio.core.map.ResortMap
import app.pistio.core.map.liftKind
import kotlin.math.abs
import kotlin.math.max

/**
 * One lift ride on today's list. Indices are inclusive into the day's points; times epoch seconds.
 * [way] is the lift on the map (null away from the map, or with no map loaded).
 */
data class LiftRide(
    val startIndex: Int,
    val endIndex: Int,
    val start: Double,
    val end: Double,
    val way: MapWay?,
    /** Metres climbed, from smoothed altitude. */
    val vertical: Double,
    /** The queue before boarding (s), as the app measured it; null when it wasn't measured. */
    val wait: Double?,
) {
    val duration: Double get() = max(0.0, end - start)
    /** The lift's icon: a gondola, a chair, a cable car, a drag; GENERIC when the lift isn't known. */
    val kind: LiftKind get() = way?.liftKind ?: LiftKind.GENERIC
}

enum class TimelineKind { RUN, LIFT }

/**
 * One row of the live drawer's "Today" list: a run ([run]) or a lift ride ([lift]), exactly one of them set.
 * One class rather than a sealed pair so Swift can switch on [kind] without casts.
 */
data class TimelineItem(val kind: TimelineKind, val run: RunSummary?, val lift: LiftRide?) {
    val start: Double get() = run?.start ?: lift!!.start
    val isRun: Boolean get() = kind == TimelineKind.RUN
    val isLift: Boolean get() = kind == TimelineKind.LIFT
    /** Stable across refreshes while the day grows: a list key. */
    val id: String get() = if (run != null) "run-${run.number}" else "lift-${lift!!.start.toLong()}"
}

/**
 * Today's runs and lift rides in the order they happened, for the live drawer. Runs are the stats' runs
 * ([StatsCalculator.runs], unchanged); lifts are the lift segments, placed on [map] when there is one (which lift,
 * its kind, a cabin ride in pieces joined) with the queue measured before each ([LiftQueueDetector]).
 */
object DayTimeline {
    /** How far a measured queue's boarding may be from a ride's start and still be that ride's (s). */
    private const val SAME_BOARDING = 120.0

    /** Oldest first; the drawer shows it reversed (newest on top). */
    fun build(
        points: List<TrackPoint>,
        segments: List<ActivitySegment>,
        runs: List<RunSummary>,
        map: ResortMap?,
    ): List<TimelineItem> {
        if (points.size < 2) return runs.map { TimelineItem(TimelineKind.RUN, it, null) }
        val alt = ActivitySegmenter().smoothedAltitudes(points)
        val box = map?.boundingBox
        val onMap = map != null && box != null && points.count { box.contains(it.coordinate) } * 2 >= points.size

        val lifts: List<LiftRide> = if (onMap) {
            val legs = DayOnMap(map!!).legs(points, segments)
            val queues = LiftQueueDetector(map).detectOnLegs(points, legs)
            legs.filter { it.kind == ActivityKind.LIFT }.map { l ->
                val q = queues.filter { abs(it.boardedAt - l.start) <= SAME_BOARDING }.minByOrNull { abs(it.boardedAt - l.start) }
                val a = indexAt(points, l.start)
                LiftRide(a, max(a, indexAt(points, l.end)), l.start, l.end, l.way, l.vertical, q?.wait)
            }
        } else {
            segments.filter { it.kind == ActivityKind.LIFT }.map { s ->
                LiftRide(s.startIndex, s.endIndex, s.start, s.end, null, max(0.0, alt[s.endIndex] - alt[s.startIndex]), null)
            }
        }

        val items = runs.map { TimelineItem(TimelineKind.RUN, it, null) } + foldSlivers(lifts).map { TimelineItem(TimelineKind.LIFT, null, it) } +
            Unseen.lifts(points, segments, alt).map { TimelineItem(TimelineKind.LIFT, null, LiftRide(it.startIndex, it.endIndex, it.start, it.end, null, it.vertical, null)) }
        return items.sortedBy { it.start }
    }

    /**
     * A ride matched to the next lift's line for its last seconds (Grostè 1's top station is Grostè 2's bottom one)
     * is still one ride: a piece shorter than a lift ride with barely any climb, touching another ride, joins it.
     */
    private fun foldSlivers(rides: List<LiftRide>): List<LiftRide> {
        val cfg = ActivitySegmenter.Config()
        fun sliver(r: LiftRide) = r.duration < cfg.minLiftDuration && r.vertical < cfg.minLiftClimb / 2
        fun touch(a: LiftRide, b: LiftRide) = b.start - a.end <= TOUCH
        val out = rides.toMutableList()
        var k = 0
        while (k < out.size) {
            val r = out[k]
            if (out.size > 1 && sliver(r)) {
                val prev = out.getOrNull(k - 1)?.takeIf { touch(it, r) && !sliver(it) }
                val next = out.getOrNull(k + 1)?.takeIf { touch(r, it) && !sliver(it) }
                if (prev != null) {
                    out[k - 1] = prev.copy(endIndex = r.endIndex, end = r.end, vertical = prev.vertical + r.vertical)
                    out.removeAt(k); continue
                }
                if (next != null) {
                    out[k + 1] = next.copy(startIndex = r.startIndex, start = r.start, vertical = next.vertical + r.vertical,
                        wait = next.wait ?: r.wait)
                    out.removeAt(k); continue
                }
            }
            k++
        }
        return out
    }

    private const val TOUCH = 5.0

    /**
     * The last run that is over, for the live drawer: "Run 4 · 2.8 km · 420 m down · 6 min". While [skiing], the newest
     * run is still going, so it's the one before. Null before the first run is done.
     */
    fun lastRun(runs: List<RunSummary>, skiing: Boolean, sp: Speech): String? {
        val r = (if (skiing) runs.dropLast(1) else runs).lastOrNull() ?: return null
        return listOfNotNull(sp.texts.run(r.number), if (r.distance > 0) DayInsights.distance(r.distance, sp) else null,
            sp.texts.down(DayInsights.distance(r.vertical, sp)),
            DayInsights.duration(r.duration)).joinToString(" · ")
    }

    /** The row's title: "Gondola 37 Spinale" / "Telegondola 37 Spinale"; "Lift" when it isn't on the map. */
    fun title(ride: LiftRide, sp: Speech): String = ride.way?.let { sp.shortName(it) } ?: sp.texts.lift

    /** "walk-on" / "queue 4 min" ("fără coadă" / "coadă 4 min"), as the queue line words it; null when not measured. */
    fun waitLabel(ride: LiftRide, sp: Speech): String? {
        val w = ride.wait ?: return null
        val words = app.pistio.core.community.LiveReportStyle.wait(w, sp)
        return if (QueueLevel.of(w) == QueueLevel.NONE) words else sp.texts.queue + words
    }

    private fun indexAt(p: List<TrackPoint>, t: Double): Int {
        var lo = 0
        var hi = p.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (p[mid].time < t) lo = mid + 1 else hi = mid
        }
        return lo
    }
}
