package app.pistio.core.activity

import app.pistio.core.TrackPoint
import app.pistio.core.map.ResortMap

/**
 * What the skier is doing right now, for the live status line ("Recording · On Gondola Fortini").
 *
 * [ActivitySegmenter] is built for a whole day: it only calls a climb a lift after 40 m and 90 s, so on its own
 * the first minute and a half of every ride reads "Skiing". Here the last ~30 s of fixes decide instead:
 * - a sustained climb (altitude rising at [Config.liftClimbRate] for at least [Config.minSpan]) is a lift;
 * - so is a gentler climb along a lift line of the loaded map;
 * - a lift stays a lift through the level or dipping stretches of a cabin ride and through short stops; standing
 *   still for longer than [Config.liftStopHold] is a stop (off the lift at the top, at the hut), unless the skier is
 *   still mid-way along the lift's line (a chair held in the wind);
 * - no fixes for [Config.silentAfter] means the skier hasn't moved (the phones only report a fix every few metres):
 *   standing still, judged at [now] rather than at the last fix, so a state never sticks while nothing comes in;
 * - too little recent data (a fresh start, or the first seconds after the app was relaunched) keeps the
 *   [previous] state, or says nothing (null: "Starting…") rather than guessing "Skiing".
 */
object LiveActivityDetector {
    data class Config(
        /** The window of recent fixes looked at (s). */
        val window: Double = 30.0,
        /** The recent fixes must span at least this long (s) to say anything. */
        val minSpan: Double = 20.0,
        val minFixes: Int = 5,
        /** A gap longer than this (s) splits the recent fixes: only those after it count. */
        val maxGap: Double = 20.0,
        /** Climbing at least this fast (m/s) and this much (m) over the window is a lift. */
        val liftClimbRate: Double = 0.3,
        val minLiftGain: Double = 6.0,
        /** On a lift line of the map, this climb rate (m/s) is enough. */
        val lineClimbRate: Double = 0.1,
        /** How close (m) to a lift's line the skier must be. */
        val lineDistance: Double = 25.0,
        /** Dropping faster than this (m/s) ends a lift ride (cabins dip a little mid-way). */
        val liftDrop: Double = -0.3,
        val stopSpeed: Double = 0.8,
        /** Standing still this long (s) after a lift ride is a stop, not the lift any more. */
        val liftStopHold: Double = 75.0,
        /** Within this (m) of where the skier stands counts as the same spot. */
        val stillRadius: Double = 20.0,
        /** No fix for this long (s): the skier hasn't moved. */
        val silentAfter: Double = 30.0,
        /** Mid-way along a lift's line: this far (m) from both of its stations. */
        val stationClearance: Double = 80.0,
    )

    private val default = Config()

    /** The live state, or null while there isn't enough data to tell. [now] (epoch s) defaults to the last fix. */
    fun classify(
        points: List<TrackPoint>,
        segments: List<ActivitySegment>,
        map: ResortMap?,
        previous: ActivityKind?,
        now: Double? = null,
        config: Config = default,
    ): ActivityKind? {
        if (points.isEmpty()) return previous
        val end = maxOf(now ?: points.last().time, points.last().time)
        // Nothing heard for a while: the skier hasn't moved. Without a state to go on (a fresh relaunch), still unknown.
        if (end - points.last().time >= config.silentAfter) return previous?.let { still(points, map, it, end, config) }
        val tail = recent(points, config)
        if (tail.size < config.minFixes || tail.last().time - tail.first().time < config.minSpan) return previous
        val rate = climbRate(tail)
        val speed = median(tail.indices.map { speedAt(tail, it) })
        val last = tail.last()
        val onLiftLine = map?.nearestWay(last.coordinate, config.lineDistance)?.isLift == true
        val gain = if (rate != null) rate * (last.time - tail.first().time) else 0.0

        if (speed < config.stopSpeed) return still(points, map, previous, end, config)
        // Moving, but the day's segments call it a stop: a ride in a bus or car (see ActivitySegmenter). Not skiing.
        val lastSeg = segments.lastOrNull()
        if (lastSeg != null && lastSeg.kind == ActivityKind.STOPPED && lastSeg.endIndex == points.lastIndex &&
            lastSeg.start <= tail.first().time
        ) return ActivityKind.STOPPED
        if (rate == null) {
            // Moving, but no altitudes: the map or the day's segments are all there is.
            return when {
                onLiftLine -> ActivityKind.LIFT
                else -> segments.lastOrNull()?.kind?.takeIf { it != ActivityKind.STOPPED } ?: previous
            }
        }
        return when {
            rate >= config.liftClimbRate && gain >= config.minLiftGain -> ActivityKind.LIFT
            onLiftLine && rate >= config.lineClimbRate -> ActivityKind.LIFT
            previous == ActivityKind.LIFT && rate > config.liftDrop && (onLiftLine || map == null) -> ActivityKind.LIFT
            else -> ActivityKind.SKIING
        }
    }

    /**
     * Standing still: a stop, except on a lift for the first [Config.liftStopHold] seconds (chairs and cabins stop
     * now and then) or for as long as the skier is mid-way along a lift's line, away from its stations.
     */
    private fun still(points: List<TrackPoint>, map: ResortMap?, previous: ActivityKind?, end: Double, config: Config): ActivityKind {
        if (previous != ActivityKind.LIFT) return ActivityKind.STOPPED
        if (end - stillSince(points, config) < config.liftStopHold) return ActivityKind.LIFT
        val at = points.last().coordinate
        val lift = map?.nearestWay(at, config.lineDistance)?.takeIf { it.isLift && it.geometry.size >= 2 }
        val midLine = lift != null && lift.geometry.first().distanceTo(at) > config.stationClearance &&
            lift.geometry.last().distanceTo(at) > config.stationClearance
        return if (midLine) ActivityKind.LIFT else ActivityKind.STOPPED
    }

    /** When the skier arrived where they stand: the first of the latest fixes all within [Config.stillRadius]. */
    internal fun stillSince(points: List<TrackPoint>, config: Config = default): Double {
        val here = points.last().coordinate
        var k = points.size - 1
        while (k > 0 && points[k - 1].coordinate.distanceTo(here) <= config.stillRadius) k--
        return points[k].time
    }

    /** The fixes of the last [Config.window] seconds, after the last long gap. */
    internal fun recent(points: List<TrackPoint>, config: Config = default): List<TrackPoint> {
        if (points.isEmpty()) return emptyList()
        val end = points.last().time
        var a = points.size - 1
        while (a > 0 && end - points[a - 1].time <= config.window && points[a].time - points[a - 1].time <= config.maxGap) a--
        return points.subList(a, points.size)
    }

    /** Least-squares vertical speed (m/s) over [p], or null with fewer than 4 altitudes. */
    internal fun climbRate(p: List<TrackPoint>): Double? {
        val xs = ArrayList<Double>(p.size)
        val ys = ArrayList<Double>(p.size)
        for (q in p) q.altitude?.let { xs += q.time; ys += it }
        if (xs.size < 4) return null
        val mx = xs.average()
        val my = ys.average()
        var num = 0.0
        var den = 0.0
        for (i in xs.indices) {
            num += (xs[i] - mx) * (ys[i] - my)
            den += (xs[i] - mx) * (xs[i] - mx)
        }
        return if (den > 0) num / den else null
    }

    /** The reported (Doppler) speed of fix [k], else the speed from the fix before it (or after, for the first). */
    private fun speedAt(p: List<TrackPoint>, k: Int): Double {
        p[k].speed?.takeIf { it >= 0 }?.let { return it }
        val (a, b) = if (k > 0) p[k - 1] to p[k] else if (p.size > 1) p[0] to p[1] else return 0.0
        val dt = b.time - a.time
        return if (dt > 0) a.coordinate.distanceTo(b.coordinate) / dt else 0.0
    }

    private fun median(v: List<Double>): Double {
        if (v.isEmpty()) return 0.0
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    /** "Starting" for null, else the kind's name in lower case: the value logged for a state change. */
    fun label(kind: ActivityKind?): String = kind?.name?.lowercase() ?: "starting"
}
