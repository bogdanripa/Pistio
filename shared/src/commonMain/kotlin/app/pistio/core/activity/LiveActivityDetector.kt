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
 * - a lift stays a lift through the level or dipping stretches of a cabin ride and through short stops;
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
    )

    private val default = Config()

    /** The live state, or null while there isn't enough data to tell. */
    fun classify(
        points: List<TrackPoint>,
        segments: List<ActivitySegment>,
        map: ResortMap?,
        previous: ActivityKind?,
        config: Config = default,
    ): ActivityKind? {
        val tail = recent(points, config)
        if (tail.size < config.minFixes || tail.last().time - tail.first().time < config.minSpan) return previous
        val rate = climbRate(tail)
        val speed = median(tail.indices.map { speedAt(tail, it) })
        val last = tail.last()
        val onLiftLine = map?.nearestWay(last.coordinate, config.lineDistance)?.isLift == true
        val gain = if (rate != null) rate * (last.time - tail.first().time) else 0.0

        if (speed < config.stopSpeed) {
            // Chairlifts and cabins stop now and then; a skier standing still is paused.
            return if (previous == ActivityKind.LIFT) ActivityKind.LIFT else ActivityKind.STOPPED
        }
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
