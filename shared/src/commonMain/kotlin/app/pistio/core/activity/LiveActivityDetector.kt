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
 * - shuffling forward slowly on the level (a lift queue) is a stop, not skiing;
 * - sparse fixes (a cabin, the phone in a pocket: one fix a minute) that still move are judged fix to fix, so a
 *   ride doesn't stay "Starting…" or turn into a stop between fixes;
 * - too little recent data (a fresh start, or the first seconds after the app was relaunched) keeps the
 *   [previous] state; without one, a recent fix that hasn't moved is a stop, else it says nothing
 *   (null: "Starting…") rather than guessing "Skiing";
 * - a day restored after a relaunch whose last fix is minutes old, with nothing since: a stop, but only assumed
 *   ([Verdict.assumed]): the day already has fixes, so never "Starting…", yet the first real state shows at once.
 *
 * [verdict] also says whether a change is decisive (boarding a lift on a clear climb, getting off at its top):
 * the apps show those at once and hold the others for a while (see [LiveStateHold]).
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
        /** Slower than this (m/s) and not going down: shuffling in a queue, not skiing. */
        val shuffleSpeed: Double = 1.8,
        /** Going down at least this fast (m/s) is skiing, however slowly. */
        val skiDrop: Double = -0.25,
        /** A climb of this much (m) is boarding a lift for sure, not GPS altitude noise in a queue. */
        val boardingGain: Double = 15.0,
        /** Within this (m) of a lift's top station, the end of a ride is getting off. */
        val topRadius: Double = 120.0,
        /** Sparse fixes: two fixes up to this far apart (s) that moved can still be compared. */
        val sparseGap: Double = 180.0,
        /** Sparse fixes keep their verdict through silence for this many times the gap between them. */
        val sparseHold: Double = 1.5,
        /** Without a state to go on, a fix this recent (s) that hasn't been followed by another is standing still. */
        val freshFix: Double = 120.0,
        /** A queue shuffles: fixes within this (m) of the last one count as the same spot when there are few of them. */
        val queueRadius: Double = 30.0,
        /** Within this (m) of a lift's bottom station, coming to a stop is joining its queue. */
        val bottomRadius: Double = 100.0,
    )

    private val default = Config()

    /**
     * The live state and whether its change is decisive (see [verdict]). [assumed]: a stop guessed for a restored
     * day with no recent fix, shown instead of "Starting…" but not remembered as the detector's `previous`, and any
     * real state replaces it at once (see [LiveStateHold]).
     */
    data class Verdict(val state: ActivityKind?, val decisive: Boolean = false, val assumed: Boolean = false)

    /** The live state, or null while there isn't enough data to tell. [now] (epoch s) defaults to the last fix. */
    fun classify(
        points: List<TrackPoint>,
        segments: List<ActivitySegment>,
        map: ResortMap?,
        previous: ActivityKind?,
        now: Double? = null,
        config: Config = default,
    ): ActivityKind? = verdict(points, segments, map, previous, now, config).state

    /**
     * [classify], plus whether a change from [previous] is decisive: boarding a lift on a clear climb
     * ([Config.boardingGain]), getting off at a lift's top station, joining a lift's queue, or a stop after standing still on a lift for
     * [Config.liftStopHold] (that waited already). Everything else may be a blip and is worth holding.
     */
    fun verdict(
        points: List<TrackPoint>,
        segments: List<ActivitySegment>,
        map: ResortMap?,
        previous: ActivityKind?,
        now: Double? = null,
        config: Config = default,
    ): Verdict {
        if (points.isEmpty()) return Verdict(previous)
        val end = maxOf(now ?: points.last().time, points.last().time)
        val last = points.last()
        val sparse = sparse(points, map, previous, config)
        // Nothing heard for a while: the skier hasn't moved, unless the fixes were sparse and still moving (a cabin).
        if (end - last.time >= config.silentAfter) {
            if (sparse != null && end - last.time <= sparse.second * config.sparseHold) return decide(sparse.first, previous, points, map, config)
            return when {
                previous != null -> decide(still(points, map, previous, end, config), previous, points, map, config)
                // Without a state to go on (a fresh relaunch): a recent fix that wasn't followed says they stand still.
                end - last.time <= config.freshFix -> Verdict(ActivityKind.STOPPED)
                // A restored day whose last fix is minutes old, nothing since (the phone stood still, or the app was
                // dead for a while): a day with fixes is never "Starting…". Assumed: the first real state shows at once.
                else -> Verdict(ActivityKind.STOPPED, assumed = true)
            }
        }
        val tail = recent(points, config)
        if (tail.size < config.minFixes || tail.last().time - tail.first().time < config.minSpan) {
            if (sparse != null) return decide(sparse.first, previous, points, map, config)
            // A few fixes, all on the same spot for a while (a queue: the phone only reports when it moves): standing.
            if (previous != null && end - stillSince(points, config, config.queueRadius) >= config.minSpan)
                return decide(still(points, map, previous, end, config), previous, points, map, config)
            if (previous != null) return Verdict(previous)
            // A fresh start with a few fixes: shuffling or standing (a queue) is a stop already; moving waits.
            val speed = median(tail.indices.map { speedAt(tail, it) })
            return Verdict(if (tail.size >= 2 && speed < config.stopSpeed) ActivityKind.STOPPED else null)
        }
        val rate = climbRate(tail)
        val speed = median(tail.indices.map { speedAt(tail, it) })
        val onLiftLine = map?.nearestWay(last.coordinate, config.lineDistance)?.isLift == true
        val gain = if (rate != null) rate * (last.time - tail.first().time) else 0.0

        if (speed < config.stopSpeed) return decide(still(points, map, previous, end, config), previous, points, map, config)
        // Moving, but the day's segments call it a stop: a ride in a bus or car (see ActivitySegmenter). Not skiing.
        val lastSeg = segments.lastOrNull()
        if (lastSeg != null && lastSeg.kind == ActivityKind.STOPPED && lastSeg.endIndex == points.lastIndex &&
            lastSeg.start <= tail.first().time
        ) return Verdict(ActivityKind.STOPPED)
        if (rate == null) {
            // Moving, but no altitudes: the map or the day's segments are all there is.
            return Verdict(when {
                onLiftLine -> ActivityKind.LIFT
                else -> segments.lastOrNull()?.kind?.takeIf { it != ActivityKind.STOPPED } ?: previous
            })
        }
        // Boarding takes a lift's pace (2 m/s and up) or a clear climb: a queue shuffling at 1 m/s gains metres of
        // GPS altitude noise, and right by the lift's line.
        val boarding = previous == ActivityKind.LIFT || speed >= config.shuffleSpeed || gain >= config.boardingGain
        val state = when {
            rate >= config.liftClimbRate && gain >= config.minLiftGain && boarding -> ActivityKind.LIFT
            onLiftLine && rate >= config.lineClimbRate && boarding -> ActivityKind.LIFT
            previous == ActivityKind.LIFT && rate > config.liftDrop && (onLiftLine || map == null) -> ActivityKind.LIFT
            // Shuffling forward on the level (a lift queue): a stop. A lift that slows keeps the lift (see still).
            speed < config.shuffleSpeed && rate > config.skiDrop -> still(points, map, previous, end, config)
            else -> ActivityKind.SKIING
        }
        if (state == ActivityKind.LIFT && previous != ActivityKind.LIFT && rate >= config.liftClimbRate && gain >= config.boardingGain)
            return Verdict(state, decisive = true)
        return decide(state, previous, points, map, config)
    }

    /**
     * A change off a lift is decisive at its top station, and so is a stop after one (it already waited
     * [Config.liftStopHold], see [still]); so is stopping after skiing next to a lift's bottom station (its queue).
     * Any other change is decisive only where [verdict] says.
     */
    private fun decide(state: ActivityKind, previous: ActivityKind?, points: List<TrackPoint>, map: ResortMap?, config: Config): Verdict {
        // Skiing up to a lift and stopping: its queue, at once (not "Skiing" for another minute in the queue).
        if (previous == ActivityKind.SKIING && state == ActivityKind.STOPPED && map != null) {
            val at = points.last().coordinate
            val queue = map.ways.values.any { it.isLift && it.geometry.size >= 2 && it.geometry.first().distanceTo(at) <= config.bottomRadius }
            return Verdict(state, decisive = queue)
        }
        if (previous != ActivityKind.LIFT || state == ActivityKind.LIFT) return Verdict(state)
        if (state == ActivityKind.STOPPED || map == null) return Verdict(state, decisive = state == ActivityKind.STOPPED)
        val at = points.last().coordinate
        val top = map.ways.values.any { it.isLift && it.geometry.size >= 2 && it.geometry.last().distanceTo(at) <= config.topRadius }
        return Verdict(state, decisive = top)
    }

    /**
     * Sparse fixes that still move (a cabin, the phone in a pocket): the last two fixes are more than
     * [Config.maxGap] apart but moved faster than [Config.stopSpeed] between them (a phone that only stood still
     * sends a fix every few metres, so after a gap the next one is close by). Judged from their climb: the state
     * and the gap, or null when the fixes aren't sparse.
     */
    private fun sparse(points: List<TrackPoint>, map: ResortMap?, previous: ActivityKind?, config: Config): Pair<ActivityKind, Double>? {
        if (points.size < 2) return null
        val b = points.last()
        val a = points[points.size - 2]
        val dt = b.time - a.time
        if (dt <= config.maxGap || dt > config.sparseGap) return null
        if (a.coordinate.distanceTo(b.coordinate) / dt < config.stopSpeed) return null
        val climb = if (a.altitude != null && b.altitude != null) (b.altitude - a.altitude) / dt else null
        val onLiftLine = map?.nearestWay(b.coordinate, config.lineDistance)?.isLift == true
        val state = when {
            climb == null -> if (onLiftLine) ActivityKind.LIFT else previous ?: ActivityKind.SKIING
            climb >= config.liftClimbRate && climb * dt >= config.minLiftGain -> ActivityKind.LIFT
            onLiftLine && climb >= config.lineClimbRate -> ActivityKind.LIFT
            previous == ActivityKind.LIFT && climb > config.liftDrop -> ActivityKind.LIFT
            climb <= config.skiDrop -> ActivityKind.SKIING
            else -> previous ?: if (onLiftLine) ActivityKind.LIFT else ActivityKind.SKIING
        }
        return state to dt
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
    internal fun stillSince(points: List<TrackPoint>, config: Config = default, radius: Double = config.stillRadius): Double {
        val here = points.last().coordinate
        var k = points.size - 1
        while (k > 0 && points[k - 1].coordinate.distanceTo(here) <= radius) k--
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
