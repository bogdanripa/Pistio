package app.pistio.core

import app.pistio.core.map.OsmImporter
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.WayType
import app.pistio.core.routing.Itinerary
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Routes on the real Madonna di Campiglio map (an Overpass extract, © OpenStreetMap contributors, ODbL,
 * in resources/campiglio-osm.json).
 */
class CampiglioRouteTest {
    private val map = OsmImporter.build("madonna-di-campiglio", "Campiglio",
        CampiglioRouteTest::class.java.getResource("/campiglio-osm.json")!!.readText())
    private val router = Router(map)
    private val cond = RoutingConditions(1_700_000_000.0)
    private val village = Coordinate(46.2297, 10.8268)

    @Test
    fun fromTheVillageWalkToTheNearestGondolaInsteadOfTouringTheMountain() {
        val black70 = map.catalog.first { it.ref == "70" && it.type == WayType.PISTE }
        for (p in listOf(SkierProfile.ADVANCED, SkierProfile.ADVANCED.copy(preferAvoid = setOf(PisteDifficulty.ADVANCED)))) {
            val r = assertNotNull(router.route(village, map.nearestNode(black70.geometry.first())!!, p, cond))
            val legs = Itinerary.legs(r, map.ways)
            assertTrue(legs.first().title.startsWith("Take gondola 37"), legs.joinToString { it.title })
            assertTrue(r.duration < 15 * 60, "${r.duration / 60} min")
            // No run twice: 85 → 89 → 85 and 50 → 53 → 52 → 50 were a tour round 5 Laghi and Pradalago.
            val runs = legs.flatMap { it.via }
            assertEquals(runs.distinct(), runs, legs.joinToString { it.title })
        }
    }

    @Test
    fun intermediatesMeetABlackOnlyWhenItIsTheOnlyWayAndAreTold() {
        val lifts = map.catalog.filter { it.isLift }
        var checked = 0
        for (a in lifts) for (b in lifts) {
            if (a.id == b.id) continue
            val r = router.route(a.geometry.last(), map.nearestNode(b.geometry.first())!!, SkierProfile.INTERMEDIATE, cond) ?: continue
            checked++
            val black = r.steps.any { map.ways[it.wayId]?.difficulty?.let { d -> d > PisteDifficulty.INTERMEDIATE } == true }
            if (black) assertTrue(r.avoidedSlopes.isNotEmpty(), "${a.displayName} → ${b.displayName}: ${r.summary}")
        }
        assertTrue(checked > 100)
    }
}

/** Red 73 "Spinale diretta" is five OSM ways; the short one at the top is tagged easy. It's red, everywhere. */
class CampiglioSlopeColourTest {
    private val map = OsmImporter.build("madonna-di-campiglio", "Campiglio",
        CampiglioSlopeColourTest::class.java.getResource("/campiglio-osm.json")!!.readText())

    @Test
    fun red73IsRedFromTheTopOfSpinale() {
        val parts = map.ways.values.filter { it.type == WayType.PISTE && it.ref == "73" }
        assertTrue(parts.any { it.difficulty == PisteDifficulty.EASY }, "the data still has the easy-tagged piece")
        assertTrue(parts.all { it.signedDifficulty == PisteDifficulty.INTERMEDIATE }, parts.joinToString { "${it.id} ${it.signedDifficulty}" })
        val top = parts.first { it.difficulty == PisteDifficulty.EASY }
        assertEquals("red 73, Spinale diretta", app.pistio.core.i18n.Speech.EN.officialName(top))
        // From Spinale's top station, the first instruction down 73 says red.
        val start = top.geometry.first()
        val end = parts.maxBy { it.length }.geometry.last()
        val r = assertNotNull(Router(map).route(start, map.nearestNode(end)!!, SkierProfile.INTERMEDIATE, RoutingConditions(1_700_000_000.0)))
        val text = app.pistio.core.guidance.ManeuverBuilder.build(r, map).first().text
        assertTrue(!text.contains("blue 73"), text)
    }
}
