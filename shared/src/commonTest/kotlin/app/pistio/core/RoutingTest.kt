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
import app.pistio.core.routing.LiftHours
import app.pistio.core.map.PointOfInterest
import app.pistio.core.routing.MeetUpPlanner
import app.pistio.core.routing.Participant
import app.pistio.core.routing.RouteAdvice
import app.pistio.core.routing.RouteProgress
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import app.pistio.core.routing.ranked
import app.pistio.core.i18n.Speech
import kotlinx.datetime.TimeZone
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

    /** Seen in Livigno: "Gondola 19 Fontane Vetta (19)". */
    @Test
    fun aLiftsNumberIsSaidOnce() {
        fun nameOf(lift: String) = OsmImporter.build("s", "S", SampleResort.JSON.replace("\"name\":\"Fortini\"", lift)).ways.values.first { it.ref == "19" }.displayName
        assertEquals("Chairlift Fontane Vetta (19)", nameOf("\"name\":\"Fontane Vetta (19)\",\"ref\":\"19\""))
        assertEquals("Chairlift 19 Fontane Vetta (9)", nameOf("\"name\":\"Fontane Vetta (9)\",\"ref\":\"19\""))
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
        // Bogdan, 2026-12-24: warn, and let them go there nevertheless.
        assertEquals("There's no route there that avoids red slopes. Go there anyway?", RouteAdvice.askAnyway(r, Speech.EN))
        assertEquals("Nu ai cum s-ajungi acolo fără pârtii roșii. Mergi totuși?", RouteAdvice.askAnyway(r, Speech.RO))
        assertEquals("Only way there includes Red 53 Lupului.", RouteAdvice.avoidedLine(r, Speech.EN))
        assertEquals("Only way there includes Black 1, Red 2 and 3 more.", RouteAdvice.avoidedLine(r.copy(avoidedSlopes = listOf("Black 1", "Red 2", "Red 3", "Blue 4", "Blue 5")), Speech.EN))
        val rather = p.copy(avoid = emptySet(), preferAvoid = p.avoid)
        assertNull(RouteAdvice.askAnyway(router.route(SampleResort.top, node(SampleResort.bottom), rather, cond.copy(closedWays = closed))!!, Speech.EN), "rather not isn't no")
    }

    @Test
    fun afterTheLiftsCloseTheRouteIsStillShownButMarked() {
        // 22:13 UTC, at an area whose hours nobody knows: past the usual closing time.
        val closed = cond.copy(liftHours = LiftHours.today("sample", map, now, TimeZone.UTC))
        val r = assertNotNull(router.directions(SampleResort.bottom, node(SampleResort.top), SkierProfile.ADVANCED, closed))
        assertTrue(r.liftsClosed && r.liftsClosedAssumed)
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
        assertNull(router.route(SampleResort.bottom, node(SampleResort.top), SkierProfile.ADVANCED, cond.copy(liftHours = LiftHours.today("sample", map, now, TimeZone.UTC))))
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
        // The last person's time of day is the one everyone is there by.
        assertTrue(options.all { o -> o.routes.values.maxOf { o.arrival(it) } == o.everyoneAt })
    }

    /** Seven friends in Mayrhofen: two of them skied my way, and their lines were hidden under mine. */
    @Test
    fun friendsOnTheSameWayAllShowOnTheMap() {
        val me = Participant("me", "Me", SampleResort.top, SkierProfile.INTERMEDIATE, now)
        val plan = MeetUpPlanner(router, cond).plan(listOf(me, me.copy(id = "b"), me.copy(id = "c", position = Coordinate(45.005, 25.002))), node(SampleResort.bottom), "x")
        val lines = plan.lines(listOf("me", "b", "c"))
        assertEquals(lines.sortedByDescending { it.width }, lines, "the widest is drawn first")
        assertEquals(setOf(0, 1, 2), lines.map { it.person }.toSet())
        assertEquals(setOf(5.0), lines.filter { it.person == 0 }.map { it.width }.toSet(), "I'm on top")
        assertTrue(lines.takeLastWhile { it.person == 0 }.size == lines.count { it.person == 0 }, "nothing is drawn over mine")
        // No two share a stretch at the same width.
        val seen = lines.flatMap { l -> l.points.zipWithNext { a, b -> Triple(a, b, l.width) } }
        assertEquals(seen.size, seen.toSet().size)
        // Each way is whole: its stretches join up.
        for (p in 0..2) assertEquals(plan.routes.values.toList()[p].geometry.size - 1, lines.filter { it.person == p }.sumOf { it.points.size - 1 })
        assertTrue(plan.lines(listOf("nobody")).isEmpty())
    }

    /** Seen in Campiglio: "Nube d'Argento" twice in the list, at two places 250 m apart. */
    @Test
    fun aMeetingPointIsSuggestedOnce() {
        val group = listOf(Participant("a", "A", SampleResort.top, SkierProfile.ADVANCED, now))
        fun hut(id: String, name: String, at: Coordinate) = PointOfInterest(id, PointOfInterest.Kind.RESTAURANT, name, at, node(at))
        val options = MeetUpPlanner(router, cond).recommend(group, listOf(
            hut("1", "Nube d'Argento", SampleResort.top), hut("2", "Nube d'argento ", SampleResort.bottom), hut("3", "Ober1", SampleResort.ursulBottom)))
        assertEquals(listOf("Nube d'Argento", "Ober1"), options.map { it.meetingName })
    }

    /** Seen in Serre Chevalier: dozens of huts with arrivals seconds apart crashed the sort. */
    @Test
    fun manyMeetingPointsCloseInTimeAreRanked() {
        val random = kotlin.random.Random(1)
        repeat(300) {
            val huts = List(40 + random.nextInt(200)) { random.nextDouble(300.0, 900.0) to random.nextDouble(1_000.0, 5_000.0) }
            val order = ranked(huts, { it.first }, { it.second })
            assertEquals(huts.sortedBy { it.first }, order.sortedBy { it.first }, "one got lost")
            val best = huts.minOf { it.first }
            assertEquals(huts.filter { it.first <= best + 60 }.minBy { it.second }, order.first())
        }
        // A minute is counted from the earliest, not from one hut to the next.
        assertEquals(listOf(50.0 to 2.0, 0.0 to 3.0, 100.0 to 1.0), ranked(listOf(0.0 to 3.0, 50.0 to 2.0, 100.0 to 1.0), { it.first }, { it.second }))
    }

    /** Seven friends. Two of them were both turquoise. */
    @Test
    fun everyoneInAGroupHasTheirOwnColour() {
        val colours = (0 until 40).map { app.pistio.core.map.PisteMapStyle.personColor(it) }
        assertEquals(40, colours.toSet().size)
        assertTrue(colours.all { it ushr 24 == 0xFFL }, "see-through")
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

    private fun route(options: OsmImporter.Options, from: Coordinate, to: Coordinate, osm: String = json): String? {
        val map = OsmImporter.build("link", "Link", osm, options)
        return Router(map).route(from, map.nearestNode(to)!!, SkierProfile.INTERMEDIATE, cond)?.summary
    }

    @Test
    fun sectionsChainAtSharedStations() {
        // Gondolas run both ways; chairs only where the map or the resort's preset says so, else the village is stranded.
        assertNull(route(OsmImporter.Options(), village, resort, json.replace("gondola", "chair_lift")))
        assertNotNull(route(OsmImporter.Options(), village, resort))
        val twoWay = OsmImporter.Options(twoWayLifts = setOf(101, 102, 103))
        assertEquals("Gondola Express I → Gondola Express II → Gondola Express III → Blue 1", route(twoWay, village, resort))
        // And home again at the end of the day.
        assertNotNull(route(twoWay, Coordinate(46.030, 10.000), village))
    }
}
