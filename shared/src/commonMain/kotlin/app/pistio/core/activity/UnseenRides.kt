package app.pistio.core.activity

import app.pistio.core.Coordinate
import app.pistio.core.TrackPoint
import app.pistio.core.map.ResortMap
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A lift ride ([up]) or a descent seen by the pressure sensor alone, while the GPS was gone (Battery Saver stops it with the
 * screen on some phones). Only when, how long and how many metres: no slope, distance or speed is known, and none is made up.
 */
@Serializable
data class UnseenRide(val up: Boolean, val start: Double, val end: Double, val metres: Double) {
    val duration: Double get() = max(0.0, end - start)
}

/**
 * The pressure sensor's day, kept so that a stretch without GPS can still count its runs, lift rides and vertical.
 *
 * Weather moves the pressure too, but slowly (a storm: under 0.02 m/s), and wind or a cabin door by a few metres; a lift climbs
 * at 0.5 m/s and more and a skier drops faster still. So a ride is a steady move of tens of metres, and nothing else is.
 * Where the sensor was silent nothing is counted. Heights are pressure altitudes, times epoch seconds. Not thread-safe.
 */
class UnseenRides {
    private val times = ArrayList<Double>()
    private val heights = ArrayList<Double>()
    private var sum = 0.0
    private var n = 0
    private var from = 0.0
    /** The lowest fix of the day. */
    private var lowest: Double? = null
    /** When they last [moved], or the first time that was asked. */
    private var movedAt: Double? = null

    /** One reading; about one a second is plenty. */
    fun reading(time: Double, height: Double) {
        if (!height.isFinite() || (n == 0 && times.isNotEmpty() && time <= times.last())) return
        if (n > 0 && (time - from >= STEP || time < from)) flush()
        if (n == 0) from = time
        sum += height; n++
    }

    private fun flush() { if (n > 0) { times += from; heights += sum / n }; sum = 0.0; n = 0 }

    fun clear() { times.clear(); heights.clear(); sum = 0.0; n = 0; lowest = null; movedAt = null }

    /** The pressure altitude around [time], null when the sensor said nothing then. */
    private fun heightAt(time: Double): Double? {
        val i = times.indices.minByOrNull { abs(times[it] - time) } ?: return null
        return heights[i].takeIf { abs(times[i] - time) <= HOLE }
    }

    /** Went up or down lately ([seconds] before [now]): someone on the move, whatever the GPS says. */
    fun moved(now: Double, seconds: Double = 5 * 60.0, metres: Double = 15.0): Boolean {
        val a = times.indexOfFirst { it >= now - seconds }
        if (a < 0) return false
        val h = heights.subList(a, heights.size)
        return h.max() - h.min() >= metres
    }

    /**
     * No fixes and no climb or drop for [LONGEST_REST]: longer than any lunch, so the day is over and was only forgotten. Ask
     * regularly. Until then, silence from the GPS says nothing.
     */
    fun resting(now: Double): Boolean {
        val since = movedAt
        if (since == null || moved(now)) { movedAt = now; return false }
        return now - since >= LONGEST_REST
    }

    /**
     * What to keep with the first fix [next] after the gap since [last]: the rides the GPS missed, or null when there were none or
     * the fixes around the gap tell it all (a cabin without GPS, a short gap in a run). Forgets everything before [next].
     */
    fun between(last: TrackPoint, next: TrackPoint, map: ResortMap?): List<UnseenRide>? {
        for (h in listOfNotNull(last.altitude, next.altitude)) lowest = min(lowest ?: h, h)
        val out = if (next.time - last.time < GAP || last.coordinate.distanceTo(next.coordinate) > FAR) null
            else rides(last, next.time, map, back = true)?.takeIf { r ->
                val up = r.any { it.up }
                val down = r.any { !it.up }
                if (up && down) true
                else if (down) next.time - last.time > ActivitySegmenter.Config().maxGap
                else !ActivitySegmenter().rodeAcross(listOf(last, next), 1)
            }
        val k = times.indexOfFirst { it >= next.time }.let { if (it < 0) times.size else it }
        times.subList(0, k).clear(); heights.subList(0, k).clear()
        return out
    }

    /**
     * The day ends at [now] and no fix came since [last] (the phone stayed in the pocket): the rides since then, on a closing
     * point at the last known place, so rough (1 km) that nothing takes it for a position. Null when there were none.
     */
    fun closing(last: TrackPoint, now: Double, map: ResortMap?): TrackPoint? {
        if (now - last.time < GAP) return null
        val r = rides(last, now, map, back = false) ?: return null
        return TrackPoint(r.last().end, last.coordinate, null, 1_000.0, 0.0, r)
    }

    private fun rides(last: TrackPoint, until: Double, map: ResortMap?, back: Boolean): List<UnseenRide>? {
        flush()
        val a = times.indexOfFirst { it >= last.time }
        if (a < 0) return null
        var b = times.size
        while (b > a && times[b - 1] > until) b--
        // Off the mountain (the bus or the car home) nothing counts any more: below its lowest lift, or above its highest. Without its
        // map: below the lowest fix of the day, unless they're [back] on it.
        val here = heightAt(last.time)
        val alt = last.altitude
        var low = Double.NEGATIVE_INFINITY
        var high = Double.POSITIVE_INFINITY
        if (here != null && alt != null) {
            val ends = map?.takeIf { it.boundingBox?.contains(last.coordinate) == true }?.liftEnds.orEmpty()
                .flatMap { listOfNotNull(it.bottomAlt, it.topAlt) }
            low = here - alt + (ends.minOrNull()?.let { min(it, alt) } ?: if (back) Double.NEGATIVE_INFINITY else min(lowest ?: alt, alt)) - MARGIN
            if (ends.isNotEmpty()) high = here - alt + max(ends.max(), alt) + MARGIN
        }
        return find(times.subList(a, b), heights.subList(a, b), low, high).takeIf { it.isNotEmpty() }
    }

    companion object {
        /** Readings are averaged over this long (s). */
        private const val STEP = 5.0
        /** The sensor silent for longer than this (s): nothing is known about the time between. */
        private const val HOLE = 60.0
        /** A gap in the fixes starts here (s). */
        private const val GAP = 60.0
        /** The next fix this far (m) from the last: a drive somewhere else, not a day on one mountain. */
        private const val FAR = 15_000.0
        private const val MARGIN = 80.0
        private const val LONGEST_REST = 90 * 60.0
        /** Slower than this (m/s) is weather, or standing around. */
        private const val RATE = 0.25
        /** Faster than this (m/s) is no skier: the sensor jumped. */
        private const val JUMP = 20.0
        private const val HALF_WINDOW = 30.0
        private const val MIN_DOWN = 30.0
        /** A lift may stop, or run level, this long (s) in the middle of a ride. */
        private const val PAUSE = 5 * 60.0

        /** The rides in readings [t] (s) and [h] (m), in order; from the first one outside [low]..[high] on, none. */
        internal fun find(t: List<Double>, h: List<Double>, low: Double, high: Double): List<UnseenRide> {
            val out = mutableListOf<UnseenRide>()
            val left = h.indexOfFirst { it < low || it > high }
            var a = 0
            for (i in 1..t.size) {
                if (i < t.size && t[i] - t[i - 1] <= HOLE && abs(h[i] - h[i - 1]) <= JUMP * max(STEP, t[i] - t[i - 1])) continue
                out += piece(t.subList(a, i), h.subList(a, i))
                a = i
            }
            return if (left < 0) out else out.filter { it.end < t[left] }
        }

        private class Move(val dir: Int, var a: Int, var b: Int)

        private fun piece(t: List<Double>, raw: List<Double>): List<UnseenRide> {
            if (t.size < 6) return emptyList()
            // The middle one of five readings: a gust or a slammed door is gone, a climb stays.
            val h = raw.indices.map { i -> raw.subList(max(0, i - 2), min(raw.size, i + 3)).sorted().let { it[it.size / 2] } }
            var a = 0
            var b = 0
            val dir = IntArray(t.size) { i ->
                while (t[i] - t[a] > HALF_WINDOW) a++
                while (b < t.lastIndex && t[b + 1] - t[i] <= HALF_WINDOW) b++
                val rate = if (b > a) (h[b] - h[a]) / (t[b] - t[a]) else 0.0
                if (rate >= RATE) 1 else if (rate <= -RATE) -1 else 0
            }
            val moves = mutableListOf<Move>()
            for (i in dir.indices) {
                if (dir[i] == 0) continue
                val m = moves.lastOrNull()
                if (m != null && m.dir == dir[i] && m.b == i - 1) m.b = i else moves += Move(dir[i], i, i)
            }
            // To the very bottom and top: the window sees the ends late, or early.
            for (m in moves) {
                val from = (m.a downTo 0).takeWhile { t[m.a] - t[it] <= HALF_WINDOW }
                val to = (m.b..t.lastIndex).takeWhile { t[it] - t[m.b] <= HALF_WINDOW }
                m.a = from.minBy { h[it] * m.dir }
                m.b = to.maxBy { h[it] * m.dir }
            }
            fun metres(m: Move) = (h[m.b] - h[m.a]) * m.dir
            val cfg = ActivitySegmenter.Config()
            // Pieces of one ride join over a stop, a level stretch or a small dip; what is still too small is no ride.
            var k = 0
            while (k < moves.size) {
                val m = moves[k]
                val next = (k + 1 until moves.size).firstOrNull { moves[it].dir == m.dir }
                if (next != null && t[moves[next].a] - t[m.b] <= PAUSE &&
                    (k + 1 until next).all { metres(moves[it]) < MIN_DOWN }
                ) {
                    m.b = moves[next].b
                    repeat(next - k) { moves.removeAt(k + 1) }
                } else k++
            }
            return moves.mapNotNull { m ->
                val up = m.dir > 0
                val enough = if (up) metres(m) >= cfg.minLiftClimb && t[m.b] - t[m.a] >= 60.0 else metres(m) >= MIN_DOWN
                if (enough) UnseenRide(up, t[m.a], t[m.b], metres(m)) else null
            }
        }
    }
}

/** A lift ride only the pressure sensor saw, between fixes [startIndex] and [endIndex]. */
data class UnseenLift(val startIndex: Int, val endIndex: Int, val start: Double, val end: Double, val vertical: Double)

/** A run: its skiing [segments], and the descents only the pressure sensor saw, between fixes [startIndex] and [endIndex]. */
class RunParts internal constructor(
    val segments: List<Int>, val unseen: List<UnseenRide>, val startIndex: Int, val endIndex: Int, val start: Double, val end: Double,
)

/** Reading [TrackPoint.unseen] back: the segments stay about fixes only, and what the pressure saw is told from the points. */
object Unseen {
    /** The rides hidden in stop [s], each with the fix after its gap. */
    fun inStop(points: List<TrackPoint>, s: ActivitySegment): List<Pair<Int, UnseenRide>> {
        if (s.kind != ActivityKind.STOPPED) return emptyList()
        val out = mutableListOf<Pair<Int, UnseenRide>>()
        for (i in s.startIndex + 1..min(s.endIndex + 1, points.lastIndex)) points[i].unseen?.forEach { out += i to it }
        return out
    }

    /**
     * The lift rides only the pressure saw. A ride that goes on where another ended, with no descent in between (the skier
     * looked at the phone on the chair), is the same ride: joined, or left to the ride the GPS saw.
     */
    fun lifts(points: List<TrackPoint>, segments: List<ActivitySegment>, alt: DoubleArray): List<UnseenLift> {
        if (points.none { it.unseen != null }) return emptyList()
        val out = mutableListOf<UnseenLift>()
        var seenEnd: Double? = null // the last ride was the GPS's, and ended then
        var open = false // no descent since the last ride
        for (s in segments) when (s.kind) {
            ActivityKind.LIFT -> {
                val u = out.lastOrNull()
                if (open && seenEnd == null && u != null && s.start - u.end <= SAME_RIDE) out.removeAt(out.lastIndex)
                seenEnd = s.end; open = true
            }
            ActivityKind.SKIING -> if (alt[s.startIndex] - alt[s.endIndex] >= STEP_DOWN) open = false
            ActivityKind.STOPPED -> for ((i, r) in inStop(points, s)) {
                if (!r.up) { open = false; continue }
                val gps = seenEnd
                val u = out.lastOrNull()
                if (open && gps != null && r.start - gps <= SAME_RIDE) seenEnd = r.end
                else if (open && gps == null && u != null && r.start - u.end <= SAME_RIDE)
                    out[out.lastIndex] = u.copy(endIndex = i, end = r.end, vertical = u.vertical + r.metres)
                else { out += UnseenLift(i - 1, i, r.start, r.end, r.metres); seenEnd = null }
                open = true
            }
        }
        return out
    }

    private const val SAME_RIDE = 5 * 60.0
    private const val STEP_DOWN = 15.0
}
