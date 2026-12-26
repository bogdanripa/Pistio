package app.pistio.core

import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.map.LiftType
import app.pistio.core.map.MapWay
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.WayType
import app.pistio.core.routing.Itinerary
import app.pistio.core.routing.LegKind
import app.pistio.core.routing.Route
import app.pistio.core.routing.RouteStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ItineraryTest {
    private val ways = mutableMapOf<String, MapWay>()
    private val steps = mutableListOf<RouteStep>()
    private var index = 0

    private fun add(id: String, type: WayType, title: String, metres: Double, seconds: Double,
                    difficulty: PisteDifficulty? = null, lift: LiftType? = null, named: Boolean = true, ref: String? = null,
                    name: String? = if (named) title else null) {
        ways[id] = MapWay(id, type, difficulty, lift, name = name, ref = ref, geometry = emptyList())
        steps += RouteStep(id, title, type, metres, seconds, Coordinate(0.0, 0.0), startIndex = index, endIndex = index + 1)
        index += 1
    }

    private fun route() = Route(steps.toList(), steps.sumOf { it.duration }, steps.sumOf { it.distance },
        List(index + 1) { Coordinate(46.0 + it * 0.001, 10.0) }, destinationNode = 0)

    /** Bogdan's route to Rifugio Alpe Daolasa (build 4), as the map has it: numbers and names apart. */
    private fun daolasa() {
        add("g37", WayType.LIFT, "Gondola 37 Spinale", 2400.0, 600.0, lift = LiftType.GONDOLA, ref = "37", name = "Spinale")
        add("w1", WayType.CONNECTOR, "Walk", 16.0, 15.0)
        add("u1", WayType.PISTE, "Blue slope", 12.0, 5.0, PisteDifficulty.EASY, named = false)
        add("b73", WayType.PISTE, "Blue 73 Spinale", 900.0, 120.0, PisteDifficulty.EASY, ref = "73", name = "Spinale")
        add("r73", WayType.PISTE, "Red 73 Spinale", 700.0, 80.0, PisteDifficulty.INTERMEDIATE, ref = "73", name = "Spinale")
        add("w3", WayType.CONNECTOR, "Walk", 140.0, 90.0)
        add("r77", WayType.PISTE, "Red 77 Fortini", 800.0, 90.0, PisteDifficulty.INTERMEDIATE, ref = "77", name = "Fortini")
        add("u2", WayType.PISTE, "Blue slope", 57.0, 10.0, PisteDifficulty.EASY, named = false)
        add("w2", WayType.CONNECTOR, "Walk", 66.0, 50.0)
        add("g32", WayType.LIFT, "Gondola 32 Fortini Express", 1800.0, 480.0, lift = LiftType.GONDOLA, ref = "32", name = "Fortini Express")
        add("b50", WayType.PISTE, "Blue 50 Pradalago facile", 1200.0, 150.0, PisteDifficulty.EASY, ref = "50", name = "Pradalago facile")
    }

    @Test
    fun readsLikeBogdansExample() {
        daolasa()
        val legs = Itinerary.legs(route(), ways)
        assertEquals(listOf(
            "Take gondola 37 Spinale",
            "Ski blue/red 73 Spinale",
            "Ski red 77 Fortini",
            "Take gondola 32 Fortini Express",
            "Ski blue 50 Pradalago facile",
        ), legs.map { it.title })
        assertEquals(listOf(LegKind.RIDE, LegKind.SKI, LegKind.SKI, LegKind.RIDE, LegKind.SKI), legs.map { it.kind })
        assertEquals(PisteDifficulty.INTERMEDIATE, legs[1].difficulty)
        assertEquals(LiftType.GONDOLA, legs[0].liftType)
    }

    @Test
    fun nothingIsLostWhenMerging() {
        daolasa()
        val r = route()
        val legs = Itinerary.legs(r, ways)
        assertEquals(r.steps.toSet(), legs.flatMap { it.steps }.toSet())
        assertEquals(r.steps.size, legs.sumOf { it.steps.size })
        assertEquals(r.distance, legs.sumOf { it.distance }, 0.001)
        assertEquals(r.duration, legs.sumOf { it.duration }, 0.001)
        assertEquals(0, legs.first().startIndex)
        assertEquals(r.geometry.lastIndex, legs.last().endIndex)
    }

    @Test
    fun oneRunMappedInPiecesIsOneStep() {
        add("a", WayType.PISTE, "Blue 85 5 Laghi", 1200.0, 300.0, PisteDifficulty.EASY, ref = "85", name = "5 Laghi")
        add("b", WayType.PISTE, "Blue 85 (85) 5 Laghi", 900.0, 200.0, PisteDifficulty.EASY, ref = "85", name = "5 Laghi")
        add("c", WayType.PISTE, "Blue 85 5 Laghi", 1300.0, 300.0, PisteDifficulty.EASY, ref = "85", name = "5 Laghi")
        assertEquals("Ski blue 85 5 Laghi", Itinerary.legs(route(), ways).single().title)
    }

    @Test
    fun aFewMetresOfSlopeToTheLiftAreNotAStep() {
        add("u", WayType.PISTE, "Blue slope", 23.0, 20.0, PisteDifficulty.EASY, named = false)
        add("g", WayType.LIFT, "Gondola 55 5 Laghi", 1900.0, 420.0, lift = LiftType.GONDOLA, ref = "55", name = "5 Laghi")
        add("r", WayType.PISTE, "Red 53", 1500.0, 200.0, PisteDifficulty.INTERMEDIATE, ref = "53", name = null)
        val legs = Itinerary.legs(route(), ways)
        assertEquals(listOf("Take gondola 55 5 Laghi", "Ski red 53"), legs.map { it.title })
        assertEquals(0, legs.first().startIndex)
        assertEquals(1923.0, legs.first().distance, 0.001)
    }

    @Test
    fun aFewMetresOfANamedRunToTheLiftAreNotAStep() {
        add("s", WayType.PISTE, "Blue 85", 23.0, 20.0, PisteDifficulty.EASY, ref = "85", name = "5 Laghi")
        add("g", WayType.LIFT, "Gondola 55", 1900.0, 420.0, lift = LiftType.GONDOLA, ref = "55", name = "5 Laghi")
        add("r", WayType.PISTE, "Red 89", 1100.0, 200.0, PisteDifficulty.INTERMEDIATE, ref = "89", name = "Nambino")
        assertEquals(listOf("Take gondola 55 5 Laghi", "Ski red 89 Nambino"), Itinerary.legs(route(), ways).map { it.title })
    }

    @Test
    fun onlyALongWalkGetsALine() {
        add("b1", WayType.PISTE, "Blue 1", 500.0, 60.0, PisteDifficulty.EASY, ref = "1", name = null)
        add("w", WayType.CONNECTOR, "Walk", 200.0, 160.0)
        add("b2", WayType.PISTE, "Blue 2", 500.0, 60.0, PisteDifficulty.EASY, ref = "2", name = null)
        val legs = Itinerary.legs(route(), ways)
        assertEquals(listOf("Ski blue 1", "Ski blue 2"), legs.map { it.title })
        assertEquals(700.0, legs[0].distance, 0.001)

        steps.clear()
        add("b1", WayType.PISTE, "Blue 1", 500.0, 60.0, PisteDifficulty.EASY, ref = "1", name = null)
        add("w", WayType.CONNECTOR, "Walk", 600.0, 480.0)
        add("b2", WayType.PISTE, "Blue 2", 500.0, 60.0, PisteDifficulty.EASY, ref = "2", name = null)
        assertEquals(listOf("Ski blue 1", "Walk", "Ski blue 2"), Itinerary.legs(route(), ways).map { it.title })
    }

    @Test
    fun aWalkBeforeTheFirstRunJoinsIt() {
        add("w", WayType.CONNECTOR, "Walk", 120.0, 90.0)
        add("r", WayType.PISTE, "Red 53", 1500.0, 200.0, PisteDifficulty.INTERMEDIATE, ref = "53", name = null)
        assertEquals("Ski red 53", Itinerary.legs(route(), ways).single().title)
    }

    @Test
    fun aLongUnnamedSlopeBetweenLiftsGetsItsColour() {
        add("g1", WayType.LIFT, "Chair 1", 900.0, 300.0, lift = LiftType.CHAIR_LIFT, ref = "1", name = null)
        add("u", WayType.PISTE, "Red slope", 600.0, 90.0, PisteDifficulty.INTERMEDIATE, named = false)
        add("g2", WayType.LIFT, "Drag 2", 400.0, 200.0, lift = LiftType.T_BAR, ref = "2", name = "Baby")
        assertEquals(listOf("Take chairlift 1", "Ski red towards drag lift 2 Baby", "Take drag lift 2 Baby"), Itinerary.legs(route(), ways).map { it.title })
    }

    @Test
    fun aLiftNamedAfterItsKindInTheAppsLanguageSaysItOnce() {
        add("t", WayType.LIFT, "Telescaun Dorului", 900.0, 300.0, lift = LiftType.CHAIR_LIFT, ref = "12", name = "Telescaun Dorului")
        assertEquals("Ia telescaunul 12 Dorului", Itinerary.legs(route(), ways, Speech(Lang.RO, null)).single().title)
        assertEquals("Take chairlift 12 Telescaun Dorului", Itinerary.legs(route(), ways).single().title)
    }

    @Test
    fun onlyAnUnnamedSlopeStillGetsALine() {
        add("u", WayType.PISTE, "Red slope", 90.0, 20.0, PisteDifficulty.INTERMEDIATE, named = false)
        assertEquals("Ski red", Itinerary.legs(route(), ways).single().title)
    }

    @Test
    fun nameRepeatingTheNumberOrTypeIsNotSaidTwice() {
        add("g", WayType.LIFT, "Gondola", 900.0, 300.0, lift = LiftType.GONDOLA, ref = "37", name = "Gondola Spinale")
        add("r", WayType.PISTE, "Red", 600.0, 90.0, PisteDifficulty.INTERMEDIATE, ref = "77", name = "77 Fortini")
        assertEquals(listOf("Take gondola 37 Spinale", "Ski red 77 Fortini"), Itinerary.legs(route(), ways).map { it.title })
    }

    @Test
    fun theLineIsDrawnByKindAndColour() {
        daolasa()
        val r = route()
        val segs = Itinerary.segments(r, ways)
        assertEquals(LegKind.RIDE, segs.first().kind)
        assertEquals(LegKind.SKI, segs.last().kind)
        // Blue then red within "Ski blue/red 73" are separate colours, same leg.
        val down = segs.filter { it.leg == 1 && it.kind == LegKind.SKI }.map { it.difficulty }
        assertEquals(listOf(PisteDifficulty.EASY, PisteDifficulty.INTERMEDIATE), down)
        assertEquals(r.geometry.size, segs.sumOf { it.points.size - 1 } + 1)
    }

    /** From the UI review: pieces of one slope merged, short links and the traverse folded in. */
    @Test
    fun mergesPiecesAndFoldsShortLinks() {
        add("c0", WayType.CONNECTOR, "Walk", 20.0, 4.0)
        add("l1", WayType.LIFT, "Chairlift Fortini", 900.0, 180.0, lift = LiftType.CHAIR_LIFT, name = "Fortini")
        add("c1", WayType.CONNECTOR, "Link", 15.0, 3.0)
        add("p1", WayType.PISTE, "Red 53", 400.0, 80.0, PisteDifficulty.INTERMEDIATE, ref = "53", name = null)
        add("c2", WayType.CONNECTOR, "Link", 10.0, 2.0)
        add("p2", WayType.PISTE, "Red 53", 300.0, 60.0, PisteDifficulty.INTERMEDIATE, ref = "53", name = null)
        add("c3", WayType.CONNECTOR, "Long traverse", 250.0, 50.0)
        add("p3", WayType.PISTE, "Blue 12", 500.0, 100.0, PisteDifficulty.EASY, ref = "12", name = null)
        val legs = Itinerary.legs(route(), ways)
        assertEquals(listOf("Take chairlift Fortini", "Ski red 53", "Ski blue 12"), legs.map { it.title })
        assertEquals(0, legs[0].startIndex)
        assertEquals(920.0, legs[0].distance)
        assertEquals(975.0, legs[1].distance)
        assertEquals(listOf("53"), legs[1].via)
    }

    @Test
    fun readsInRomanian() {
        daolasa()
        assertEquals(listOf("Ia gondola 37 Spinale", "Coboară pe albastră/roșie 73 Spinale", "Coboară pe roșie 77 Fortini",
            "Ia gondola 32 Fortini Express", "Coboară pe albastră 50 Pradalago facile"),
            Itinerary.legs(route(), ways, Speech.RO).map { it.title })
    }

    @Test
    fun inRomanianAnUnnamedRunSaysWhereItGoesAndUnknownColoursSayPartia() {
        add("c1", WayType.LIFT, "Chairlift 1", 900.0, 300.0, lift = LiftType.CHAIR_LIFT, ref = "1", name = null)
        add("u1", WayType.PISTE, "Red slope", 400.0, 60.0, PisteDifficulty.INTERMEDIATE, named = false)
        add("d2", WayType.LIFT, "Drag lift 2 Baby", 300.0, 200.0, lift = LiftType.DRAG_LIFT, ref = "2", name = "Baby")
        add("p9", WayType.PISTE, "Slope 9", 700.0, 90.0, null, ref = "9", name = null)
        assertEquals(listOf("Ia telescaunul 1", "Coboară pe roșie spre teleschiul 2 Baby", "Ia teleschiul 2 Baby", "Coboară pe pârtia 9"),
            Itinerary.legs(route(), ways, Speech.RO).map { it.title })
    }
}
