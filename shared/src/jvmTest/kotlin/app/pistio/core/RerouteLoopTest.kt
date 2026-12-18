package app.pistio.core

import app.pistio.core.map.OsmImporter
import app.pistio.core.map.WayType
import app.pistio.core.routing.RerouteGate
import app.pistio.core.routing.Route
import app.pistio.core.routing.RouteStep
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
 * Bogdan, build 11, Madonna di Campiglio: a route to the top of gondola 37 Spinale Express asked for near the bottom
 * of chairlift 40 Nube d'Oro (46.236, 10.848, ~100 m from its station node). Standing in the queue, the app replanned
 * to the identical route every ~20 s and kept saying "New route". (resources/campiglio-osm.json, © OpenStreetMap
 * contributors, ODbL.)
 */
class RerouteLoopTest {
    private val map = OsmImporter.build("madonna-di-campiglio", "Campiglio",
        RerouteLoopTest::class.java.getResource("/campiglio-osm.json")!!.readText())
    private val router = Router(map)
    private val cond = RoutingConditions(1_700_000_000.0)
    private val profile = SkierProfile.ADVANCED
    private val here = Coordinate(46.236, 10.848)
    private val nubeDOro = map.catalog.first { it.isLift && it.ref == "40" }
    private val spinale = map.catalog.first { it.isLift && it.ref == "37" }
    private val dest = map.nearestNode(spinale.geometry.last())!!

    private fun offset(c: Coordinate, metres: Double, bearing: Double): Coordinate {
        val r = bearing * PI / 180
        return Coordinate(c.latitude + metres * cos(r) / 110_540, c.longitude + metres * sin(r) / (111_320 * cos(c.latitude * PI / 180)))
    }

    private fun fix(t: Double, c: Coordinate) = TrackPoint(t, c, horizontalAccuracy = 10.0)

    /** Five minutes in the queue: 1 Hz fixes jittering up to 25 m around a spot that shuffles from [here] towards the station. */
    private fun queue(seed: Int): List<Coordinate> {
        val rnd = Random(seed)
        val bottom = nubeDOro.geometry.first()
        return (0 until 300).map { s ->
            val f = s / 300.0
            val spot = Coordinate(here.latitude + (bottom.latitude - here.latitude) * f * 0.7, here.longitude + (bottom.longitude - here.longitude) * f * 0.7)
            offset(spot, rnd.nextDouble() * 25, rnd.nextDouble() * 360)
        }
    }

    private fun route(): Route = assertNotNull(router.route(here, dest, profile, cond))

    @Test
    fun theRouteIsTheChairliftAndStartsWhereTheSkierIs() {
        val r = route()
        val firstReal = r.steps.first { it.type != WayType.CONNECTOR }
        assertEquals(nubeDOro.id, firstReal.wayId, r.summary)
        assertTrue(nubeDOro.geometry.first().distanceTo(here) > 50, "the station is a walk away")
        assertTrue(r.geometry.first().distanceTo(here) < 5, "starts ${r.geometry.first().distanceTo(here)} m away")
        assertEquals(RouteStep.TO_START, r.steps.first().wayId)
        assertEquals(1, r.steps[1].startIndex)
    }

    @Test
    fun fiveMinutesInTheLiftQueueNeverReroutes() {
        for (seed in 1..5) {
            val tracker = RouteTracker.create(route(), map)
            for ((s, c) in queue(seed).withIndex()) {
                val t = tracker.update(fix(1_700_000_000.0 + s, c))
                assertFalse(t.needsReroute, "seed $seed, ${s}s at $c: ${t.reason}, ${t.offBy} m off")
            }
        }
    }

    @Test
    fun nearTheNextLiftsStationCountsAsOnRouteEvenOnARouteThatStartsAtIt() {
        // Without the walk in front (an older route, or one from the station itself): the queue is 100 m off its start.
        val fromStation = assertNotNull(router.route(nubeDOro.geometry.first(), dest, profile, cond))
        assertEquals(nubeDOro.id, fromStation.steps.first().wayId)
        assertTrue(fromStation.geometry.first().distanceTo(here) > RouteTracker.OFF_ROUTE_METRES)
        for (seed in 1..5) {
            val tracker = RouteTracker.create(fromStation, map)
            for ((s, c) in queue(seed).withIndex()) {
                val t = tracker.update(fix(1_700_000_000.0 + s, c))
                assertFalse(t.needsReroute, "seed $seed, ${s}s: ${t.reason}, ${t.offBy} m off")
            }
            // Having joined at the station, still fine shuffling back in the queue.
            tracker.update(fix(1_700_000_400.0, nubeDOro.geometry.first()))
            for (s in 0 until 120) assertFalse(tracker.update(fix(1_700_000_401.0 + s, offset(here, 10.0, s * 3.0))).needsReroute)
        }
    }

    @Test
    fun aReplanToTheSameRouteIsSilentAndHeldForTwoMinutes() {
        // Somewhere the tracker does call off route: 250 m from the station, standing about.
        val spot = offset(nubeDOro.geometry.first(), 250.0, 0.0)
        val current = assertNotNull(router.route(nubeDOro.geometry.first(), dest, profile, cond))
        val tracker = RouteTracker.create(current, map)
        tracker.update(fix(1_700_000_000.0, nubeDOro.geometry.first())) // joined at the station, then wandered off
        val gate = RerouteGate()
        val rnd = Random(7)
        val requests = mutableListOf<Double>()
        var followed = current
        var spoken = 0
        for (s in 1..600) {
            val now = 1_700_000_000.0 + s
            val c = offset(spot, rnd.nextDouble() * 20, rnd.nextDouble() * 360)
            val t = tracker.update(fix(now, c))
            if (!t.needsReroute || !gate.mayRequest(now, c, boarding = t.liftId != null)) continue
            requests += now
            // The router hands back the same way (the loop in the logs: eta 567.62 s, 2 steps, every time).
            val r = assertNotNull(router.route(nubeDOro.geometry.first(), dest, profile, cond))
            if (gate.accept(now, c, t.remaining, r)) {
                followed = r
                if (gate.shouldSpeak(now, r)) spoken++
            } else tracker.resetOffRoute()
        }
        assertTrue(requests.isNotEmpty(), "the tracker should call this off route")
        requests.zipWithNext().forEach { (a, b) -> assertTrue(b - a >= RerouteGate.HOLD_SECONDS, "asked again after ${b - a} s") }
        assertTrue(requests.size <= 5, "${requests.size} requests in 10 min")
        assertEquals(current, followed, "the same way: the current route is kept")
        assertEquals(0, spoken)

        // Moving on more than 150 m, or boarding a lift, may ask again at once.
        val gate2 = RerouteGate()
        assertFalse(gate2.accept(1_700_000_000.0, spot, current, route()))
        assertFalse(gate2.mayRequest(1_700_000_060.0, offset(spot, 100.0, 90.0), boarding = false))
        assertTrue(gate2.mayRequest(1_700_000_060.0, offset(spot, 200.0, 90.0), boarding = false))
        assertTrue(gate2.mayRequest(1_700_000_060.0, spot, boarding = true))
        assertTrue(gate2.mayRequest(1_700_000_121.0, spot, boarding = false))
    }

    @Test
    fun newRouteIsSaidOncePerRouteAndAtMostOnceAMinute() {
        val gate = RerouteGate()
        val a = route()
        val b = assertNotNull(router.route(spinale.geometry.first(), dest, profile, cond))
        assertTrue(gate.shouldSpeak(0.0, a))
        assertFalse(gate.shouldSpeak(30.0, b), "within a minute")
        assertTrue(gate.shouldSpeak(61.0, b))
        assertFalse(gate.shouldSpeak(200.0, b), "same route again")
        assertTrue(gate.shouldSpeak(300.0, a))
    }
}
