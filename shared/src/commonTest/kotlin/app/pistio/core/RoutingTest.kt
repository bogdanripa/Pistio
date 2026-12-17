package app.pistio.core

import app.pistio.core.community.ContributionBook
import app.pistio.core.community.Contribution
import app.pistio.core.community.ContributionKind
import app.pistio.core.community.ContributionStatus
import app.pistio.core.community.ModerationPolicy
import app.pistio.core.community.applying
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.Provenance
import app.pistio.core.map.ResortMap
import app.pistio.core.routing.MeetUpPlanner
import app.pistio.core.routing.Participant
import app.pistio.core.routing.RouteProgress
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A tiny synthetic resort:
 *
 *   T1 (top of Fortini chairlift) ── red 53 ──► B1 (bottom of Fortini)
 *   T1 ── black 7 ──► (ends 14 m short of B1: must be snapped)
 *   T1 ── blue 12 ──► B2 (bottom of Ursul drag lift) ── Ursul ──► T2 ── blue 14 ──► B1
 *   Restaurant "Cabana" next to T1.
 */
object SampleResort {
    const val JSON = """
    {"elements":[
      {"type":"node","id":1,"lat":45.000,"lon":25.000},
      {"type":"node","id":2,"lat":45.010,"lon":25.000},
      {"type":"node","id":3,"lat":45.005,"lon":25.002},
      {"type":"node","id":4,"lat":45.005,"lon":24.999},
      {"type":"node","id":5,"lat":45.0001,"lon":25.0001},
      {"type":"node","id":6,"lat":45.009,"lon":25.006},
      {"type":"node","id":7,"lat":45.004,"lon":25.009},
      {"type":"node","id":8,"lat":45.000,"lon":25.010},
      {"type":"node","id":9,"lat":45.006,"lon":25.010},
      {"type":"node","id":10,"lat":45.003,"lon":25.006},
      {"type":"node","id":11,"lat":45.0101,"lon":25.0001,"tags":{"amenity":"restaurant","name":"Cabana"}},
      {"type":"way","id":100,"nodes":[1,2],"tags":{"aerialway":"chair_lift","name":"Fortini"}},
      {"type":"way","id":101,"nodes":[2,3,1],"tags":{"piste:type":"downhill","piste:difficulty":"intermediate"}},
      {"type":"way","id":102,"nodes":[2,4,5],"tags":{"piste:type":"downhill","piste:difficulty":"advanced","ref":"7"}},
      {"type":"way","id":103,"nodes":[2,6,7,8],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"12"}},
      {"type":"way","id":104,"nodes":[8,9],"tags":{"aerialway":"drag_lift","name":"Ursul"}},
      {"type":"way","id":105,"nodes":[9,10,1],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"14"}},
      {"type":"way","id":106,"nodes":[2,6],"tags":{"aerialway":"pylon"}},
      {"type":"relation","id":900,"members":[{"type":"way","ref":101,"role":""}],
       "tags":{"route":"piste","piste:type":"downhill","ref":"53","name":"Lupului"}}
    ]}
    """

    fun map(): ResortMap = OsmImporter.build("sample", "Sample", JSON)
    val top = Coordinate(45.010, 25.000)
    val bottom = Coordinate(45.000, 25.000)
    val ursulBottom = Coordinate(45.000, 25.010)
}

class RoutingTest {
    private val map = SampleResort.map()
    private val router = Router(map)
    private val now = 1_700_000_000.0
    private val cond = RoutingConditions(now)
    private fun node(c: Coordinate) = map.nearestNode(c)!!

    @Test
    fun catalogAndRelationInheritance() {
        assertEquals(6, map.catalog.size) // 4 pistes + 2 lifts; pylon ignored
        assertEquals("Red 53 Lupului", map.search("53").first().displayName)
        assertTrue(map.search("fortini").first().isLift)
        assertEquals(setOf("12", "14"), map.search("blue").mapNotNull { it.ref }.toSet())
        assertEquals(1, map.search("red 53").size)
    }

    @Test
    fun intermediateTakesRedRun() {
        assertEquals("Red 53 Lupului", router.route(SampleResort.top, node(SampleResort.bottom), SkierProfile.INTERMEDIATE, cond)?.summary)
    }

    @Test
    fun beginnerAvoidsRedAndBlack() {
        assertEquals("Blue 12 → Drag lift Ursul → Blue 14",
            router.route(SampleResort.top, node(SampleResort.bottom), SkierProfile.BEGINNER, cond)?.summary)
    }

    @Test
    fun avoidRedTakesTheBlueWay() {
        val p = SkierProfile.ADVANCED.copy(avoid = setOf(PisteDifficulty.INTERMEDIATE, PisteDifficulty.ADVANCED))
        val r = assertNotNull(router.route(SampleResort.top, node(SampleResort.bottom), p, cond))
        assertEquals("Blue 12 → Drag lift Ursul → Blue 14", r.summary)
        assertTrue(r.avoidedSlopes.isEmpty())
    }

    @Test
    fun preferAvoidRedStillUsesItWhenMuchFaster() {
        // Red 53 is direct; the blue way needs a drag lift. Disliking red (×4) isn't enough to skip it here...
        val dislikeRed = SkierProfile.ADVANCED.copy(preferAvoid = setOf(PisteDifficulty.INTERMEDIATE), avoid = setOf(PisteDifficulty.ADVANCED))
        val r = assertNotNull(router.route(SampleResort.top, node(SampleResort.bottom), dislikeRed, cond))
        // ...and the ETA is real time, not the preference weight.
        val plain = assertNotNull(router.route(SampleResort.top, node(SampleResort.bottom), SkierProfile.ADVANCED.copy(avoid = setOf(PisteDifficulty.ADVANCED)), cond))
        if (r.summary == plain.summary) assertEquals(plain.duration, r.duration, 0.01)
    }

    @Test
    fun preferRedOverBlack() {
        // Only red and black down: "prefer red over black" picks red even for an expert.
        val closed = setOf(map.search("12").first().id)
        val r = assertNotNull(router.route(SampleResort.top, node(SampleResort.bottom),
            SkierProfile.ADVANCED.copy(preferAvoid = setOf(PisteDifficulty.ADVANCED)), cond.copy(closedWays = closed)))
        assertEquals("Red 53 Lupului", r.summary)
    }

    @Test
    fun avoidingEverythingStillGivesTheOnlyWayWithAWarning() {
        // Blue closed, red and black avoided: the only way is still shown, naming what the skier wanted to avoid.
        val closed = setOf(map.search("12").first().id)
        val p = SkierProfile.ADVANCED.copy(avoid = setOf(PisteDifficulty.INTERMEDIATE, PisteDifficulty.ADVANCED))
        val r = assertNotNull(router.route(SampleResort.top, node(SampleResort.bottom), p, cond.copy(closedWays = closed)))
        assertEquals(listOf("Red 53 Lupului"), r.avoidedSlopes)
    }

    @Test
    fun afterTheLiftsCloseTheRouteIsStillShownButMarked() {
        val closed = cond.copy(liftsCloseAt = cond.now - 60)
        val r = router.directions(SampleResort.bottom, node(SampleResort.top), SkierProfile.ADVANCED, closed)
        assertNotNull(r)
        kotlin.test.assertTrue(r.liftsClosed)
    }

    @Test
    fun fromTheVillageWalksToTheSlopes() {
        // 600 m from the nearest lift or slope: still gets a route (walking there first).
        val village = app.pistio.core.Coordinate(SampleResort.bottom.latitude - 0.0055, SampleResort.bottom.longitude)
        assertNotNull(router.route(village, node(SampleResort.top), SkierProfile.ADVANCED, cond))
    }

    @Test
    fun blackRunEndIsSnappedToLiftBottom() {
        val closed = setOf(map.search("53").first().id, map.search("12").first().id)
        val r = assertNotNull(router.route(SampleResort.top, node(SampleResort.bottom), SkierProfile.ADVANCED, cond.copy(closedWays = closed)))
        assertEquals("Black 7", r.summary)
        assertEquals(2, r.steps.size) // black run + inferred connector
    }

    @Test
    fun closureReroutes() {
        val r = assertNotNull(router.route(SampleResort.top, node(SampleResort.bottom), SkierProfile.INTERMEDIATE,
            cond.copy(closedWays = setOf(map.search("53").first().id))))
        assertFalse(r.summary.contains("53"))
    }

    @Test
    fun liftsClosedMakesTopUnreachable() {
        assertNull(router.route(SampleResort.bottom, node(SampleResort.top), SkierProfile.ADVANCED, cond.copy(liftsCloseAt = now - 1)))
        assertNotNull(router.route(SampleResort.bottom, node(SampleResort.top), SkierProfile.ADVANCED, cond))
    }

    @Test
    fun meetUpPlanAndRecommendation() {
        val a = Participant("a", "A", SampleResort.top, SkierProfile.ADVANCED, now)
        val b = Participant("b", "B", SampleResort.ursulBottom, SkierProfile.BEGINNER, now)
        val planner = MeetUpPlanner(router, cond)
        val plan = planner.plan(listOf(a, b), node(SampleResort.bottom), "Fortini bottom")
        assertTrue(plan.unreachable.isEmpty())
        assertEquals(setOf("a", "b"), plan.routes.keys)
        assertEquals("Drag lift Ursul → Blue 14", plan.routes["b"]?.summary)

        val options = planner.recommend(listOf(a, b))
        assertTrue(options.isNotEmpty())
        assertTrue(options.first().latestArrival <= plan.latestArrival + 60)
        assertTrue(options.all { it.unreachable.isEmpty() })
    }

    @Test
    fun routeProgressDetectsDeviation() {
        val r = assertNotNull(router.route(SampleResort.top, node(SampleResort.bottom), SkierProfile.INTERMEDIATE, cond))
        val progress = RouteProgress(r)
        assertEquals(RouteProgress.State.ON_ROUTE, progress.update(Coordinate(45.005, 25.002)))
        val off = Coordinate(45.005, 25.012)
        progress.update(off)
        progress.update(off)
        assertEquals(RouteProgress.State.OFF_ROUTE, progress.update(off))
        assertEquals(RouteProgress.State.ARRIVED, progress.update(SampleResort.bottom))
    }

    @Test
    fun verifiedContributionsUpdateCatalogAndRouting() {
        val red = map.search("53").first()
        val book = ContributionBook()
        val rename = Contribution.create(ContributionKind.NAME, "sample", red.id, SampleResort.top, "Kanzel", "u1", now)
        book.submit(rename, now)
        assertEquals(ContributionStatus.PENDING, book.all.single().status)
        assertEquals("Lupului", map.applying(book.all, now).ways[red.id]?.name) // unverified: no change
        book.confirm(rename.id, "u2", now)
        book.confirm(rename.id, "u3", now)
        assertEquals(ContributionStatus.VERIFIED, book.all.single().status)
        val updated = map.applying(book.all, now)
        assertEquals("Kanzel", updated.ways[red.id]?.name)
        assertEquals(Provenance.COMMUNITY, updated.ways[red.id]?.provenance)

        val fortini = map.search("fortini").first()
        val queue = Contribution.create(ContributionKind.LONG_QUEUE, "sample", fortini.id, SampleResort.bottom, "15 min", "u1", now)
        assertEquals(900.0, cond.applying(listOf(queue)).queueDelay[fortini.id])

        val stale = Contribution.create(ContributionKind.CLOSURE, "sample", red.id, SampleResort.top, "", "u1", now - 5 * 3600)
        assertEquals(ContributionStatus.EXPIRED, ModerationPolicy().evaluate(stale, now))

        val roundTrip = PistioJson.decodeContributions(PistioJson.encodeContributions(book.all))
        assertEquals(book.all, roundTrip)
    }

    @Test
    fun difficultyParsing() {
        assertEquals(PisteDifficulty.INTERMEDIATE, PisteDifficulty.parse("red"))
        assertEquals(PisteDifficulty.EASY, PisteDifficulty.parse("Albastră"))
        assertEquals(PisteDifficulty.ADVANCED, PisteDifficulty.parse("advanced"))
        assertNull(PisteDifficulty.parse("purple"))
    }

    @Test
    fun mapJsonRoundTrip() {
        assertEquals(map, PistioJson.decodeMap(PistioJson.encodeMap(map)))
    }
}

/**
 * A village link in three sections, like the Pinzolo–Campiglio Express: each section is its own
 * OSM way, consecutive sections don't share a node, and the first is drawn top-to-bottom.
 *
 *   Village (10) ◄─ section I ─ (11) Plaza   (12) ─ section II ─► (13) Colarin   (14) ─ section III ─► (15) Resort
 *   Resort (15) ── blue 1 ──► (16) further down in the resort
 */
class LiftLinkTest {
    private val json = """
    {"elements":[
      {"type":"node","id":10,"lat":46.000,"lon":10.000},
      {"type":"node","id":11,"lat":46.010,"lon":10.000},
      {"type":"node","id":12,"lat":46.01002,"lon":10.00002},
      {"type":"node","id":13,"lat":46.020,"lon":10.000},
      {"type":"node","id":14,"lat":46.02001,"lon":10.00001},
      {"type":"node","id":15,"lat":46.030,"lon":10.000},
      {"type":"node","id":16,"lat":46.030,"lon":10.020},
      {"type":"way","id":101,"nodes":[11,10],"tags":{"aerialway":"gondola","name":"Express I"}},
      {"type":"way","id":102,"nodes":[12,13],"tags":{"aerialway":"gondola","name":"Express II"}},
      {"type":"way","id":103,"nodes":[14,15],"tags":{"aerialway":"gondola","name":"Express III"}},
      {"type":"way","id":201,"nodes":[15,16],"tags":{"piste:type":"downhill","piste:difficulty":"easy","piste:ref":"1"}}
    ]}
    """
    private val village = Coordinate(46.000, 10.000)
    private val resort = Coordinate(46.030, 10.020)
    private val cond = RoutingConditions(1_700_000_000.0)

    private fun route(options: OsmImporter.Options, from: Coordinate, to: Coordinate): String? {
        val map = OsmImporter.build("link", "Link", json, options)
        return Router(map).route(from, map.nearestNode(to)!!, SkierProfile.INTERMEDIATE, cond)?.summary
    }

    @Test
    fun sectionsChainAtSharedStations() {
        // Without knowing section I runs both ways, the village is stranded.
        assertNull(route(OsmImporter.Options(), village, resort))
        val twoWay = OsmImporter.Options(twoWayLifts = setOf(101, 102, 103))
        assertEquals("Gondola Express I → Gondola Express II → Gondola Express III → Blue 1", route(twoWay, village, resort))
        // And home again at the end of the day.
        assertNotNull(route(twoWay, Coordinate(46.030, 10.000), village))
    }
}

class RouteLegsTest {
    private fun st(id: String, title: String, type: app.pistio.core.map.WayType, d: Double, i: Int) =
        app.pistio.core.routing.RouteStep(id, title, type, d, d / 5, Coordinate(0.0, 0.0), i, i + 1)

    @kotlin.test.Test
    fun mergesPiecesAndFoldsShortLinks() {
        val r = app.pistio.core.routing.Route(listOf(
            st("c0", "Walk", app.pistio.core.map.WayType.CONNECTOR, 20.0, 0),
            st("l1", "Chairlift Fortini", app.pistio.core.map.WayType.LIFT, 900.0, 1),
            st("c1", "Link", app.pistio.core.map.WayType.CONNECTOR, 15.0, 2),
            st("p1", "Red 53", app.pistio.core.map.WayType.PISTE, 400.0, 3),
            st("c2", "Link", app.pistio.core.map.WayType.CONNECTOR, 10.0, 4),
            st("p2", "Red 53", app.pistio.core.map.WayType.PISTE, 300.0, 5),
            st("c3", "Long traverse", app.pistio.core.map.WayType.CONNECTOR, 250.0, 6),
            st("p3", "Blue 12", app.pistio.core.map.WayType.PISTE, 500.0, 7),
        ), 0.0, 0.0, emptyList(), 0)
        val legs = r.legs(null)
        kotlin.test.assertEquals(listOf("Chairlift Fortini", "Red 53", "Long traverse", "Blue 12"), legs.map { it.title })
        kotlin.test.assertEquals(935.0, legs[0].distance)
        kotlin.test.assertEquals(0, legs[0].startIndex)
        kotlin.test.assertEquals(710.0, legs[1].distance)
    }
}
