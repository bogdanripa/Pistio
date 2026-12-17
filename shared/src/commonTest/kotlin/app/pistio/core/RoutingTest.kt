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
