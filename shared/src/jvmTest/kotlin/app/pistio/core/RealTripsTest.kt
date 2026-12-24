package app.pistio.core

import app.pistio.core.guidance.ManeuverBuilder
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.WayType
import app.pistio.core.routing.Itinerary
import app.pistio.core.routing.LegKind
import app.pistio.core.routing.Route
import app.pistio.core.routing.RoutePreferences
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Trips in Ischgl/Samnaun as people who ski there do them, checked against the resort's own piste map (2026/27). */
class RealTripsTest {
    private companion object {
        val map = OsmImporter.build("ischgl", "Ischgl", RealTripsTest::class.java.getResource("/ischgl-osm.json")!!.readText())
        val router = Router(map)
        val skier = RoutePreferences.INTERMEDIATE.applyTo(SkierProfile.INTERMEDIATE)
        val open = RoutingConditions(1_800_000_000.0)
    }

    /** Schatzi, the bar at the bottom of the slope, where the Silvrettabahn starts. */
    private val schatzi = Coordinate(47.01304, 10.29362)

    private fun lift(name: String) = map.ways.values.first { it.isLift && name in it.displayName }
    private fun bottom(name: String) = lift(name).geometry.first()

    private fun options(from: Coordinate, to: Coordinate) = router.options(from, null, map.nearestNode(to)!!, skier, open)
    private fun Route.titles() = Itinerary.legs(this, map.ways).map { it.title }
    private fun Route.inOrder(vararg parts: String) {
        val titles = titles()
        var i = 0
        for (p in parts) {
            val at = (i until titles.size).firstOrNull { p in titles[it] }
            assertTrue(at != null, "$p is missing, or comes too early, in $titles")
            i = at + 1
        }
    }

    @Test
    fun twinlinerToSchatzi() {
        val route = options(bottom("Twinliner"), schatzi).first()
        route.inOrder("Twinliner", "N1", "red 10", "blue 8", "red 1 ", "red 1a")
        assertTrue(route.duration in 40 * 60.0..55 * 60.0, "${route.duration / 60} min")
    }

    @Test
    fun schatziToTwinlinerSkisDownRatherThanRidingTheCableCarDown() {
        val all = options(schatzi, bottom("Twinliner"))
        all.first().inOrder("A2", "blue 6", "blue 8", "blue 2", "C2", "D2", "red 80c", "red 80", "80a")
        all.first { r -> r.titles().any { it.endsWith(" down") } }.inOrder("A3", "B2", "62", "N6")
    }

    /** Down to Laret, the first village of Samnaun: up in one gondola, over the border, 62 and the blue 60. */
    @Test
    fun silvrettabahnToSamnaun() {
        val laret = map.ways.values.filter { it.type == WayType.PISTE && it.ref == "60" }.map { it.geometry.last() }.minBy { map.elevation.height(map.nearestNode(it)!!) ?: 9_999.0 }
        val route = options(bottom("Silvrettabahn"), laret).first()
        route.inOrder("Silvrettabahn", "B2", "62", "blue 60")
        assertEquals(LegKind.RIDE, Itinerary.legs(route, map.ways).first().kind, "standing at the gondola, that's what you take")
        assertEquals(1, route.titles().count { "Silvrettabahn" in it }, "one gondola in two sections, boarded once")
    }

    /** Schatzi is a few metres up red 1a from the gondola: "if it's a few metres, don't bother saying this". */
    @Test
    fun aFewMetresOfASlopeGoUnsaid() {
        val route = options(schatzi, bottom("Twinliner")).first()
        val legs = Itinerary.legs(route, map.ways)
        assertEquals(LegKind.RIDE, legs.first().kind, legs.first().title)
        assertTrue(legs.none { it.kind == LegKind.SKI && it.distance < Itinerary.SHORT_RUN }, legs.toString())
        assertEquals(route.duration, legs.sumOf { it.duration }, 1.0) // the metres still count in the time
        val first = ManeuverBuilder.build(route, map).first()
        assertTrue(first.isLift, first.text)
    }

    @Test
    fun aRouteNeverLeavesASlopeToComeBackToItAtOnce() {
        val route = options(bottom("Silvrettabahn"), bottom("N1")).first()
        val slopes = route.titles().filter { it.startsWith("Ski") }
        assertEquals(slopes.distinct(), slopes)
    }

    @Test
    fun optionsAreDifferentWaysNoneMuchSlower() {
        val all = options(bottom("Twinliner"), schatzi)
        assertTrue(all.size in 2..Router.MAX_OPTIONS)
        assertEquals(all.size, all.map { it.titles() }.distinct().size)
        assertTrue(all.all { it.duration <= maxOf(all.first().duration * 1.35, all.first().duration + 480) })
    }

    /** What the search counted and what the steps add up to are the same minutes: preferences don't leak into the ETA. */
    @Test
    fun theMinutesAreRealOnes() {
        val tree = router.tree(bottom("Silvrettabahn"), skier, open)
        val node = map.nearestNode(bottom("N1"))!!
        val route = router.route(bottom("Silvrettabahn"), node, skier, open)!!
        assertTrue(abs(tree.costTo(node) - route.duration) < Router.STAY_ON_SLOPE, "${tree.costTo(node)} vs ${route.duration}")
    }

    /** Red 69b passes under chairlift N6 at a shared point: nobody gets on there. */
    @Test
    fun liftsAreBoardedAtStationsOnly() {
        for (w in map.ways.values.filter { it.isLift }) {
            val stops = map.edges.filter { it.wayId == w.id && it.boardsLift }.map { map.nodes[it.from] }.distinct()
            val ends = listOf(w.geometry.first(), w.geometry.last())
            assertTrue(stops.count { s -> ends.none { it.distanceTo(s) < 1 } } <= 1, "${w.displayName}: $stops")
        }
        val route = options(bottom("Twinliner"), schatzi).first()
        assertTrue(route.titles().none { "N6" in it })
    }
}
