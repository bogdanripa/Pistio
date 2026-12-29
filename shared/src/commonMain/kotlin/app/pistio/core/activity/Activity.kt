package app.pistio.core.activity

import app.pistio.core.Coordinate
import app.pistio.core.TrackPoint
import app.pistio.core.map.PointOfInterest
import app.pistio.core.map.ResortMap
import kotlinx.serialization.Serializable
import kotlin.math.abs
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
        /**
         * A vehicle (the bus back to the hotel, a car): averaging at least [vehicleSpeed] (m/s, ≈ 25 km/h) over
         * [vehicleWindow] seconds on the level, uphill, or downhill gentler than [vehicleGrade] (drop per metre),
         * for at least [minVehicleDuration] seconds. A skier can't hold that on a road's gradient; the fastest
         * cabins move about 6 m/s along their line.
         */
        val vehicleSpeed: Double = 7.0,
        val vehicleWindow: Double = 60.0,
        val vehicleGrade: Double = -0.03,
        val minVehicleDuration: Double = 90.0,
        /** A climb taken for a lift ride is a vehicle (a bus up a road) only this fast (m/s, ≈ 32 km/h). */
        val vehicleLiftSpeed: Double = 9.0,
        /** Around a ride, travel without a ski slope's drop (gentler than this per metre) is the same ride. */
        val vehicleEdgeGrade: Double = -0.05,
        /**
         * A gap in the recording that climbed at least [minLiftClimb] at this pace (m/s) or more is a lift ride (with
         * its queue, when that went unrecorded too): the slowest chairs climb about 0.5 m/s, a queue plus a ride
         * still averages above this, and a long lunch followed by a lift doesn't.
         */
        val gapLiftRate: Double = 0.25,
        /** A ride's ends stretch over a steady straight climb at least this fast (m/s), for up to [maxLiftEdge] s... */
        val liftEdgeSpeed: Double = 1.5,
        val maxLiftEdge: Double = 180.0,
        /** ...that rose at least this much (m). */
        val minLiftEdgeClimb: Double = 5.0,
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
            // A gap in the recording (app killed, paused, no good fix in a cabin) that climbed at a lift's pace is a
            // lift ridden while little was recorded; any other long gap, or one that climbed slowly (a long lunch,
            // then a lift), is a stop, which still ends the run before it ([StatsCalculator.runGroups]).
            val dt = points[i].time - points[i - 1].time
            // What the pressure sensor saw across the gap is told apart (see [Unseen]): to the fixes it's a stop.
            if (points[i].unseen != null) { raw[i - 1] = ActivityKind.STOPPED; continue }
            if (dt > config.minStopDuration && rodeAcross(points, i)) raw[i - 1] = ActivityKind.LIFT
            else if (dt > config.maxGap || (dt > config.minStopDuration && climbedAcross(points, i))) raw[i - 1] = ActivityKind.STOPPED
        }

        var segs = group(raw, points).toMutableList()
        for (k in segs.indices) {
            val s = segs[k]
            when {
                s.kind == ActivityKind.STOPPED && s.duration < config.minStopDuration ->
                    segs[k] = s.copy(kind = neighbourKind(segs, k))
                s.kind == ActivityKind.LIFT -> {
                    val climb = alt[s.endIndex] - alt[s.startIndex]
                    // A ride seen through a gap is a ride however few fixes it has (see rodeAcross).
                    val gapRide = (s.startIndex..s.endIndex).any { it < points.lastIndex &&
                        points[it + 1].time - points[it].time > config.minStopDuration && rodeAcross(points, it + 1) }
                    if (!gapRide && (climb < config.minLiftClimb || s.duration < config.minLiftDuration)) {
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
                    segs[k + 1].kind == ActivityKind.LIFT && segs[k].duration < 600 && Unseen.inStop(points, segs[k]).isEmpty()
                ) segs[k] = segs[k].copy(kind = ActivityKind.LIFT)
            }
            segs = merge(segs).toMutableList()
        }

        // The centred climb window starts a lift ride late: the first seconds after boarding look like skiing, which
        // would pull the queue at the bottom into the run before it. A short climbing stretch right before a lift is the lift.
        for (j in 0 until segs.size - 1) {
            val s = segs[j]
            if (s.kind != ActivityKind.SKIING || segs[j + 1].kind != ActivityKind.LIFT) continue
            if (s.duration <= 30 && alt[s.endIndex] >= alt[s.startIndex]) {
                segs[j] = s.copy(kind = ActivityKind.LIFT)
                continue
            }
            // A chair that climbs gently out of the station (under the 0.4 m/s the climb window needs) is still the
            // chair: a steady, straight, climbing move right before the ride is the ride.
            val from = liftEdge(points, alt, segs[j + 1].startIndex, s.startIndex, forward = false)
            if (from < segs[j + 1].startIndex) {
                segs[j] = s.copy(endIndex = from - 1, end = points[from].time)
                segs[j + 1] = segs[j + 1].copy(startIndex = from, start = points[from].time)
            }
        }
        segs = merge(segs.filter { it.endIndex >= it.startIndex }).toMutableList()

        // ...and ends it early: the last seconds of the ride, still climbing, look like skiing when the run starts
        // right at the top. They'd start the run on whatever slope runs under the lift's line (Boch's line above
        // blue 72) and add the chair's last 50-100 m to it. Up to 30 s of climbing right after a lift is the lift.
        for (j in 1 until segs.size) {
            val s = segs[j]
            if (s.kind != ActivityKind.SKIING || segs[j - 1].kind != ActivityKind.LIFT) continue
            var i = s.startIndex
            while (i <= s.endIndex && points[i].time - s.start <= 30 && alt[i] >= alt[i - 1]) i++
            // ...and longer when it's still a chair's steady, straight climb (Boch's last minute is gentle).
            val far = liftEdge(points, alt, s.startIndex - 1, s.endIndex, forward = true)
            if (far + 1 > i) i = far + 1
            if (i == s.startIndex) continue
            if (i > s.endIndex) {
                segs[j] = s.copy(kind = ActivityKind.LIFT)
            } else {
                segs[j - 1] = segs[j - 1].copy(endIndex = i - 1, end = points[i].time)
                segs[j] = s.copy(startIndex = i, start = points[i].time)
            }
        }
        segs = merge(segs).toMutableList()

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
        return withoutVehicles(points, alt, segs)
    }

    /**
     * Rides in a vehicle are neither skiing nor a lift: they become stops, so they add no distance, vertical, top
     * speed or lift ride, and (moving, unlike a real stop) they end the run before them ([StatsCalculator.runGroups]).
     * A ride is a stretch of at least [Config.minVehicleDuration] holding [Config.vehicleSpeed] without a ski
     * slope's drop, widened over the slow, level bits around it (pulling away, the stops) up to where a real
     * descent or a lift begins. A bus down a steep valley road still looks like skiing: only the map could tell.
     */
    private fun withoutVehicles(p: List<TrackPoint>, alt: DoubleArray, segs: List<ActivitySegment>): List<ActivitySegment> {
        if (p.size < 3) return segs
        val kind = arrayOfNulls<ActivityKind>(p.size)
        for (s in segs) for (i in s.startIndex..s.endIndex) kind[i] = s.kind
        // Metres and seconds of unbroken travel up to each fix, so any window's travel is a subtraction.
        val cumD = DoubleArray(p.size)
        val cumT = DoubleArray(p.size)
        for (k in 1 until p.size) {
            val dt = p[k].time - p[k - 1].time
            val on = dt > 0 && dt <= MAX_STEP_GAP
            cumD[k] = cumD[k - 1] + if (on) p[k - 1].coordinate.distanceTo(p[k].coordinate) else 0.0
            cumT[k] = cumT[k - 1] + if (on) dt else 0.0
        }
        fun travel(a: Int, b: Int) = (cumD[b] - cumD[a]) to (cumT[b] - cumT[a])
        fun level(i: Int): Boolean {
            if (kind[i] == ActivityKind.LIFT) return false
            val (a, b) = window(p, i, 15.0)
            val path = travel(a, b).first
            // Under 1 m/s across the window (standing, shuffling) is no ski descent, whatever the smoothed altitude says.
            return path < 30.0 || alt[b] - alt[a] >= config.vehicleEdgeGrade * path
        }
        val fast = BooleanArray(p.size) { i ->
            val (a, b) = window(p, i, config.vehicleWindow / 2)
            // Without altitudes there's no telling a road from a slope.
            if (p[a].altitude == null || p[b].altitude == null) return@BooleanArray false
            val (path, dt) = travel(a, b)
            if (dt < config.vehicleWindow * 2 / 3) return@BooleanArray false
            val v = path / dt
            // What the segmenter took for a lift is one only at a lift's pace: no cabin or chair moves 9 m/s.
            v >= config.vehicleSpeed && alt[b] - alt[a] >= config.vehicleGrade * path &&
                (kind[i] != ActivityKind.LIFT || v >= config.vehicleLiftSpeed)
        }
        val vehicle = BooleanArray(p.size)
        var i = 0
        while (i < p.size) {
            if (!fast[i]) { i++; continue }
            var j = i
            while (j + 1 < p.size && fast[j + 1] && p[j + 1].time - p[j].time <= config.maxGap) j++
            if (p[j].time - p[i].time >= config.minVehicleDuration) {
                var a = i
                while (a > 0 && level(a - 1) && p[a].time - p[a - 1].time <= config.maxGap) a--
                var b = j
                while (b < p.size - 1 && level(b + 1) && p[b + 1].time - p[b].time <= config.maxGap) b++
                for (k in a..b) vehicle[k] = true
            }
            i = j + 1
        }
        if (vehicle.none { it }) return segs
        // No lift ride has a bus ride in it: a "lift" that does was the bus climbing a road, all of it.
        for (s in segs) if (s.kind == ActivityKind.LIFT && (s.startIndex..s.endIndex).any { vehicle[it] }) {
            for (k in s.startIndex..s.endIndex) vehicle[k] = true
        }
        val out = mutableListOf<ActivitySegment>()
        for (s in segs) {
            var a = s.startIndex
            for (k in s.startIndex..s.endIndex) {
                val last = k == s.endIndex
                if (!last && vehicle[k + 1] == vehicle[k]) continue
                val kd = if (vehicle[a]) ActivityKind.STOPPED else s.kind
                val end = if (last) s.end else p[k + 1].time
                out += ActivitySegment(kd, a, k, if (a == s.startIndex) s.start else p[a].time, end)
                a = k + 1
            }
        }
        return merge(out)
    }

    private companion object {
        /** Fixes further apart than this (s) aren't one continuous move. */
        const val MAX_STEP_GAP = 15.0
    }

    /**
     * How far a lift ride that ends (or starts) at fix [edge] really goes, stepping [forward] (or back) no further
     * than [limit] nor [Config.maxLiftEdge] seconds: over fixes still climbing (smoothed, a little noise allowed)
     * at a lift's walking-pace-or-more along a straight line. [edge] itself when the next fix isn't like that, or
     * when the stretch climbed under [Config.minLiftEdgeClimb]. Skiers don't climb steadily in a straight line.
     */
    private fun liftEdge(p: List<TrackPoint>, alt: DoubleArray, edge: Int, limit: Int, forward: Boolean): Int {
        val step = if (forward) 1 else -1
        var i = edge
        while (true) {
            val n = i + step
            if (if (forward) n > limit else n < limit) break
            if (abs(p[n].time - p[edge].time) > config.maxLiftEdge) break
            val (a, b) = window(p, n, 5.0)
            val dt = p[b].time - p[a].time
            var d = 0.0
            for (k in a + 1..b) d += p[k - 1].coordinate.distanceTo(p[k].coordinate)
            if (dt <= 0 || d / dt < config.liftEdgeSpeed) break
            val rising = if (forward) alt[n] >= alt[i] - 0.3 else alt[n] <= alt[i] + 0.3
            if (!rising) break
            i = n
        }
        if (i == edge) return edge
        val lo = min(i, edge)
        val hi = max(i, edge)
        if (alt[hi] - alt[lo] < config.minLiftEdgeClimb) return edge
        var path = 0.0
        for (k in lo + 1..hi) path += p[k - 1].coordinate.distanceTo(p[k].coordinate)
        val straight = p[lo].coordinate.distanceTo(p[hi].coordinate)
        return if (path > 0 && straight / path >= 0.95) i else edge
    }

    /**
     * True when fix [i] is at least [Config.minLiftClimb] above fix [i] - 1 and the climb across the gap between
     * them is a lift's pace ([Config.gapLiftRate]): a ride with no good fixes in the cabin, or recorded only in part.
     */
    fun rodeAcross(p: List<TrackPoint>, i: Int): Boolean {
        val dt = p[i].time - p[i - 1].time
        val a = p[i - 1].altitude ?: return false
        val b = p[i].altitude ?: return false
        return dt > 0 && b - a >= config.minLiftClimb && (b - a) / dt >= config.gapLiftRate
    }

    /** True when the track rose at least [Config.minLiftClimb] between fix [i] - 1 and fix [i]. */
    fun climbedAcross(p: List<TrackPoint>, i: Int): Boolean {
        val a = p[i - 1].altitude ?: return false
        val b = p[i].altitude ?: return false
        return b - a >= config.minLiftClimb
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
    /**
     * Ski distance: the headline "Skied"/"Distance" everywhere (drawer, Live Activity, notification, watch,
     * logbook). Counted runs only (no lifts, walks, queues or stops), poor and standing-still fixes left out, with
     * the drop (3D). See [StatsCalculator.skiDistance].
     */
    val downhillDistance: Double = 0.0,
    /** Ski distance plus lift rides. Not a headline: Ski Tracks and friends show ski distance only. */
    val totalDistance: Double = 0.0,
    val topSpeed: Double = 0.0,
    /**
     * The typical moving speed on runs (m/s), shown as "Typical speed": the median, not the mean, of the speeds
     * skied (time-weighted), so one slow traverse or a fall doesn't pull it down. See [StatsCalculator.typicalSpeed].
     * (Named for what it was before [StatsCalculator.VERSION] 8; saved days are recomputed.)
     */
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
    companion object {
        /**
         * Totals for season/lifetime views: sums, maxima, and the typical speed: the days' typical speeds, their
         * median weighted by how long each day skied (a day's own steps aren't kept in its stats).
         */
        fun combine(all: List<SkiDayStats>): SkiDayStats {
            val downhill = all.sumOf { it.downhillDistance }
            val skiing = all.sumOf { it.skiingTime }
            val typical = app.pistio.core.Median.weighted(all.filter { it.averageSpeed > 0 }.map { it.averageSpeed to it.skiingTime })
            return SkiDayStats(
                downhillDistance = downhill,
                totalDistance = all.sumOf { it.totalDistance },
                topSpeed = all.maxOfOrNull { it.topSpeed } ?: 0.0,
                averageSpeed = typical ?: if (skiing > 0) downhill / skiing else 0.0,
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

/**
 * One run of the day: from leaving a lift to boarding the next one (or a long break). Short stops on the way
 * (waiting for friends, a fall) stay inside the run: [duration] is moving time, [pause] the time stood still.
 */
data class RunSummary(
    val number: Int,
    val startIndex: Int,
    val endIndex: Int,
    val start: Double,
    val duration: Double,
    val distance: Double,
    val vertical: Double,
    val topSpeed: Double,
    /** Seconds stopped inside the run. */
    val pause: Double = 0.0,
    /** The run's typical moving speed (m/s), the median of its speeds ([StatsCalculator.typicalSpeed]); 0: not known. */
    val typicalSpeed: Double = 0.0,
) {
    /** What the apps show as the run's "Typical" speed: [typicalSpeed], else distance over moving time. */
    val averageSpeed: Double get() = if (typicalSpeed > 0) typicalSpeed else if (duration > 0) distance / duration else 0.0
    val end: Double get() = start + duration + pause
}

object StatsCalculator {
    /** Speeds above this are GPS spikes (≈ 162 km/h). */
    const val MAX_PLAUSIBLE_SPEED = 45.0

    /** Faster gains than this (m/s²) between two fixes are GPS jumps, not a skier. */
    const val MAX_ACCELERATION = 8.0

    /** A top speed counts only when held for this long (seconds). */
    const val SUSTAIN = 3.0

    /** ...at no less than this share of that speed in any second of it. */
    private const val HOLD = 0.75

    /** When at least this share of a stretch's fixes report a (Doppler) speed, top speed is those speeds alone. */
    private const val DOPPLER_SHARE = 0.8

    /** A run ends at a lift, or after a stop this long (seconds)... */
    const val LONG_BREAK = 12 * 60.0

    /** ...or after this long stopped at a hut or bar. */
    const val HUT_BREAK = 5 * 60.0

    /** How close to a hut a stop must be to count as a stop at that hut (metres). */
    const val HUT_RADIUS = 80.0

    /**
     * Bumped whenever runs or stats are counted differently, so the apps recompute saved days once.
     * 2: runs no longer split at short stops; top speed must hold for 3 s and GPS jumps are dropped.
     * 3: a lift ridden while the recording was paused ends the run; recordings cut by a restart are joined.
     * 4: the last climbing seconds of a lift ride are the ride, not the start of the next run.
     * 5: distance is ski distance (runs only, 3D), without poor fixes or GPS wander while standing still.
     * 6: rides in a bus or car aren't skiing; vertical and top speed count runs only; top speed trusts the phone's
     *    own (Doppler) speed over speeds worked out from positions.
     * 7: a gap in the recording that climbed at a lift's pace (no good fix in the cabin, paused in the queue) is a
     *    lift ride, not a stop; a chair's gentle first and last minutes are the ride, not skiing.
     * 8: the day's speed is the typical (median) moving speed, not the mean.
     */
    const val VERSION = 8

    /** Huts and bars of [map] where a long stop ends a run. */
    fun huts(map: ResortMap?): List<Coordinate> =
        map?.pointsOfInterest?.filter { it.kind == PointOfInterest.Kind.RESTAURANT || it.kind == PointOfInterest.Kind.BAR }
            ?.map { it.coordinate } ?: emptyList()

    fun compute(
        points: List<TrackPoint>,
        segments: List<ActivitySegment>,
        segmenter: ActivitySegmenter = ActivitySegmenter(),
        huts: List<Coordinate> = emptyList(),
    ): SkiDayStats {
        if (points.size < 2) return SkiDayStats()
        val alt = segmenter.smoothedAltitudes(points)
        val hasAlt = points.any { it.altitude != null }
        var downhill = 0.0
        var total = 0.0
        var top = 0.0
        var vertical = 0.0
        var lifts = 0
        var skiing = 0.0
        var lift = 0.0
        var breaks = 0.0
        for (seg in segments) {
            when (seg.kind) {
                ActivityKind.STOPPED -> {
                    val rides = Unseen.inStop(points, seg).map { it.second }
                    breaks += max(0.0, seg.duration - rides.sumOf { it.duration })
                    skiing += rides.filter { !it.up }.sumOf { it.duration }
                    lift += rides.filter { it.up }.sumOf { it.duration }
                }
                ActivityKind.LIFT -> {
                    lifts++
                    lift += seg.duration
                    total += distance(points, seg.startIndex, seg.endIndex)
                }
                ActivityKind.SKIING -> skiing += seg.duration
            }
        }
        // Ski distance, vertical and top speed: the runs only. A walk between two lifts, a shuffle in a queue or
        // over to a hut isn't skiing, and neither is what's left of a bus ride around a stop (see the segmenter).
        var runs = 0
        var runTime = 0.0
        val steps = ArrayList<Pair<Double, Double>>()
        lifts += Unseen.lifts(points, segments, alt).size
        for (part in runParts(points, segments, huts)) {
            val g = part.segments
            val drop = g.sumOf { descent(alt, segments[it]) } + part.unseen.sumOf { it.metres }
            if (drop < MIN_RUN_DESCENT) continue
            runs++
            runTime += g.sumOf { segments[it].duration }
            vertical += drop
            downhill += g.sumOf { skiDistance(points, alt, segments[it].startIndex, segments[it].endIndex, steps) }
            for (k in g) top = max(top, topSpeed(points, segments[k].startIndex, segments[k].endIndex))
        }
        total += downhill
        return SkiDayStats(
            downhillDistance = downhill, totalDistance = total, topSpeed = top,
            averageSpeed = typicalSpeed(steps, downhill, runTime),
            maxAltitude = if (hasAlt) alt.max() else null, minAltitude = if (hasAlt) alt.min() else null,
            verticalDescent = vertical, runs = runs, liftRides = lifts,
            skiingTime = skiing, liftTime = lift, breakTime = breaks,
        )
    }

    /** Today's runs, as counted in [compute] (at least 30 m of descent), newest last. */
    fun runs(
        points: List<TrackPoint>,
        segments: List<ActivitySegment>,
        segmenter: ActivitySegmenter = ActivitySegmenter(),
        huts: List<Coordinate> = emptyList(),
    ): List<RunSummary> {
        if (points.size < 2) return emptyList()
        val alt = segmenter.smoothedAltitudes(points)
        val out = mutableListOf<RunSummary>()
        for (g in runParts(points, segments, huts)) {
            val r = summarize(points, segments, alt, g, out.size + 1)
            if (r.vertical >= MIN_RUN_DESCENT) out += r
        }
        return out
    }

    /** [runParts], the skiing segments only (indices into [segments]). */
    fun runGroups(points: List<TrackPoint>, segments: List<ActivitySegment>, huts: List<Coordinate> = emptyList()): List<List<Int>> =
        runParts(points, segments, huts).map { it.segments }.filter { it.isNotEmpty() }

    /**
     * Skiing segments and descents the GPS didn't see ([Unseen]) grouped into runs. A run ends when the skier boards a lift,
     * stops for longer than [LONG_BREAK], or stops for longer than [HUT_BREAK] at one of [huts].
     * Groups with little descent (skating across a flat) are included; [runs] filters them.
     */
    fun runParts(points: List<TrackPoint>, segments: List<ActivitySegment>, huts: List<Coordinate> = emptyList()): List<RunParts> {
        val out = mutableListOf<RunParts>()
        var cur = mutableListOf<Int>()
        var hidden = mutableListOf<Pair<Int, UnseenRide>>()
        fun close() {
            val s = cur.firstOrNull()?.let { segments[it] }
            val e = cur.lastOrNull()?.let { segments[it] }
            val u = hidden.firstOrNull()
            val v = hidden.lastOrNull()
            if (s != null || u != null) out += RunParts(cur, hidden.map { it.second },
                listOfNotNull(s?.startIndex, u?.let { it.first - 1 }).min(), listOfNotNull(e?.endIndex, v?.first).max(),
                listOfNotNull(s?.start, u?.second?.start).min(), listOfNotNull(e?.end, v?.second?.end).max())
            cur = mutableListOf(); hidden = mutableListOf()
        }
        for ((k, s) in segments.withIndex()) {
            when (s.kind) {
                ActivityKind.SKIING -> cur += k
                ActivityKind.LIFT -> close()
                ActivityKind.STOPPED -> {
                    val rides = Unseen.inStop(points, s)
                    if (rides.isNotEmpty()) {
                        // The same rules, ride by ride: a lift ends the run, and so does a long time doing neither.
                        var t = s.start
                        for (r in rides) {
                            if (r.second.up || r.second.start - t > LONG_BREAK) close()
                            if (!r.second.up) hidden += r
                            t = r.second.end
                        }
                        if (s.end - t > LONG_BREAK || (rides.none { it.second.up } && liftInGap(points, s))) close()
                        continue
                    }
                    val at = points[(s.startIndex + s.endIndex) / 2].coordinate
                    if (s.duration > LONG_BREAK || (s.duration > HUT_BREAK && huts.any { it.distanceTo(at) <= HUT_RADIUS }) ||
                        liftInGap(points, s) || travelled(points, s) >= RIDE_DISTANCE
                    ) close()
                }
            }
        }
        close()
        return out
    }

    /**
     * A stop that hides a lift ride: the recording paused (app killed, relaunched) and picked up again higher
     * up. Nothing else about a stop or a gap ends a run, so a descent resumed after a restart stays one run.
     */
    private fun liftInGap(points: List<TrackPoint>, s: ActivitySegment): Boolean {
        val segmenter = ActivitySegmenter()
        for (i in s.startIndex + 1..min(s.endIndex + 1, points.lastIndex)) {
            if (points[i].time - points[i - 1].time > segmenter.config.minStopDuration && segmenter.climbedAcross(points, i)) return true
        }
        return false
    }

    /** A "stop" that went this far (metres) was a ride in a vehicle ([ActivitySegmenter]): it ends the run. */
    const val RIDE_DISTANCE = 500.0

    /**
     * How far the track went while [s] was a stop, over unbroken fixes only: each stretch of fixes no more than
     * 15 s apart counts end to end. Standing still wanders a few metres; a gap (the app killed mid-run, picked up
     * further down) isn't a move, so a run resumed after a restart stays one run.
     */
    private fun travelled(points: List<TrackPoint>, s: ActivitySegment): Double {
        var d = 0.0
        var a = s.startIndex
        for (i in s.startIndex + 1..s.endIndex + 1) {
            if (i > s.endIndex || points[i].time - points[i - 1].time > 15.0) {
                d += points[a].coordinate.distanceTo(points[i - 1].coordinate)
                a = i
            }
        }
        return d
    }

    /** One run from a group of skiing segments; stops between them count as pause, not skiing. */
    internal fun summarize(points: List<TrackPoint>, segments: List<ActivitySegment>, alt: DoubleArray, group: RunParts, number: Int): RunSummary {
        var moving = 0.0
        var dist = 0.0
        var down = 0.0
        var top = 0.0
        val steps = ArrayList<Pair<Double, Double>>()
        for (k in group.segments) {
            val s = segments[k]
            moving += s.duration
            dist += skiDistance(points, alt, s.startIndex, s.endIndex, steps)
            down += descent(alt, s)
            top = max(top, topSpeed(points, s.startIndex, s.endIndex))
        }
        // Only the pressure sensor saw these: metres and time, no distance or speed.
        val seen = moving
        moving += group.unseen.sumOf { it.duration }
        down += group.unseen.sumOf { it.metres }
        return RunSummary(number, group.startIndex, group.endIndex, group.start, moving, dist, down, top,
            pause = max(0.0, group.end - group.start - moving), typicalSpeed = typicalSpeed(steps, dist, seen))
    }

    /** A typical speed needs this many measured steps (about as many seconds of skiing); below, the mean stands in. */
    const val MIN_SPEED_STEPS = 10

    /**
     * The typical moving speed (m/s) over [steps] (speed, seconds) from [skiDistance]: their time-weighted median,
     * so a fall, a slow traverse or a GPS spike doesn't move it the way it moves a mean. With fewer than
     * [MIN_SPEED_STEPS] steps, [distance] over [seconds].
     */
    fun typicalSpeed(steps: List<Pair<Double, Double>>, distance: Double, seconds: Double): Double =
        (if (steps.size >= MIN_SPEED_STEPS) app.pistio.core.Median.weighted(steps) else null)
            ?: if (seconds > 0) distance / seconds else 0.0

    private const val MIN_RUN_DESCENT = 30.0

    private fun descent(alt: DoubleArray, seg: ActivitySegment): Double {
        var d = 0.0
        for (i in seg.startIndex + 1..seg.endIndex) if (alt[i] < alt[i - 1]) d += alt[i - 1] - alt[i]
        return d
    }

    /** Fixes less accurate than this (metres) don't count towards ski distance... */
    const val DISTANCE_ACCURACY = 25.0

    /** ...unless most fixes of the stretch are (a poor GPS day): then only those beyond this one are left out. */
    private const val DISTANCE_ACCURACY_FALLBACK = 50.0

    /** A fix reporting less than this speed (m/s) is standing still: its wander isn't distance. */
    const val STILL_SPEED = 0.8

    /** Moves shorter than this (metres) from the last counted fix are wander; they add up once they go somewhere. */
    const val MIN_STEP = 4.0

    /**
     * Ski distance over [from]..[to], in metres: what Ski Tracks and friends call distance.
     * - fixes less accurate than [DISTANCE_ACCURACY] are skipped (see [DISTANCE_ACCURACY_FALLBACK]);
     * - standing still (both ends of a step below [STILL_SPEED], reported by the GPS) adds nothing;
     * - steps are measured from the last counted fix and only once they reach [MIN_STEP], so wander doesn't add up
     *   while a real move does (at 1 Hz a skier covers 5-20 m a fix, far above it);
     * - with the smoothed drop ([alt]): the length along the slope, not its map projection;
     * - teleports (faster than [MAX_PLAUSIBLE_SPEED]) are skipped, as in [distance].
     */
    fun skiDistance(p: List<TrackPoint>, alt: DoubleArray, from: Int, to: Int): Double = skiDistance(p, alt, from, to, null)

    /** [skiDistance], adding each counted step's speed (m/s) and duration (s) to [steps], for [typicalSpeed]. */
    fun skiDistance(p: List<TrackPoint>, alt: DoubleArray, from: Int, to: Int, steps: MutableList<Pair<Double, Double>>?): Double {
        if (to <= from) return 0.0
        var good = 0
        for (i in from..to) if ((p[i].horizontalAccuracy ?: 0.0) <= DISTANCE_ACCURACY) good++
        val limit = if (good * 2 >= to - from + 1) DISTANCE_ACCURACY else DISTANCE_ACCURACY_FALLBACK
        var d = 0.0
        var anchor = -1
        for (i in from..to) {
            val q = p[i]
            if ((q.horizontalAccuracy ?: 0.0) > limit) continue
            if (anchor < 0) { anchor = i; continue }
            val a = p[anchor]
            val dt = q.time - a.time
            if (dt <= 0) continue
            val h = a.coordinate.distanceTo(q.coordinate)
            val still = (q.speed ?: Double.MAX_VALUE) < STILL_SPEED && (a.speed ?: Double.MAX_VALUE) < STILL_SPEED
            if (still || h / dt > MAX_PLAUSIBLE_SPEED) { anchor = i; continue }
            if (h < MIN_STEP) continue
            val dz = alt[i] - alt[anchor]
            val step = kotlin.math.sqrt(h * h + dz * dz)
            d += step
            steps?.add(step / dt to dt)
            anchor = i
        }
        return d
    }

    /** Distance along the track, skipping teleports between fixes (lift rides, legs on the map). */
    fun distance(p: List<TrackPoint>, from: Int, to: Int): Double {
        var d = 0.0
        for (i in from + 1..to) {
            val step = p[i - 1].coordinate.distanceTo(p[i].coordinate)
            val dt = p[i].time - p[i - 1].time
            if (dt <= 0 || step / dt <= MAX_PLAUSIBLE_SPEED) d += step
        }
        return d
    }

    /**
     * The fixes in [from]..[to] that a skier could have made: a fix is dropped when reaching it from the last
     * kept one needs more than [MAX_PLAUSIBLE_SPEED], or a speed gain above [MAX_ACCELERATION]. After three
     * dropped fixes in a row (or a gap of 10 s) the track is trusted again, so a wrong anchor can't swallow a run.
     */
    fun plausibleFixes(p: List<TrackPoint>, from: Int, to: Int): List<Int> {
        if (to < from) return emptyList()
        val out = mutableListOf(from)
        var lastV: Double? = null
        var dropped = 0
        for (i in from + 1..to) {
            val j = out.last()
            val dt = p[i].time - p[j].time
            if (dt <= 0) continue
            val v = p[j].coordinate.distanceTo(p[i].coordinate) / dt
            val prev = lastV
            val jump = v > MAX_PLAUSIBLE_SPEED || (prev != null && (v - prev) / dt > MAX_ACCELERATION)
            if (jump && dropped < 3 && dt <= 10) {
                dropped++
                continue
            }
            out += i
            lastV = if (jump) null else v
            dropped = 0
        }
        return out
    }

    /**
     * Best speed held for about [SUSTAIN] seconds between [from] and [to], over plausible fixes only (a short burst
     * inside the window doesn't count). A reported
     * (Doppler) speed counts when every fix in the window reports at least that much and none of them jumps.
     */
    fun topSpeed(p: List<TrackPoint>, from: Int, to: Int): Double {
        if (to <= from) return 0.0
        val acc = plausibleFixes(p, from, to)
        if (acc.size < 2) return 0.0
        // Reported speeds, NaN when missing or when they jump faster than a skier can accelerate.
        val rep = DoubleArray(acc.size) { Double.NaN }
        var lastRep = Double.NaN
        var lastT = 0.0
        for ((k, i) in acc.withIndex()) {
            val s = p[i].speed ?: continue
            if (s < 0 || s > MAX_PLAUSIBLE_SPEED) continue
            val dt = p[i].time - lastT
            if (!lastRep.isNaN() && dt > 0 && dt <= 10 && (s - lastRep) / dt > MAX_ACCELERATION) continue
            rep[k] = s
            lastRep = s
            lastT = p[i].time
        }
        // With Doppler speeds on (nearly) every fix, they decide alone. Speeds worked out from positions catch the
        // GPS snapping back after a stretch of poor fixes (accuracy 40 m → 5 m, 60 m "covered" in 2 s): Ski Tracks
        // tracks replayed showed 80-109 km/h tops where the phone's own speed never passed 66.
        val doppler = acc.count { (p[it].speed ?: -1.0) >= 0 } >= acc.size * DOPPLER_SHARE
        var best = 0.0
        var a = 0
        var dist = 0.0
        for (b in 1 until acc.size) {
            dist += p[acc[b - 1]].coordinate.distanceTo(p[acc[b]].coordinate)
            while (a < b - 1 && p[acc[b]].time - p[acc[a + 1]].time >= SUSTAIN) {
                dist -= p[acc[a]].coordinate.distanceTo(p[acc[a + 1]].coordinate)
                a++
            }
            val dt = p[acc[b]].time - p[acc[a]].time
            if (dt < SUSTAIN - 0.5) continue
            if (doppler) {
                var held = Double.MAX_VALUE
                for (k in a..b) held = if (rep[k].isNaN()) Double.NaN else min(held, rep[k])
                if (!held.isNaN()) best = max(best, held)
                continue
            }
            var v = dist / dt
            // Held, not a burst: every step in the window is close to the window's speed.
            var steady = true
            for (k in a + 1..b) {
                val st = p[acc[k]].time - p[acc[k - 1]].time
                if (st > 0 && p[acc[k - 1]].coordinate.distanceTo(p[acc[k]].coordinate) / st < v * HOLD) { steady = false; break }
            }
            if (!steady) v = 0.0
            var held = Double.MAX_VALUE
            for (k in a..b) held = if (rep[k].isNaN()) Double.NaN else min(held, rep[k])
            if (!held.isNaN()) v = max(v, held)
            if (v <= MAX_PLAUSIBLE_SPEED) best = max(best, v)
        }
        return best
    }
}
