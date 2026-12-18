package app.pistio.core.routing

import app.pistio.core.Coordinate
import app.pistio.core.TrackPoint
import app.pistio.core.map.MapWay
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Where the skier is on the route after a fix: what's behind them is gone, what's left is [remaining]. */
data class RouteTrack(
    val state: RouteProgress.State,
    /** Time to plan again from here: off the route for long enough, or riding a lift that isn't on it. Fires once per detour. */
    val needsReroute: Boolean,
    /** "off_route" or "wrong_lift" when [needsReroute]; for the logs. */
    val reason: String?,
    /** With "wrong_lift": the lift being boarded, so the new way starts at its top ([Router.routeFromLift]). */
    val liftId: String?,
    /** Metres along the original route. */
    val along: Double,
    /** Index into the original [Route.steps] of the step being skied or ridden now. */
    val stepIndex: Int,
    /** The route from the skier's position on: geometry starts here, passed steps are dropped, the current one is cut. */
    val remaining: Route,
    /** Seconds still to go: what's left of this step, lift waits already queued for taken off, plus the steps after it. */
    val remainingSeconds: Double,
    /** Metres from the route at this fix. */
    val offBy: Double,
)

/**
 * Follows a skier along a route, Waze-style. Feed it every GPS fix; it says how far along they are, what's left
 * (to draw and to list) and whether to plan again. Pure: no clocks, no platform, so phones and tests share it.
 *
 * Wrong turns are told from GPS noise by distance *and* time: more than [OFF_ROUTE_METRES] off for at least
 * [OFF_ROUTE_SECONDS] and [OFF_ROUTE_FIXES] fixes; riding a lift that isn't on the route is quicker to call
 * ([WRONG_LIFT_SECONDS]). Fixes worse than [POOR_FIX_METRES] accuracy neither count nor clear. Once it has asked
 * for a reroute it needs a whole new detour before asking again, so it never asks on every fix.
 */
class RouteTracker(val route: Route, private val otherLifts: List<MapWay> = emptyList()) {
    companion object {
        /** Off by more than this (m) counts as off the route. GPS on a slope is good to ~15 m; pistes are wide. */
        const val OFF_ROUTE_METRES = 50.0
        /** ...for at least this long (s)... */
        const val OFF_ROUTE_SECONDS = 10.0
        /** ...and this many fixes in a row. */
        const val OFF_ROUTE_FIXES = 3
        /** Within this (m) of a lift line that isn't on the route, and [WRONG_LIFT_OFF_METRES] off it: on the wrong lift. */
        const val WRONG_LIFT_METRES = 20.0
        const val WRONG_LIFT_OFF_METRES = 30.0
        /** A wrong lift is clear sooner (s), with [WRONG_LIFT_FIXES] fixes. */
        const val WRONG_LIFT_SECONDS = 5.0
        const val WRONG_LIFT_FIXES = 2
        /** Never been on the route yet (it starts at the nearest piste, a walk away): give it this long (s) before replanning. */
        const val NOT_JOINED_SECONDS = 45.0
        const val ARRIVED_METRES = 40.0
        /** Fixes less accurate than this (m) are ignored for off-route decisions. */
        const val POOR_FIX_METRES = 50.0
        /** This close (m) to a lift's bottom station counts as queueing for it. */
        const val AT_LIFT_METRES = 40.0
        /** Ridden this far (m) into a lift: boarded, the wait is over. */
        const val BOARDED_METRES = 30.0
        /**
         * Within this (m) of the bottom station of the route's next lift (or, before joining, of the route's start)
         * counts as on the route: the queue, the ski rack, the boarding gates. Lift lines are drawn from the station
         * node, often a hundred metres from where people stand; without this, waiting for the chair replans forever.
         */
        const val NEAR_LIFT_METRES = 150.0
        /** Projections within this (m) of the best are equal: take the earliest, so loops and switchbacks don't skip ahead. */
        private const val TIE = 15.0

        /** A tracker that also knows the area's other lifts, to notice the skier boarding one. */
        fun create(route: Route, map: ResortMap?): RouteTracker {
            val onRoute = route.steps.map { it.wayId }.toSet()
            val lifts = map?.ways?.values?.filter { it.type == WayType.LIFT && it.id !in onRoute && it.geometry.size >= 2 }.orEmpty()
            return RouteTracker(route, lifts)
        }
    }

    private val g = route.geometry
    private val cum: DoubleArray = DoubleArray(g.size).also { for (i in 1 until g.size) it[i] = it[i - 1] + g[i - 1].distanceTo(g[i]) }
    private val total = cum.lastOrNull() ?: 0.0

    /** Index of the end point of the segment the skier is on. */
    private var seg = 1
    private var along = 0.0
    private var position: Coordinate? = g.firstOrNull()
    /** When the skier was last placed on the route. */
    private var lastTime: Double? = null
    private var joined = false
    private var offCount = 0
    private var offSince: Double? = null
    private var arrived = false
    /** Lift step index → when the skier got to its bottom station. */
    private val queueSince = HashMap<Int, Double>()

    /** The last answer, for whoever asks between fixes. */
    var last: RouteTrack = snapshot(false, null, 0.0, null)
        private set

    /**
     * [riding]: the lift the live state says the skier is on ([Router.liftBeingRidden]). While on a lift there is no
     * off-route detection: the planned lift is on the route, and any other one is dealt with at its top.
     */
    fun update(fix: TrackPoint, riding: String? = null): RouteTrack {
        if (arrived) return last
        val p = fix.coordinate
        // Time since the skier was last placed on the route: how far along they could have got since.
        val dt = lastTime?.let { max(0.0, fix.time - it) }
        val poor = (fix.horizontalAccuracy ?: 0.0) > POOR_FIX_METRES
        val (i, projected, d) = project(p, dt)

        if (!poor && d <= OFF_ROUTE_METRES) {
            joined = true
            if (i >= seg || projected >= along) seg = max(seg, i)
            if (projected > along) along = projected
            position = p
            lastTime = fix.time
        }

        val dest = g.lastOrNull()
        if (dest != null && (p.distanceTo(dest) < ARRIVED_METRES || (joined && d <= OFF_ROUTE_METRES && total - along < ARRIVED_METRES))) {
            arrived = true
            along = total
            seg = max(1, g.size - 1)
            position = dest
            last = snapshot(false, null, d, fix.time)
            return last
        }

        var reroute = false
        var reason: String? = null
        var liftId: String? = null
        if (riding != null) {
            offCount = 0; offSince = null
        } else if (!poor) {
            val waiting = nearBoarding(p)
            val wrong = if (d > WRONG_LIFT_OFF_METRES) otherLifts.firstOrNull { app.pistio.core.Geo.distanceToPath(p, it.geometry) <= WRONG_LIFT_METRES } else null
            // Standing among the stations, next to another lift's bottom, isn't riding it; riding it soon leaves the area.
            val wrongLift = wrong != null && !(waiting && wrong.geometry.first().distanceTo(p) <= NEAR_LIFT_METRES)
            if ((d > OFF_ROUTE_METRES && !waiting) || wrongLift) {
                offCount++
                if (offSince == null) offSince = fix.time
                val (fixes, seconds) = when {
                    wrongLift -> WRONG_LIFT_FIXES to WRONG_LIFT_SECONDS
                    !joined -> OFF_ROUTE_FIXES to NOT_JOINED_SECONDS
                    else -> OFF_ROUTE_FIXES to OFF_ROUTE_SECONDS
                }
                if (offCount >= fixes && fix.time - offSince!! >= seconds) {
                    reroute = true
                    reason = if (wrongLift) "wrong_lift" else "off_route"
                    liftId = wrong?.id
                    // One request per detour: the next needs a full detour of its own.
                    offCount = 0; offSince = null
                }
            } else {
                offCount = 0; offSince = null
            }
        }
        last = snapshot(reroute, reason, d, fix.time, liftId)
        return last
    }

    /** After a reroute that gave the same way back: start counting a detour afresh. */
    fun resetOffRoute() {
        offCount = 0; offSince = null
    }

    /**
     * Near where the skier is meant to be next: the bottom station of the next lift on the route not yet boarded,
     * or (before joining) the route's start. See [NEAR_LIFT_METRES].
     */
    private fun nearBoarding(p: Coordinate): Boolean {
        if (!joined && g.isNotEmpty() && p.distanceTo(g.first()) <= NEAR_LIFT_METRES) return true
        val steps = route.steps
        var k = currentStep()
        while (k < steps.size) {
            val s = steps[k]
            if (s.type == WayType.LIFT && !s.riding) {
                val boarded = along - cum.getOrElse(s.startIndex) { 0.0 } >= BOARDED_METRES
                if (!boarded) return g.getOrNull(s.startIndex)?.let { p.distanceTo(it) <= NEAR_LIFT_METRES } == true
            }
            k++
        }
        return false
    }

    private fun snapshot(reroute: Boolean, reason: String?, offBy: Double, now: Double?, liftId: String? = null): RouteTrack {
        val stepIndex = currentStep()
        val remaining = remaining(stepIndex, now)
        val state = when {
            arrived -> RouteProgress.State.ARRIVED
            reroute -> RouteProgress.State.OFF_ROUTE
            else -> RouteProgress.State.ON_ROUTE
        }
        return RouteTrack(state, reroute, reason, liftId, along, stepIndex, remaining, remaining.duration, offBy)
    }

    private fun currentStep(): Int {
        val k = route.steps.indexOfFirst { it.endIndex >= seg }
        return if (k < 0) max(0, route.steps.lastIndex) else k
    }

    /** The route from [position] on. */
    private fun remaining(stepIndex: Int, now: Double?): Route {
        if (g.size < 2 || route.steps.isEmpty()) return route
        if (arrived) {
            val end = g.last()
            return route.copy(steps = emptyList(), duration = 0.0, distance = 0.0, geometry = listOf(end, end))
        }
        val here = pointAt(along)
        val shift = seg - 1 // old index k (k >= seg) is new index k - shift; the new index 0 is [here]
        val geometry = ArrayList<Coordinate>(g.size - shift + 1).apply { add(here); addAll(g.subList(seg, g.size)) }
        val steps = ArrayList<RouteStep>()
        for (k in stepIndex until route.steps.size) {
            val s = route.steps[k]
            val start = max(0, s.startIndex - shift)
            val end = max(start, s.endIndex - shift)
            if (k == stepIndex) {
                val stepStart = cum.getOrElse(s.startIndex) { 0.0 }
                val stepEnd = cum.getOrElse(s.endIndex) { total }
                val len = stepEnd - stepStart
                val done = (along - stepStart).coerceIn(0.0, max(0.0, len))
                val left = if (len > 0) (len - done) / len else 1.0
                val duration = if (s.type == WayType.LIFT) {
                    val ride = max(0.0, s.duration - s.wait)
                    val waitLeft = if (done >= BOARDED_METRES) 0.0 else waitLeft(k, s, now)
                    waitLeft + ride * left
                } else s.duration * left
                steps += s.copy(distance = s.distance * left, duration = duration, startIndex = 0, endIndex = max(1, end))
            } else {
                val duration = if (s.type == WayType.LIFT && s.wait > 0) s.duration - s.wait + waitLeft(k, s, now) else s.duration
                steps += s.copy(duration = duration, startIndex = start, endIndex = end)
            }
        }
        return route.copy(steps = steps, duration = steps.sumOf { it.duration }, distance = steps.sumOf { it.distance }, geometry = geometry)
    }

    /** Lift [k]'s wait, less the time already spent at its bottom station. */
    private fun waitLeft(k: Int, s: RouteStep, now: Double?): Double {
        if (s.wait <= 0) return 0.0
        val bottom = g.getOrNull(s.startIndex) ?: return s.wait
        val p = position ?: return s.wait
        if (now == null) return s.wait
        if (p.distanceTo(bottom) <= AT_LIFT_METRES) queueSince.getOrPut(k) { now } else if (k !in queueSince) return s.wait
        val since = queueSince[k] ?: return s.wait
        return max(0.0, s.wait - (now - since))
    }

    private fun pointAt(d: Double): Coordinate {
        val i = seg.coerceIn(1, g.lastIndex)
        val a = g[i - 1]; val b = g[i]
        val len = cum[i] - cum[i - 1]
        val t = if (len > 0) ((d - cum[i - 1]) / len).coerceIn(0.0, 1.0) else 1.0
        return Coordinate(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t)
    }

    /**
     * The skier's place on the route: the earliest segment (from the current one on, within reach of how far they could
     * have gone since the last fix) that is about as close as the closest. Returns (segment end index, metres along, metres off).
     */
    private fun project(p: Coordinate, dt: Double?): Triple<Int, Double, Double> {
        if (g.size < 2) return Triple(1, 0.0, g.firstOrNull()?.distanceTo(p) ?: Double.POSITIVE_INFINITY)
        val reach = if (dt == null) Double.POSITIVE_INFINITY else 200.0 + 60.0 * dt
        val from = max(1, seg - 1)
        val ds = ArrayList<Triple<Int, Double, Double>>() // (i, t, d)
        var best = Double.POSITIVE_INFINITY
        for (i in from until g.size) {
            if (cum[i - 1] > along + reach) break
            val (t, d) = onSegment(p, g[i - 1], g[i])
            ds += Triple(i, t, d)
            best = min(best, d)
        }
        var j = ds.indexOfFirst { it.third <= best + TIE }
        // From there, slide on while the next segments get closer still (a bend drawn in short pieces).
        while (j + 1 < ds.size && ds[j + 1].third <= ds[j].third + 0.5) j++
        val (i, t, d) = ds[j]
        return Triple(i, cum[i - 1] + (cum[i] - cum[i - 1]) * t, d)
    }

    /** Where [p] falls on segment a→b (0..1) and how far from it (m), in a local flat projection. */
    private fun onSegment(p: Coordinate, a: Coordinate, b: Coordinate): Pair<Double, Double> {
        val k = cos(p.latitude * kotlin.math.PI / 180) * 111_320.0
        val ax = (a.longitude - p.longitude) * k
        val ay = (a.latitude - p.latitude) * 110_540
        val bx = (b.longitude - p.longitude) * k
        val by = (b.latitude - p.latitude) * 110_540
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 > 0) min(1.0, max(0.0, -(ax * dx + ay * dy) / len2)) else 0.0
        val x = ax + t * dx
        val y = ay + t * dy
        return t to sqrt(x * x + y * y)
    }
}
