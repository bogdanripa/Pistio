package app.pistio.core

import app.pistio.core.map.Elevation
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.WayType
import app.pistio.core.routing.Route
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Walking uphill in ski boots, on the real Campiglio map (resources/campiglio-osm.json, © OpenStreetMap
 * contributors, ODbL). On 18 Dec 2026 the way from Bogdan's 11:17Z position (the bottom of chair 48 Rododendro
 * express) to the top of gondola 37 Spinale Express (node 62) went up chair 41 Boch, skied a bit of red 73 and
 * then walked 230 m back up to the station: the map has no heights, so that climb cost what a flat walk does.
 * Chair 40 Nube d'Oro ends 39 m from the station, chair 38 Spinale II 28 m.
 */
class UphillWalkTest {
    private val json = UphillWalkTest::class.java.getResource("/campiglio-osm.json")!!.readText()
    private val map = OsmImporter.build("madonna-di-campiglio", "Campiglio", json)
    private val cond = RoutingConditions(1_700_000_000.0)
    private val spinaleTop = 62
    /** Where red 73 from the Boch chair meets the main red 73, 232 m from the station and below it. */
    private val red73BelowTheStation = 1023
    private val rododendroBottom = map.ways.getValue("osm-way-47405266").geometry.first()

    private fun lift(ref: String) = map.ways.values.single { it.isLift && it.ref == ref }

    /** Connector metres after the last lift or slope. */
    private fun walkAtTheEnd(r: Route) = r.steps.takeLastWhile { it.type == WayType.CONNECTOR }.sumOf { it.distance }

    @Test
    fun fromTheRododendroToTheTopOfSpinaleNoClimbAtTheEnd() {
        val endLifts = setOf("37", "38", "40").map { lift(it).id }.toSet()
        for (p in listOf(SkierProfile.BEGINNER, SkierProfile.INTERMEDIATE, SkierProfile.ADVANCED)) {
            val r = assertNotNull(Router(map).route(rododendroBottom, spinaleTop, p, cond), "${p.cruisingSpeed}")
            assertEquals(spinaleTop, r.steps.last().endNode, r.summary)
            assertTrue(walkAtTheEnd(r) < 60, "${p.cruisingSpeed}: ${r.summary} ends with ${walkAtTheEnd(r).toInt()} m on foot")
            val lastLift = r.steps.last { it.type == WayType.LIFT }
            assertTrue(lastLift.wayId in endLifts, "${p.cruisingSpeed}: ${r.summary}")
            // Never the 230 m walk up from red 73.
            assertTrue(r.steps.none { it.startNode == red73BelowTheStation && it.endNode == spinaleTop }, r.summary)
        }
    }

    @Test
    fun fromTheTopOfTheBochChairALiftRatherThanTheClimb() {
        val router = Router(map)
        val boch = lift("41")
        val r = assertNotNull(router.routeFromLift(boch, boch.geometry[1], spinaleTop, SkierProfile.INTERMEDIATE, cond))
        assertTrue(walkAtTheEnd(r) < 60, r.summary)
        assertTrue(map.ways.getValue(r.steps.last { it.type == WayType.LIFT && !it.riding }.wayId).ref in setOf("37", "38", "40"), r.summary)
    }

    @Test
    fun heightsComeFromTheMapAlone() {
        val el = map.elevation
        // Every node gets a height; near a tagged station it's that station's.
        assertEquals(map.nodes.size, el.knownCount)
        assertTrue(map.heightMarks.size >= 30, "${map.heightMarks.size}")
        for (m in map.heightMarks.filter { it.offset == 0.0 }) {
            assertTrue(abs(el.height(m.node)!! - m.metres) < 25, "node ${m.node}: ${el.height(m.node)} vs ${m.metres}")
        }
        // Lifts go up.
        for (w in map.ways.values.filter { it.isLift && it.length > 100 }) {
            val bottom = map.nearestNode(w.geometry.first())!!
            val top = map.nearestNode(w.geometry.last())!!
            assertTrue(el.relativeHeight(top) > el.relativeHeight(bottom), "${w.displayName}")
        }
        // The walk from red 73 to the station is a climb, beyond doubt; the other way is not.
        assertTrue(el.climb(red73BelowTheStation, spinaleTop) > 20, "${el.climb(red73BelowTheStation, spinaleTop)}")
        assertEquals(0.0, el.climb(spinaleTop, red73BelowTheStation))
    }

    @Test
    fun anUphillWalkTakesLongerAndWeighsMore() {
        val router = Router(map)
        val up = map.edges.first { it.from == red73BelowTheStation && it.to == spinaleTop && map.ways.getValue(it.wayId).type == WayType.CONNECTOR }
        val down = map.edges.first { it.from == spinaleTop && it.to == red73BelowTheStation && map.ways.getValue(it.wayId).type == WayType.CONNECTOR }
        val p = SkierProfile.INTERMEDIATE
        val flat = up.length / Router.CONNECTOR_SPEED
        val eta = router.edgeCost(up, p, cond, 0.0, weighted = false)!!
        val weight = router.edgeCost(up, p, cond, 0.0)!!
        // The minutes: Tobler's pace, slower than the flat but not absurdly so.
        assertTrue(eta > flat * 1.3 && eta < flat * 4, "eta $eta flat $flat")
        // Choosing the way: a climb in ski boots weighs at least 5× the flat.
        assertTrue(weight > flat * 5, "weight $weight flat $flat")
        // Down is as before: skated at the skier's connector pace.
        assertEquals(down.length / maxOf(Router.CONNECTOR_SPEED, p.skateSpeed), router.edgeCost(down, p, cond, 0.0)!!, 1e-9)
        assertEquals(1.0, Elevation.uphillTimeFactor(0.0, 100.0))
        assertEquals(1.0, Elevation.uphillRouteWeight(-10.0, 100.0))
    }

    @Test
    fun withTheLiftsShutTheClimbIsStillTheWayAndTheEtaSaysSo() {
        // Chairs 38 and 40 closed, and gondola 37 from below too: then walking up from red 73 is the way, and its
        // minutes are a climb's.
        val closed = setOf("37", "38", "40").map { lift(it).id }.toSet()
        val r = assertNotNull(Router(map).route(rododendroBottom, spinaleTop, SkierProfile.INTERMEDIATE, cond.copy(closedWays = closed)))
        val last = r.steps.last()
        assertEquals(WayType.CONNECTOR, last.type, r.summary)
        assertTrue(last.duration > last.distance / Router.CONNECTOR_SPEED * 1.3, "${last.distance} m in ${last.duration} s")
    }
}
