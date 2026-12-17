package app.pistio.core.activity

import app.pistio.core.TrackPoint
import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

@Serializable
enum class ActivityKind { SKIING, LIFT, STOPPED }

/** A stretch of one activity; indices are inclusive into the source point list. Times in epoch seconds. */
@Serializable
data class ActivitySegment(
    val kind: ActivityKind,
    val startIndex: Int,
    val endIndex: Int,
    val start: Double,
    val end: Double,
) {
    val duration: Double get() = end - start
}

/**
 * Splits a GPS track into skiing, lift and stopped segments.
 * - stopped: slower than [Config.stopSpeed] for at least [Config.minStopDuration]
 * - lift: a sustained climb of [Config.minLiftClimb] at a steady vertical rate
 * - skiing: everything else that moves (descents and traverses)
 * Altitude is smoothed first because GPS elevation is noisy.
 */
class ActivitySegmenter(val config: Config = Config()) {
    data class Config(
        val stopSpeed: Double = 0.8,
        val minStopDuration: Double = 60.0,
        val minLiftClimb: Double = 40.0,
        val minLiftDuration: Double = 90.0,
        val smoothingWindow: Double = 20.0,
        val maxGap: Double = 300.0,
        /** Longest level/dipping stretch inside one cabin ride (seconds), and how far it may drop (metres). */
        val maxCabinFlat: Double = 600.0,
        val maxCabinDip: Double = 30.0,
    )

    fun segment(points: List<TrackPoint>): List<ActivitySegment> {
        if (points.size < 2) return emptyList()
        val alt = smoothedAltitudes(points)
        val speed = speeds(points)

        val raw = Array(points.size) { i ->
            if (speed[i] < config.stopSpeed) {
                ActivityKind.STOPPED
            } else {
                val (a, b) = window(points, i, 30.0)
                val dt = points[b].time - points[a].time
                val climb = if (dt > 0) (alt[b] - alt[a]) / dt else 0.0
                if (climb > 0.4) ActivityKind.LIFT else ActivityKind.SKIING
            }
        }
        for (i in 1 until points.size) {
            if (points[i].time - points[i - 1].time > config.maxGap) raw[i - 1] = ActivityKind.STOPPED
        }

        var segs = group(raw, points).toMutableList()
        for (k in segs.indices) {
            val s = segs[k]
            when {
                s.kind == ActivityKind.STOPPED && s.duration < config.minStopDuration ->
                    segs[k] = s.copy(kind = neighbourKind(segs, k))
                s.kind == ActivityKind.LIFT -> {
                    val climb = alt[s.endIndex] - alt[s.startIndex]
                    if (climb < config.minLiftClimb || s.duration < config.minLiftDuration) {
                        segs[k] = s.copy(kind = ActivityKind.SKIING)
                    }
                }
                else -> {}
            }
        }
        segs = merge(segs).toMutableList()

        // A chairlift can pause mid-ride: a short stop between two lift parts is still the lift.
        if (segs.size >= 3) {
            for (k in 1 until segs.size - 1) {
                if (segs[k].kind == ActivityKind.STOPPED && segs[k - 1].kind == ActivityKind.LIFT &&
                    segs[k + 1].kind == ActivityKind.LIFT && segs[k].duration < 600
                ) segs[k] = segs[k].copy(kind = ActivityKind.LIFT)
            }
            segs = merge(segs).toMutableList()
        }

        // Gondolas often run level or dip slightly mid-way (Fortini, Grostè, Pradalago in Campiglio). A short,
        // straight, steady stretch without real descent between two lift parts is the same ride.
        var k = 1
        while (k < segs.size - 1) {
            val s = segs[k]
            if (s.kind == ActivityKind.SKIING && segs[k - 1].kind == ActivityKind.LIFT &&
                segs[k + 1].kind == ActivityKind.LIFT && looksLikeCabin(points, alt, s)
            ) {
                segs[k] = s.copy(kind = ActivityKind.LIFT)
                segs = merge(segs).toMutableList()
                k = maxOf(1, k - 1)
            } else k++
        }
        return segs
    }

    private fun looksLikeCabin(p: List<TrackPoint>, alt: DoubleArray, s: ActivitySegment): Boolean {
        if (s.duration <= 0 || s.duration > config.maxCabinFlat) return false
        if (alt[s.endIndex] - alt[s.startIndex] < -config.maxCabinDip) return false
        var path = 0.0
        for (i in s.startIndex + 1..s.endIndex) path += p[i - 1].coordinate.distanceTo(p[i].coordinate)
        if (path / s.duration < 2.5) return false
        val straight = p[s.startIndex].coordinate.distanceTo(p[s.endIndex].coordinate)
        if (path <= 0 || straight / path < 0.9) return false
        // Longer level stretches (Grostè runs level for over 5 minutes) only at a cabin's steady speed.
        if (s.duration > config.maxCabinFlat / 2) {
            val v = speeds(p).copyOfRange(s.startIndex, s.endIndex + 1)
            val mean = v.average()
            val sd = kotlin.math.sqrt(v.sumOf { (it - mean) * (it - mean) } / v.size)
            if (mean <= 0 || sd / mean > 0.25) return false
        }
        return true
    }

    fun smoothedAltitudes(p: List<TrackPoint>): DoubleArray {
        val filled = DoubleArray(p.size)
        var last = p.firstOrNull { it.altitude != null }?.altitude ?: 0.0
        for (i in p.indices) {
            p[i].altitude?.let { last = it }
            filled[i] = last
        }
        return DoubleArray(p.size) { i ->
            val (a, b) = window(p, i, config.smoothingWindow / 2)
            var sum = 0.0
            for (j in a..b) sum += filled[j]
            sum / (b - a + 1)
        }
    }

    fun speeds(p: List<TrackPoint>): DoubleArray = DoubleArray(p.size) { i ->
        val reported = p[i].speed
        if (reported != null && reported >= 0) {
            reported
        } else {
            val (a, b) = window(p, i, 5.0)
            val dt = p[b].time - p[a].time
            if (dt > 0) {
                var d = 0.0
                for (j in a + 1..b) d += p[j - 1].coordinate.distanceTo(p[j].coordinate)
                d / dt
            } else 0.0
        }
    }

    /** Indices bounding a time window centred on [i]. */
    fun window(p: List<TrackPoint>, i: Int, seconds: Double): Pair<Int, Int> {
        var a = i
        var b = i
        while (a > 0 && p[i].time - p[a - 1].time <= seconds) a--
        while (b < p.size - 1 && p[b + 1].time - p[i].time <= seconds) b++
        return a to b
    }

    private fun group(kinds: Array<ActivityKind>, p: List<TrackPoint>): List<ActivitySegment> {
        val out = mutableListOf<ActivitySegment>()
        var start = 0
        for (i in 1..kinds.size) {
            if (i == kinds.size || kinds[i] != kinds[start]) {
                out += ActivitySegment(kinds[start], start, i - 1, p[start].time, p[min(i, kinds.size - 1)].time)
                start = i
            }
        }
        return out
    }

    private fun neighbourKind(segs: List<ActivitySegment>, k: Int): ActivityKind {
        val prev = segs.getOrNull(k - 1)
        val next = segs.getOrNull(k + 1)
        return when {
            prev != null && next != null -> if (prev.duration >= next.duration) prev.kind else next.kind
            prev != null -> prev.kind
            next != null -> next.kind
            else -> ActivityKind.SKIING
        }
    }

    private fun merge(segs: List<ActivitySegment>): List<ActivitySegment> {
        val out = mutableListOf<ActivitySegment>()
        for (s in segs) {
            val last = out.lastOrNull()
            if (last != null && last.kind == s.kind) out[out.size - 1] = last.copy(endIndex = s.endIndex, end = s.end)
            else out += s
        }
        return out
    }
}

/** Day or lifetime statistics. Distances in metres, speeds in m/s, times in seconds. */
@Serializable
data class SkiDayStats(
    val downhillDistance: Double = 0.0,
    val totalDistance: Double = 0.0,
    val topSpeed: Double = 0.0,
    val averageSpeed: Double = 0.0,
    val maxAltitude: Double? = null,
    val minAltitude: Double? = null,
    val verticalDescent: Double = 0.0,
    val runs: Int = 0,
    val liftRides: Int = 0,
    val skiingTime: Double = 0.0,
    val liftTime: Double = 0.0,
    val breakTime: Double = 0.0,
) {
    val activeTime: Double get() = skiingTime + liftTime

    companion object {
        /** Totals for season/lifetime views: sums, maxima, time-weighted average speed. */
        fun combine(all: List<SkiDayStats>): SkiDayStats {
            val downhill = all.sumOf { it.downhillDistance }
            val skiing = all.sumOf { it.skiingTime }
            return SkiDayStats(
                downhillDistance = downhill,
                totalDistance = all.sumOf { it.totalDistance },
                topSpeed = all.maxOfOrNull { it.topSpeed } ?: 0.0,
                averageSpeed = if (skiing > 0) downhill / skiing else 0.0,
                maxAltitude = all.mapNotNull { it.maxAltitude }.maxOrNull(),
                minAltitude = all.mapNotNull { it.minAltitude }.minOrNull(),
                verticalDescent = all.sumOf { it.verticalDescent },
                runs = all.sumOf { it.runs },
                liftRides = all.sumOf { it.liftRides },
                skiingTime = skiing,
                liftTime = all.sumOf { it.liftTime },
                breakTime = all.sumOf { it.breakTime },
            )
        }
    }
}

/** One run of the day: where it is in the track, how long, how far down, how fast. */
data class RunSummary(
    val number: Int,
    val startIndex: Int,
    val endIndex: Int,
    val start: Double,
    val duration: Double,
    val distance: Double,
    val vertical: Double,
    val topSpeed: Double,
) {
    val averageSpeed: Double get() = if (duration > 0) distance / duration else 0.0
}

object StatsCalculator {
    /** Speeds above this are GPS spikes (≈ 162 km/h). */
    const val MAX_PLAUSIBLE_SPEED = 45.0

    fun compute(
        points: List<TrackPoint>,
        segments: List<ActivitySegment>,
        segmenter: ActivitySegmenter = ActivitySegmenter(),
    ): SkiDayStats {
        if (points.size < 2) return SkiDayStats()
        val alt = segmenter.smoothedAltitudes(points)
        val hasAlt = points.any { it.altitude != null }
        var downhill = 0.0
        var total = 0.0
        var top = 0.0
        var vertical = 0.0
        var runs = 0
        var lifts = 0
        var skiing = 0.0
        var lift = 0.0
        var breaks = 0.0
        for (seg in segments) {
            when (seg.kind) {
                ActivityKind.STOPPED -> breaks += seg.duration
                ActivityKind.LIFT -> {
                    lifts++
                    lift += seg.duration
                    total += distance(points, seg)
                }
                ActivityKind.SKIING -> {
                    val d = distance(points, seg)
                    downhill += d
                    total += d
                    skiing += seg.duration
                    var descent = 0.0
                    for (i in seg.startIndex + 1..seg.endIndex) if (alt[i] < alt[i - 1]) descent += alt[i - 1] - alt[i]
                    vertical += descent
                    if (descent >= 30) runs++
                    top = max(top, topSpeed(points, seg))
                }
            }
        }
        return SkiDayStats(
            downhillDistance = downhill, totalDistance = total, topSpeed = top,
            averageSpeed = if (skiing > 0) downhill / skiing else 0.0,
            maxAltitude = if (hasAlt) alt.max() else null, minAltitude = if (hasAlt) alt.min() else null,
            verticalDescent = vertical, runs = runs, liftRides = lifts,
            skiingTime = skiing, liftTime = lift, breakTime = breaks,
        )
    }

    /** Today's runs, as counted in [compute] (skiing with at least 30 m of descent), newest last. */
    fun runs(
        points: List<TrackPoint>,
        segments: List<ActivitySegment>,
        segmenter: ActivitySegmenter = ActivitySegmenter(),
    ): List<RunSummary> {
        if (points.size < 2) return emptyList()
        val alt = segmenter.smoothedAltitudes(points)
        val out = mutableListOf<RunSummary>()
        for (seg in segments) {
            if (seg.kind != ActivityKind.SKIING) continue
            var descent = 0.0
            for (i in seg.startIndex + 1..seg.endIndex) if (alt[i] < alt[i - 1]) descent += alt[i - 1] - alt[i]
            if (descent < 30) continue
            out += RunSummary(out.size + 1, seg.startIndex, seg.endIndex, seg.start, seg.duration,
                distance(points, seg), descent, topSpeed(points, seg))
        }
        return out
    }

    private fun distance(p: List<TrackPoint>, seg: ActivitySegment): Double {
        var d = 0.0
        for (i in seg.startIndex + 1..seg.endIndex) d += p[i - 1].coordinate.distanceTo(p[i].coordinate)
        return d
    }

    /** Best speed over a ~3 s window, ignoring implausible spikes. */
    private fun topSpeed(p: List<TrackPoint>, seg: ActivitySegment): Double {
        if (seg.endIndex <= seg.startIndex) return 0.0
        var best = 0.0
        var a = seg.startIndex
        var dist = 0.0
        for (b in seg.startIndex + 1..seg.endIndex) {
            dist += p[b - 1].coordinate.distanceTo(p[b].coordinate)
            while (a < b && p[b].time - p[a].time > 3) {
                dist -= p[a].coordinate.distanceTo(p[a + 1].coordinate)
                a++
            }
            val dt = p[b].time - p[a].time
            var v = if (dt >= 1) dist / dt else 0.0
            p[b].speed?.let { if (it >= 0) v = max(v, it) }
            if (v <= MAX_PLAUSIBLE_SPEED) best = max(best, v)
        }
        return best
    }
}
