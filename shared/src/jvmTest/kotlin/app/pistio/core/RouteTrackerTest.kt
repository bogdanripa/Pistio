package app.pistio.core

import app.pistio.core.map.OsmImporter
import app.pistio.core.map.WayType
import app.pistio.core.routing.Itinerary
import app.pistio.core.routing.Route
import app.pistio.core.routing.RouteTrack
import app.pistio.core.routing.RouteTracker
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Following a route on the real Madonna di Campiglio map (resources/campiglio-osm.json, © OpenStreetMap
 * contributors, ODbL): what's passed drops off, the line starts where you are, detours replan once, jitter never.
 */
class RouteTrackerTest {
    private val map = OsmImporter.build("madonna-di-campiglio", "Campiglio",
        RouteTrackerTest::class.java.getResource("/campiglio-osm.json")!!.readText())
    private val router = Router(map)
    private val cond = RoutingConditions(1_700_000_000.0)
    private val profile = SkierProfile.INTERMEDIATE
    private fun lift(ref: String) = map.catalog.first { it.isLift && it.ref == ref }

    /**
     * Top of chairlift 3 Spolverino to the bottom of chairlift 34: blue 7, red 12, chairlift 5 Vigo, red 12 and 10,
     * chairlift 35 Genziana Express, red 45 and 48, blue 49: a dozen steps, two lifts with queues.
     */
    private val route: Route = assertNotNull(router.route(lift("3").geometry.last(), map.nearestNode(lift("34").geometry.first())!!, profile, cond))

    /** Points every [step] metres along [line]. */
    private fun walk(line: List<Coordinate>, step: Double = 10.0): List<Coordinate> {
        val out = mutableListOf(line.first())
        var carry = 0.0
        for (i in 1 until line.size) {
            val a = line[i - 1]; val b = line[i]
            val len = a.distanceTo(b)
            var d = step - carry
            while (d <= len) {
                val t = d / len
                out += Coordinate(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t)
                d += step
            }
            carry = len - (d - step)
        }
        if (out.last() != line.last()) out += line.last()
        return out
    }

    /** [c] moved [metres] towards [bearing] degrees. */
    private fun offset(c: Coordinate, metres: Double, bearing: Double): Coordinate {
        val r = bearing * PI / 180
        return Coordinate(c.latitude + metres * cos(r) / 110_540, c.longitude + metres * sin(r) / (111_320 * cos(c.latitude * PI / 180)))
    }

    private fun fix(t: Double, c: Coordinate, acc: Double = 8.0) = TrackPoint(t, c, horizontalAccuracy = acc)

    @Test
    fun passedStepsDropOffAndTheLineStartsWhereYouAre() {
        assertTrue(route.steps.size >= 8 && route.steps.count { it.type == WayType.LIFT } >= 2, route.summary)
        val tracker = RouteTracker.create(route, map)
        val points = walk(route.geometry)
        val legsAtStart = Itinerary.legs(route, map.ways).size
        var t = 0.0
        var lastSteps = route.steps.size
        var lastSeconds = route.duration + 1
        var sawFewerLegs = false
        for ((k, p) in points.withIndex()) {
            val s = tracker.update(fix(t, p))
            t += 1.0
            assertFalse(s.needsReroute, "rerouted on the route at fix $k")
            if (s.state == app.pistio.core.routing.RouteProgress.State.ARRIVED) break
            // The line starts at the skier, not at the start of the route.
            assertTrue(s.remaining.geometry.first().distanceTo(p) < 5, "starts ${s.remaining.geometry.first().distanceTo(p)} m away at fix $k")
            // Steps only ever drop off, and time only goes down while moving.
            assertTrue(s.remaining.steps.size <= lastSteps)
            assertTrue(s.remainingSeconds <= lastSeconds + 1, "${s.remainingSeconds} > $lastSeconds at fix $k")
            lastSteps = s.remaining.steps.size
            lastSeconds = s.remainingSeconds
            assertEquals(route.steps[s.stepIndex].wayId, s.remaining.steps.first().wayId)
            if (Itinerary.legs(s.remaining, map.ways).size < legsAtStart) sawFewerLegs = true
            // Halfway: the first half of the steps are gone, and what's left is about half the length.
            if (k == points.size / 2) {
                assertTrue(s.remaining.steps.size < route.steps.size, "${s.remaining.steps.size} of ${route.steps.size}")
                val left = Geo.pathLength(s.remaining.geometry)
                assertEquals(Geo.pathLength(route.geometry) / 2, left, Geo.pathLength(route.geometry) * 0.05)
                assertEquals(s.remaining.distance, left, 25.0)
            }
        }
        assertTrue(sawFewerLegs, "the itinerary never got shorter")
        assertEquals(app.pistio.core.routing.RouteProgress.State.ARRIVED, tracker.last.state)
        assertEquals(0.0, tracker.last.remainingSeconds)
    }

    @Test
    fun gpsJitterNearTheRouteNeverReroutes() {
        val tracker = RouteTracker.create(route, map)
        val rnd = Random(7)
        var t = 0.0
        for ((k, p) in walk(route.geometry).withIndex()) {
            // Typical slope GPS: up to 30 m either side; every so often a 70 m spike, a fix or two at a time;
            // and a stretch of poor fixes (±80 m, accuracy 100 m) under the trees.
            val metres = when {
                k % 37 == 0 || k % 37 == 1 -> 70.0
                k in 200..230 -> 80.0
                else -> rnd.nextDouble(0.0, 30.0)
            }
            val acc = if (k in 200..230) 100.0 else 10.0
            val s = tracker.update(fix(t, offset(p, metres, rnd.nextDouble(0.0, 360.0)), acc))
            t += 1.0
            assertFalse(s.needsReroute, "rerouted by jitter at fix $k (${s.offBy} m off)")
        }
    }

    @Test
    fun aDetourOntoAnotherPisteThenTheWrongLiftReplansOnceEachFromWhereYouAre() {
        // Somewhere along the route, a piste the route doesn't take branches off: take it instead.
        val onRoute = route.steps.map { it.wayId }.toSet()
        val geoNodes = route.steps.map { it.startNode }.filter { it >= 0 }
        val branch = geoNodes.firstNotNullOfOrNull { n ->
            map.edges.firstOrNull { e ->
                e.from == n && e.wayId !in onRoute && map.ways[e.wayId]?.type == WayType.PISTE &&
                    map.ways[e.wayId]!!.geometry.size >= 2 && Geo.pathLength(map.ways[e.wayId]!!.geometry) > 400
            }?.let { n to it }
        }
        val (junction, edge) = assertNotNull(branch, "no piste branching off ${route.summary}")
        val way = map.ways.getValue(edge.wayId)
        // From the junction down the other piste.
        val startAt = way.geometry.indices.minBy { way.geometry[it].distanceTo(map.nodes[junction]) }
        val detour = walk(way.geometry.subList(startAt, way.geometry.size))

        var tracker = RouteTracker.create(route, map)
        var current = route
        var t = 0.0
        var reroutes = 0
        val rerouteAt = mutableListOf<Coordinate>()
        fun feed(p: Coordinate): RouteTrack {
            val s = tracker.update(fix(t, p))
            t += 1.0
            if (s.needsReroute) {
                reroutes++
                rerouteAt += p
                val boarding = s.liftId?.let { map.ways[it] }
                current = assertNotNull(router.route(p, boarding, current.destinationNode, profile, cond), "no way on from $p")
                if (boarding != null) assertTrue(current.steps.first().riding && current.steps.first().wayId == boarding.id, current.summary)
                tracker = RouteTracker.create(current, map)
                // The new route starts here: its first fix puts the line at the skier and it's on it.
                val first = tracker.update(fix(t, p))
                assertFalse(first.needsReroute)
                assertTrue(first.offBy < RouteTracker.OFF_ROUTE_METRES, "new route ${first.offBy} m away")
                assertTrue(first.remaining.geometry.first().distanceTo(p) < 5)
            }
            return s
        }
        // Ski the route to the junction...
        val toJunction = walk(route.geometry).takeWhile { it.distanceTo(map.nodes[junction]) > 10 }
        toJunction.forEach { feed(it) }
        assertEquals(0, reroutes)
        // ...then down the other piste: one reroute, within seconds of leaving, not one per fix.
        var firstOffAt: Double? = null
        for (p in detour) {
            val s = feed(p)
            if (firstOffAt == null && s.offBy > RouteTracker.OFF_ROUTE_METRES) firstOffAt = t
            if (reroutes == 1 && firstOffAt != null) break
        }
        assertEquals(1, reroutes, "detour down ${way.displayName}")
        assertTrue(t - firstOffAt!! <= RouteTracker.OFF_ROUTE_SECONDS + 3, "took ${t - firstOffAt!!} s")
        // Keep going down the new route a while: no more reroutes.
        walk(current.geometry).take(60).forEach { feed(it) }
        assertEquals(1, reroutes)

        // Now board a lift the new route doesn't take and ride it up.
        val here = tracker.last.remaining.geometry.first()
        val newOnRoute = current.steps.map { it.wayId }.toSet()
        val wrong = map.ways.values.filter { it.isLift && it.id !in newOnRoute && it.geometry.size >= 2 }
            .minBy { it.geometry.first().distanceTo(here) }
        // Walk over to its bottom station (teleport-free: fixes every 10 m, slowly), then ride.
        val ride = walk(wrong.geometry, 5.0)
        val before = reroutes
        var boardedAt: Double? = null
        for ((k, p) in ride.withIndex()) {
            if (k == 0) boardedAt = t
            feed(p)
            if (reroutes > before) break
        }
        assertEquals(before + 1, reroutes, "riding ${wrong.displayName} didn't replan")
        assertTrue(t - boardedAt!! < 60, "noticed after ${t - boardedAt!!} s")
        // Riding on up the lift on the new route (which now takes this lift or starts from its top): quiet.
        ride.drop(ride.indexOfFirst { it == rerouteAt.last() }).forEach { feed(it) }
        assertEquals(before + 1, reroutes, "rerouted again while riding ${wrong.displayName}: ${current.summary}")
    }

    @Test
    fun liftQueueTimeComesOffTheWaitWhileYouStandThere() {
        val k = route.steps.indexOfFirst { it.type == WayType.LIFT && it.wait > 60 }
        if (k < 0) return // no lift with a wait on this route
        val step = route.steps[k]
        val bottom = route.geometry[step.startIndex]
        val tracker = RouteTracker.create(route, map)
        // Ski to the lift.
        var t = 0.0
        walk(route.geometry.subList(0, step.startIndex + 1)).forEach { tracker.update(fix(t, it)); t += 1 }
        val atLift = tracker.update(fix(t, bottom)).remainingSeconds
        // Stand in the queue for half the expected wait.
        t += step.wait / 2
        val later = tracker.update(fix(t, offset(bottom, 5.0, 90.0))).remainingSeconds
        assertEquals(atLift - step.wait / 2, later, 5.0)
        // Longer than expected: the wait can't go below nothing, the ride is still to come.
        t += step.wait * 2
        val stuck = tracker.update(fix(t, bottom)).remainingSeconds
        assertTrue(stuck >= step.duration - step.wait - 1, "$stuck s left")
    }
}

/** "If I'm on a chair and I ask you to go somewhere, you should know that I'm on a chair." */
class OnTheChairTest {
    private val map = OsmImporter.build("madonna-di-campiglio", "Campiglio",
        OnTheChairTest::class.java.getResource("/campiglio-osm.json")!!.readText())
    private val router = Router(map)
    private val cond = RoutingConditions(1_700_000_000.0)
    private val profile = SkierProfile.INTERMEDIATE
    private fun lift(ref: String) = map.catalog.first { it.isLift && it.ref == ref }

    /** The point [fraction] of the way up [line]. */
    private fun along(line: List<Coordinate>, fraction: Double): Coordinate {
        val total = Geo.pathLength(line)
        var d = total * fraction
        for (i in 1 until line.size) {
            val len = line[i - 1].distanceTo(line[i])
            if (d <= len) {
                val t = d / len
                return Coordinate(line[i - 1].latitude + (line[i].latitude - line[i - 1].latitude) * t,
                    line[i - 1].longitude + (line[i].longitude - line[i - 1].longitude) * t)
            }
            d -= len
        }
        return line.last()
    }

    @Test
    fun midLiftTheRouteStartsWithTheRestOfTheRideAndGoesOnFromTheTop() {
        val chair = lift("5") // chairlift 5 Vigo; red 12 runs back down under it
        val here = along(chair.geometry, 0.4)
        val riding = assertNotNull(router.liftBeingRidden(here, app.pistio.core.activity.ActivityKind.LIFT))
        assertEquals(chair.id, riding.id)
        // Not on a lift by the live state: no lift, even on its line.
        assertEquals(null, router.liftBeingRidden(here, app.pistio.core.activity.ActivityKind.SKIING))

        val dest = map.nearestNode(lift("35").geometry.first())!!
        val r = assertNotNull(router.directions(here, riding, dest, profile, cond))
        val first = r.steps.first()
        assertEquals(chair.id, first.wayId)
        assertTrue(first.riding)
        assertEquals(0.0, first.wait)
        // Starts where you sit, goes to the top station, and the rest starts there.
        assertTrue(r.geometry.first().distanceTo(here) < 1)
        assertTrue(r.geometry[first.endIndex].distanceTo(chair.geometry.last()) < 30)
        assertTrue(r.steps.drop(1).none { it.wayId == chair.id }, r.summary)
        // The ETA includes the 60% of the ride still to go (plus getting off), and the way from the top.
        val whole = assertNotNull(router.route(chair.geometry.first(), map.nearestNode(chair.geometry.last())!!, profile, cond))
            .steps.first { it.wayId == chair.id }.let { it.duration - it.wait - app.pistio.core.routing.LiftWaits.UNLOAD }
        assertEquals(whole * 0.6 + app.pistio.core.routing.LiftWaits.UNLOAD, first.duration, whole * 0.05)
        val fromTop = assertNotNull(router.route(chair.geometry.last(), dest, profile, cond))
        assertEquals(first.duration + fromTop.duration, r.duration, 60.0)
        // Said and listed as a ride to the top.
        val ms = app.pistio.core.guidance.ManeuverBuilder.build(r, map)
        assertTrue(ms.first().text.startsWith("Ride ") && ms.first().text.endsWith(" to the top."), ms.first().text)
        val ro = app.pistio.core.guidance.ManeuverBuilder.build(r, map, app.pistio.core.i18n.Speech.RO)
        assertTrue(ro.first().text.startsWith("Urcați cu ") && ro.first().text.endsWith(" până sus."), ro.first().text)
        assertTrue(ms.getOrNull(1)?.text?.startsWith("At the top") == true, ms.getOrNull(1)?.text)
        assertTrue(Itinerary.legs(r, map.ways).first().title.let { it.startsWith("Ride ") && it.endsWith(" to the top") })
    }

    @Test
    fun noRerouteWhileRidingUpAwayFromThePisteBelow() {
        val chair = lift("5")
        val start = along(chair.geometry, 0.1)
        val dest = map.nearestNode(lift("35").geometry.first())!!
        val r = assertNotNull(router.directions(start, chair, dest, profile, cond))
        val tracker = RouteTracker.create(r, map)
        // A route planned for skiing, not for this lift: still no reroute while the live state says LIFT.
        val unrelated = RouteTracker.create(assertNotNull(router.route(lift("3").geometry.last(), dest, profile, cond)), map)
        var t = 0.0
        for (k in 10..100) {
            val p = along(chair.geometry, k / 100.0)
            val fix = TrackPoint(t, p, horizontalAccuracy = 8.0)
            assertFalse(tracker.update(fix, riding = chair.id).needsReroute, "rerouted at $k% up")
            assertFalse(tracker.update(fix).needsReroute, "planned lift counted off the route at $k%")
            assertFalse(unrelated.update(fix, riding = chair.id).needsReroute, "rerouted on a lift at $k%")
            t += 5
        }
        // The ride is behind you at the top.
        val left = tracker.last.remaining.steps.first()
        assertTrue(!left.riding || left.duration < 10, "${left.duration} s of ride left at the top")
    }
}
