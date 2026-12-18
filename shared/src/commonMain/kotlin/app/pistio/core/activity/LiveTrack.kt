package app.pistio.core.activity

import app.pistio.core.Coordinate
import app.pistio.core.Geo
import app.pistio.core.TrackPoint

/** One stretch of today's track to draw: a lift ride (thin, dashed) or anything else (the bold track line). */
data class LivePiece(val lift: Boolean, val coordinates: List<Coordinate>)

/**
 * Today's track split for the live map, so lifts don't look like descents.
 *
 * Lift segments from the live analysis are lifts. The newest stretch is often not confirmed yet (a lift
 * only becomes one after [ActivitySegmenter.Config.minLiftDuration] and [ActivitySegmenter.Config.minLiftClimb]),
 * and points may run past the last segment: there, a sustained climb is drawn as a lift too.
 * Everything that isn't a lift ride is the track line, stops included ([still] marks the inside of a stop, which
 * is drawn straight across), so the track is one connected line: neighbouring pieces share their end point.
 * Lift rides are near-straight, so they are simplified: a dash pattern then runs along the cable instead of
 * restarting at every GPS fix.
 */
object LiveTrack {
    /** Climbing faster than this (m/s, over ~30 s) counts as riding up. */
    private const val CLIMB_RATE = 0.3
    /** ...for at least this long (s) and this many metres. */
    private const val MIN_CLIMB_DURATION = 60.0
    private const val MIN_CLIMB = 30.0

    fun pieces(points: List<TrackPoint>, segments: List<ActivitySegment>, maxPoints: Int = 3000): List<LivePiece> {
        val out = ranges(points, segments)
        val step = maxOf(1, points.size / maxPoints)
        return out.map { (lift, r) ->
            val idx = (r step step).toMutableList().also { if (it.last() != r.last) it += r.last }
            val coords = idx.map { points[it].coordinate }
            LivePiece(lift, if (lift) simplify(coords, LIFT_TOLERANCE) else coords)
        }
    }

    /**
     * The stretches of [points] in order: lift rides (true) and the rest (false), as fix index ranges. They cover
     * the whole track and each starts at the fix the one before it ended on.
     */
    fun ranges(points: List<TrackPoint>, segments: List<ActivitySegment>): List<Pair<Boolean, IntRange>> {
        if (points.size < 2) return emptyList()
        val last = points.lastIndex
        var alt: DoubleArray? = null
        fun rest(a: Int, b: Int): List<Pair<Boolean, IntRange>> {
            if (b <= a) return emptyList()
            val smoothed = alt ?: ActivitySegmenter().smoothedAltitudes(points).also { alt = it }
            return splitClimbs(points, smoothed, a, b)
        }
        val out = mutableListOf<Pair<Boolean, IntRange>>()
        var from = 0
        for (seg in segments) {
            if (seg.kind != ActivityKind.LIFT) continue
            val a = maxOf(seg.startIndex, from).coerceAtMost(last); val b = minOf(seg.endIndex, last)
            if (b <= a) continue
            out += rest(from, a)
            out += true to (a..b)
            from = b
        }
        out += rest(from, last)
        return out
    }

    /** Fixes inside a stop (all but its first and last): the track line runs straight across them. */
    fun still(points: List<TrackPoint>, segments: List<ActivitySegment>): BooleanArray {
        val out = BooleanArray(points.size)
        for (seg in segments) {
            if (seg.kind != ActivityKind.STOPPED) continue
            for (i in seg.startIndex + 1 until minOf(seg.endIndex, points.size)) out[i] = true
        }
        return out
    }

    /** Lift rides are drawn within this many metres of the recorded fixes. */
    private const val LIFT_TOLERANCE = 8.0

    /** Douglas-Peucker: the fewest points that stay within [tolerance] metres of [c]. */
    fun simplify(c: List<Coordinate>, tolerance: Double): List<Coordinate> {
        if (c.size < 3) return c
        val keep = BooleanArray(c.size).also { it[0] = true; it[c.lastIndex] = true }
        val stack = ArrayDeque<Pair<Int, Int>>().apply { add(0 to c.lastIndex) }
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast()
            var far = -1; var dist = tolerance
            for (i in a + 1 until b) {
                val d = Geo.distanceToSegment(c[i], c[a], c[b])
                if (d > dist) { dist = d; far = i }
            }
            if (far >= 0) { keep[far] = true; stack.add(a to far); stack.add(far to b) }
        }
        return c.filterIndexed { i, _ -> keep[i] }
    }

    /** [a]..[b] as alternating pieces: sustained climbs (lifts) and the rest. */
    private fun splitClimbs(p: List<TrackPoint>, alt: DoubleArray, a: Int, b: Int): List<Pair<Boolean, IntRange>> {
        val climbing = BooleanArray(b - a + 1) { k ->
            val i = a + k
            var lo = i; var hi = i
            while (lo > a && p[i].time - p[lo - 1].time <= 15.0) lo--
            while (hi < b && p[hi + 1].time - p[i].time <= 15.0) hi++
            val dt = p[hi].time - p[lo].time
            dt > 0 && (alt[hi] - alt[lo]) / dt > CLIMB_RATE
        }
        val climbs = mutableListOf<IntRange>()
        var k = 0
        while (k < climbing.size) {
            if (!climbing[k]) { k++; continue }
            var e = k
            while (e + 1 < climbing.size && climbing[e + 1]) e++
            val s = a + k; val t = a + e
            if (p[t].time - p[s].time >= MIN_CLIMB_DURATION && alt[t] - alt[s] >= MIN_CLIMB) climbs += s..t
            k = e + 1
        }
        // A gap in the recording that ends well above where it started (the app was killed on a lift): a lift too,
        // so the straight line across it is drawn dashed, not as a descent.
        val segmenter = ActivitySegmenter()
        for (i in a + 1..b) {
            if (p[i].time - p[i - 1].time > segmenter.config.minStopDuration && segmenter.climbedAcross(p, i) &&
                climbs.none { i - 1 in it || i in it }) climbs += (i - 1)..i
        }
        climbs.sortBy { it.first }
        if (climbs.isEmpty()) return listOf(false to (a..b))
        val out = mutableListOf<Pair<Boolean, IntRange>>()
        var from = a
        for (c in climbs) {
            if (c.first > from) out += false to (from..c.first)
            out += true to c
            from = c.last
        }
        if (from < b) out += false to (from..b)
        return out
    }
}
