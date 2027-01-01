package app.pistio.core

import app.pistio.core.guidance.ManeuverBuilder
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.Villages
import app.pistio.core.map.WayType
import app.pistio.core.routing.Participant
import app.pistio.core.routing.MeetUpPlanner
import app.pistio.core.routing.Itinerary
import app.pistio.core.routing.LegKind
import app.pistio.core.routing.Route
import app.pistio.core.routing.RouteStep
import app.pistio.core.routing.RoutePreferences
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import app.pistio.core.routing.Sport
import app.pistio.core.voice.VoiceCommands
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Trips in Ischgl/Samnaun as people who ski there do them, checked against the resort's own piste map (2026/27). */
class RealTripsTest {
    private companion object {
        val map = OsmImporter.build("ischgl", "Ischgl", RealTripsTest::class.java.getResource("/ischgl-osm.json")!!.readText())
        val router = Router(map)
        val skier = RoutePreferences.INTERMEDIATE.applyTo(SkierProfile.INTERMEDIATE)
        val open = RoutingConditions(1_800_000_000.0)
        val valleys by lazy {
            OsmImporter.build("3v", "Les 3 Vallées", java.util.zip.GZIPInputStream(RealTripsTest::class.java.getResourceAsStream("/3vallees-osm.json.gz")!!).bufferedReader().readText())
        }
    }

    /** Schatzi, the bar at the bottom of the slope, where the Silvrettabahn starts. */
    private val schatzi = Coordinate(47.01304, 10.29362)

    private fun lift(name: String) = map.ways.values.first { it.isLift && name in it.displayName }
    private fun bottom(name: String) = lift(name).geometry.first()

    /**
     * Sinaia, from the bottom of chair 12 to a bar 350 m away and 34 m up. Bogdan, 2026-12-24: "walking is fine ONLY if
     * its flat". So it's up the chair and down 15 and 17, for beginners too.
     */
    @Test
    fun nobodyIsSentUphillOnFoot() {
        val sinaia = OsmImporter.build("sinaia", "Sinaia", RealTripsTest::class.java.getResource("/sinaia-osm.json")!!.readText())
        assertTrue(sinaia.elevation.measured)
        val from = sinaia.ways.values.first { it.isLift && "Dorului" in it.displayName }.geometry.first()
        val bar = sinaia.nearestNode(Coordinate(45.3594573, 25.4822841))!!
        for (p in listOf(RoutePreferences.BEGINNER.applyTo(SkierProfile.BEGINNER), skier, RoutePreferences.ADVANCED.applyTo(SkierProfile.ADVANCED))) {
            val route = Router(sinaia).options(from, null, bar, p, open).first()
            assertEquals(listOf("12", "15", "17"), route.steps.filter { it.type != WayType.CONNECTOR }.mapNotNull { sinaia.ways.getValue(it.wayId).ref }.distinct())
            assertTrue(route.steps.filter { it.type == WayType.CONNECTOR }.sumOf { it.distance } < 60)
        }
    }

    /** Chalet Kaya in Les Menuires to Le Chalet de Pierres in Courchevel, greens on "rather not". Bogdan, 2026-12-24: "thats how i'd go". */
    @Test
    fun kayaToChaletDePierres() {
        val to = valleys.nearestNode(Coordinate(45.4088637, 6.629398))!!
        val route = Router(valleys).options(Coordinate(45.3142, 6.544), null, to, skier, open).first()
        val titles = Itinerary.legs(route, valleys.ways).map { it.title }
        assertEquals(listOf("Boyes", "Bruyères", "Venturon", "Bouvreuil", "Mures Rouges", "Ours", "Pas du Lac", "Combe de la Saulire", "Renards", "Petit Lac", "Biollay"),
            listOf("Boyes", "Bruyères", "Venturon", "Bouvreuil", "Mures Rouges", "Ours", "Truite", "Pas du Lac", "Combe de la Saulire", "Renards", "Petit Lac", "Biollay")
                .filter { n -> titles.any { n.lowercase() in it.lowercase() } }, titles.toString())
        assertTrue(route.duration in 55 * 60.0..70 * 60.0, "${route.duration / 60} min")
    }

    /** The same trip for the same level: a snowboarder is kept off greens a skier takes, and it costs the boarder little. */
    @Test
    fun skisAndSnowboardGoTheirOwnWay() {
        val to = valleys.nearestNode(Coordinate(45.4088637, 6.629398))!!
        fun route(s: Sport) = Router(valleys).options(Coordinate(45.3142, 6.544), null, to,
            RoutePreferences.INTERMEDIATE.on(s).applyTo(SkierProfile.INTERMEDIATE), open).first()
        fun greens(r: Route) = r.steps.filter { valleys.ways[it.wayId]?.difficulty == PisteDifficulty.NOVICE }.sumOf { it.distance }
        val ski = route(Sport.SKI); val board = route(Sport.SNOWBOARD)
        assertTrue(greens(board) < greens(ski))
        assertTrue(ski.duration <= board.duration && board.duration < ski.duration + 10 * 60)
    }

    /**
     * And back. Not 270 m on foot, 6 m up, to chairlift Biollay: "I would never do this. 99% of the time skiers go down,
     * not up. you go up only as a last resort" (Bogdan, 2026-12-24). Down the green to the gondola, though greens are "rather not".
     */
    @Test
    fun chaletDePierresToKayaStartsDownhill() {
        val all = Router(valleys).options(Coordinate(45.4088637, 6.629398), null, valleys.nearestNode(Coordinate(45.3142, 6.544))!!, skier, open)
        val titles = Itinerary.legs(all.first(), valleys.ways).map { it.title }
        assertTrue("green Verdons" in titles[0] && "Verdons" in titles[1] && "Vizelle" in titles[2], titles.toString())
        for (r in all) assertTrue(Itinerary.legs(r, valleys.ways).none { "Biollay" in it.title || "rope tow" in it.title })
    }

    /** In Mayrhofen, under the Penkenbahn's cable 1.4 km from its station: nobody gets on up there. */
    @Test
    fun aGondolaIsntBoardedUnderItsCable() {
        val mayrhofen = OsmImporter.build("mayrhofen", "Mayrhofen", RealTripsTest::class.java.getResource("/mayrhofen-osm.json")!!.readText())
        val top = mayrhofen.ways.values.first { it.isLift && "Rastkogel" in it.displayName }.geometry.last()
        val route = Router(mayrhofen).route(Coordinate(47.1640, 11.8420), mayrhofen.nearestNode(top)!!, skier, open)!!
        val first = route.steps.first { it.type == WayType.LIFT }
        val station = mayrhofen.ways.getValue(first.wayId).geometry.first()
        assertTrue(mayrhofen.nodes[first.startNode].distanceTo(station) < 50 && first.wait > 0, first.toString())
    }

    /** One of them has stopped on a black above their level: the group still gets a place everyone can reach. */
    @Test
    fun aFriendOnASlopeAboveTheirLevelStillMeets() {
        val mayrhofen = OsmImporter.build("mayrhofen", "Mayrhofen", RealTripsTest::class.java.getResource("/mayrhofen-osm.json")!!.readText())
        val onBlack = Participant("b", "Mihai", Coordinate(47.1573633, 11.860336), SkierProfile.INTERMEDIATE, 0.0)
        val group = listOf(Participant("a", "Ana", Coordinate(47.1640, 11.8420), SkierProfile.ADVANCED, 0.0), onBlack)
        val best = MeetUpPlanner(Router(mayrhofen), open).recommend(group).first()
        assertEquals(setOf("a", "b"), best.routes.keys)
        assertEquals(emptyList(), MeetUpPlanner(Router(mayrhofen), open).plan(group, best.meetingNode, best.meetingName).unreachable)
        // Ana is up in the woods: her walk to the first lift counts, and her line starts where she stands.
        val ana = best.routes.getValue("a")
        assertTrue(ana.geometry.first().distanceTo(group[0].position) < 20 && ana.duration > 600, "${ana.duration} s")
    }

    /** The longest stretch on foot (m) after the start: walks and skates in a row. */
    private fun longestWalk(r: Route): Double {
        var now = 0.0; var most = 0.0
        for (s in r.steps) { now = if (s.type == WayType.CONNECTOR && s.wayId != RouteStep.TO_START) now + s.distance else 0.0; most = maxOf(most, now) }
        return most
    }

    /**
     * "We should only guide skiers to walk if there is really no other way. A few metres is obviously fine" (Bogdan,
     * 2027-01-01). Kaya to Le Chalet de Pierres had walks of 146 and 205 m in it, and back one of 83: none was needed.
     */
    @Test
    fun nobodyWalksWhereSlopesAndLiftsGo() {
        val kaya = Coordinate(45.3142, 6.544); val pierres = Coordinate(45.4088637, 6.629398)
        for ((a, b) in listOf(kaya to pierres, pierres to kaya)) for (r in Router(valleys).options(a, null, valleys.nearestNode(b)!!, skier, open))
            assertTrue(longestWalk(r) < 100, "${longestWalk(r)} m: ${r.summary}")
        assertTrue(longestWalk(Router(valleys).route(kaya, valleys.nearestNode(pierres)!!, skier, open)!!) <= 60)
        assertTrue(longestWalk(Router(valleys).route(pierres, valleys.nearestNode(kaya)!!, skier, open)!!) <= 60)
    }

    /** From every lift's top to every lift's bottom in Ischgl: a walk over 80 m only where the rest takes far longer, or nothing goes. */
    @Test
    fun aWalkIsTheLastResort() {
        val lifts = map.ways.values.filter { it.isLift && !it.closedForGood }
        var trips = 0; var walks = 0
        for (a in lifts) {
            val tree = router.tree(map.nearestNode(a.geometry.last())!!, skier, open)
            for (b in lifts) {
                if (a.id == b.id) continue
                val r = router.route(map.nearestNode(b.geometry.first())!!, tree, skier, open) ?: continue
                trips++
                if (longestWalk(r) > 80) walks++
            }
        }
        println("Ischgl: $walks of $trips trips have a walk over 80 m")
        assertTrue(trips > 500 && walks < trips / 10, "$walks of $trips")
    }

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
        all.first { r -> r.titles().any { it.endsWith(" down") } }.inOrder("B2", "63", "down")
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

    /** "When I said Samnaun I meant the Samnaun area": the part that's fastest from where you are, by its name. */
    @Test
    fun samnaunIsAnyOfItsParts() {
        val samnaun = VoiceCommands.parse("Take me to Samnaun", map).village!!
        assertEquals("Samnaun", samnaun.name)
        fun arriving(from: Coordinate) = samnaun.nameOf(router.nearestPart(from, null, samnaun, skier, open))
        assertEquals("Samnaun Laret", arriving(bottom("Silvrettabahn")))
        assertEquals("Samnaun Ravaisch", arriving(bottom("Twinliner")))
        assertTrue(samnaun.parts.none { it.name == "Alp Trida" }, "up on the slopes, not in the village")
    }

    /** 250 m through Ravaisch is a walk, not up the Twinliner and around the mountain for 85 minutes. */
    @Test
    fun theOtherEndOfTheVillageIsAWalk() {
        val ravaisch = Villages.find("Ravaisch", map)!!.parts.single().at
        val route = options(bottom("Twinliner"), ravaisch).single()
        assertEquals(listOf(LegKind.WALK), Itinerary.legs(route, map.ways).map { it.kind })
        assertTrue(route.duration in 120.0..600.0 && route.distance > 100, "${route.duration} s, ${route.distance} m")
    }

    @Test
    fun aPartNamedAloneIsThatPart() {
        assertEquals(listOf("Ravaisch"), VoiceCommands.parse("du-mă la Ravaisch", map).village!!.parts.map { it.name })
        assertNull(VoiceCommands.parse("take me to slope 60", map).village)
    }
}
