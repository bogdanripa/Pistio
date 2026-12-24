package app.pistio.core

import app.pistio.core.map.OsmImporter
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.WayType
import app.pistio.core.routing.Itinerary
import app.pistio.core.routing.RouteStep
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
            // The walk to the gondola counts, in ski boots; without it no more than a direct way takes.
            val walk = r.steps.first()
            assertEquals(RouteStep.TO_START, walk.wayId)
            assertTrue(walk.duration in walk.distance / 1.7..walk.distance * 1.3 / 1.1 + 1, "${walk.duration} s for ${walk.distance} m")
            assertEquals(r.steps.sumOf { it.duration }, r.duration, 0.01)
            assertTrue(r.duration - walk.duration < 15 * 60, "${r.duration / 60} min")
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

/** About a third of Campiglio's piste ways have no number or name; directions never call one "Unnamed". */
class CampiglioUnnamedSlopeTest {
    private val map = OsmImporter.build("madonna-di-campiglio", "Campiglio",
        CampiglioUnnamedSlopeTest::class.java.getResource("/campiglio-osm.json")!!.readText())
    private val router = Router(map)
    private val cond = RoutingConditions(1_700_000_000.0)
    private fun lift(ref: String) = map.catalog.first { it.isLift && it.ref == ref }
    private fun route(from: String, to: String) =
        assertNotNull(router.route(lift(from).geometry.last(), map.nearestNode(lift(to).geometry.first())!!, SkierProfile.INTERMEDIATE, cond))

    @Test
    fun aShortUnnamedStartJoinsTheRunItLeadsInto() {
        // From the top of chairlift 3 Spolverino: 47 m of unnamed blue, then blue 7 Panoramica.
        val r = route("3", "5")
        val first = r.steps.first { it.type == WayType.PISTE }
        assertTrue(map.ways.getValue(first.wayId).isNamed.not() && first.distance < 80, r.summary)
        val ms = app.pistio.core.guidance.ManeuverBuilder.build(r, map)
        assertEquals("Start down blue 7, Panoramica.", ms.first().text)
        assertEquals("Straight on · Blue 7 Panoramica", ms.first().short)
        // The itinerary line for blue 7 includes the 47 m and its time, and the 113 m of red 12 after it.
        val legs = Itinerary.legs(r, map.ways)
        assertEquals("Ski blue 7 Panoramica", legs.first().title)
        val seven = legs.first().steps
        assertEquals(first, seven.first())
        assertEquals(r.steps.takeWhile { it.type != WayType.LIFT }, seven)
        assertEquals(seven.sumOf { it.distance }, legs.first().distance, 0.01)
        assertEquals(seven.sumOf { it.duration }, legs.first().duration, 0.01)
    }

    /** Spinale to the Ursus Snowpark at Grostè: both ways as Bogdan knows them. The park isn't on the map, so where it starts. */
    @Test
    fun spinaleToTheSnowpark() {
        val ways = router.options(lift("37").geometry.first(), null, map.nearestNode(Coordinate(46.2150092, 10.89796))!!,
            app.pistio.core.routing.RoutePreferences.INTERMEDIATE.applyTo(SkierProfile.INTERMEDIATE), cond)
        fun lifts(r: app.pistio.core.routing.Route) = r.steps.filter { it.type == WayType.LIFT }.map { map.ways.getValue(it.wayId).ref }
        assertEquals(listOf(listOf("37", "48", "47"), listOf("37", "45", "46")), ways.map(::lifts))
    }

    @Test
    fun aLongUnnamedStretchSaysWhereItLeads() {
        // 439 m of unnamed blue off red 48 Fiocco di neve, towards red 52 Pradalago provetti.
        val r = route("35", "38")
        val texts = app.pistio.core.guidance.ManeuverBuilder.build(r, map).map { it.text }
        assertTrue("Turn right onto the blue slope towards red 52, Pradalago provetti." in texts, texts.joinToString("\n"))
        val ro = app.pistio.core.guidance.ManeuverBuilder.build(r, map, app.pistio.core.i18n.Speech.RO).map { it.short }
        assertTrue("Dreapta · Pârtie albastră spre Roșie 52 Pradalago provetti" in ro, ro.joinToString("\n"))
    }

    @Test
    fun noInstructionOrItineraryLineSaysUnnamed() {
        val lifts = map.catalog.filter { it.isLift }
        var checked = 0
        for (a in lifts) for (b in lifts) {
            if (a.id == b.id) continue
            val r = router.route(a.geometry.last(), map.nearestNode(b.geometry.first())!!, SkierProfile.INTERMEDIATE, cond) ?: continue
            checked++
            for (sp in listOf(app.pistio.core.i18n.Speech.EN, app.pistio.core.i18n.Speech.RO)) {
                for (m in app.pistio.core.guidance.ManeuverBuilder.build(r, map, sp)) {
                    assertTrue(!m.text.contains("nnamed") && !m.short.contains("nnamed"), "${a.displayName} → ${b.displayName}: ${m.short} / ${m.text}")
                }
            }
            for (leg in Itinerary.legs(r, map.ways)) assertTrue(!leg.title.contains("nnamed"), leg.title)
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
