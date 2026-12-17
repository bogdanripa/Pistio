package app.pistio.core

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
                    difficulty: PisteDifficulty? = null, lift: LiftType? = null, named: Boolean = true, ref: String? = null) {
        ways[id] = MapWay(id, type, difficulty, lift, name = if (named) title else null, ref = ref, geometry = emptyList())
        steps += RouteStep(id, title, type, metres, seconds, Coordinate(0.0, 0.0), startIndex = index, endIndex = index + 1)
        index += 1
    }

    private fun route() = Route(steps.toList(), steps.sumOf { it.duration }, steps.sumOf { it.distance },
        List(index + 1) { Coordinate(46.0 + it * 0.001, 10.0) }, destinationNode = 0)

    /** Bogdan's route to Rifugio Alpe Daolasa on build 4. */
    private fun daolasa() {
        add("g37", WayType.LIFT, "Gondola 37", 2400.0, 600.0, lift = LiftType.GONDOLA)
        add("w1", WayType.CONNECTOR, "Walk", 16.0, 15.0)
        add("u1", WayType.PISTE, "Unnamed blue slope", 12.0, 5.0, PisteDifficulty.EASY, named = false)
        add("b73", WayType.PISTE, "Blue 73", 900.0, 120.0, PisteDifficulty.EASY)
        add("r73", WayType.PISTE, "Red 73", 700.0, 80.0, PisteDifficulty.INTERMEDIATE)
        add("r77", WayType.PISTE, "Red 77 Fortini", 800.0, 90.0, PisteDifficulty.INTERMEDIATE)
        add("u2", WayType.PISTE, "Unnamed blue slope", 57.0, 10.0, PisteDifficulty.EASY, named = false)
        add("w2", WayType.CONNECTOR, "Walk", 66.0, 50.0)
        add("g32", WayType.LIFT, "Gondola 32", 1800.0, 480.0, lift = LiftType.GONDOLA)
        add("b50", WayType.PISTE, "Blue 50", 1200.0, 150.0, PisteDifficulty.EASY)
    }

    @Test
    fun rideSkiDownRideSkiDown() {
        daolasa()
        val legs = Itinerary.legs(route(), ways)
        assertEquals(listOf(LegKind.RIDE, LegKind.SKI, LegKind.RIDE, LegKind.SKI), legs.map { it.kind })
        val down = legs[1]
        assertEquals("Ski down", down.title)
        assertEquals(listOf("Blue 73", "Red 73", "Red 77 Fortini"), down.via)
        assertEquals("Blue 73 → Red 73 → Red 77 Fortini", down.subtitle)
        assertEquals(PisteDifficulty.INTERMEDIATE, down.difficulty)
        assertEquals("Ski Blue 50", legs[3].title)
        assertEquals(LiftType.GONDOLA, legs[0].liftType)
    }

    @Test
    fun nothingIsLostWhenMerging() {
        daolasa()
        val r = route()
        val legs = Itinerary.legs(r, ways)
        assertEquals(r.steps, legs.flatMap { it.steps })
        assertEquals(r.distance, legs.sumOf { it.distance }, 0.001)
        assertEquals(r.duration, legs.sumOf { it.duration }, 0.001)
        assertEquals(0, legs.first().startIndex)
        assertEquals(r.geometry.lastIndex, legs.last().endIndex)
    }

    @Test
    fun oneRunMappedInPiecesIsNamedOnce() {
        add("a", WayType.PISTE, "Blue 85 5 Laghi", 1200.0, 300.0, PisteDifficulty.EASY, ref = "85")
        add("b", WayType.PISTE, "Blue 85 (85) 5 Laghi", 900.0, 200.0, PisteDifficulty.EASY, ref = "85")
        add("c", WayType.PISTE, "Blue 85 5 Laghi", 1300.0, 300.0, PisteDifficulty.EASY, ref = "85")
        val leg = Itinerary.legs(route(), ways).single()
        assertEquals("Ski Blue 85 5 Laghi", leg.title)
        assertEquals(listOf("Blue 85 5 Laghi"), leg.via)
    }

    @Test
    fun aFewMetresOfSlopeToTheLiftAreNotAStep() {
        add("s", WayType.PISTE, "Blue 85 5 Laghi", 23.0, 20.0, PisteDifficulty.EASY, ref = "85")
        add("g", WayType.LIFT, "Gondola 55 5 Laghi", 1900.0, 420.0, lift = LiftType.GONDOLA)
        add("r", WayType.PISTE, "Red 53", 1500.0, 200.0, PisteDifficulty.INTERMEDIATE)
        val legs = Itinerary.legs(route(), ways)
        assertEquals(listOf(LegKind.RIDE, LegKind.SKI), legs.map { it.kind })
        assertEquals(0, legs.first().startIndex)
        assertEquals(1923.0, legs.first().distance, 0.001)
    }

    @Test
    fun aLongWalkStaysItsOwnStep() {
        add("b1", WayType.PISTE, "Blue 1", 500.0, 60.0, PisteDifficulty.EASY)
        add("w", WayType.CONNECTOR, "Walk", 300.0, 240.0)
        add("b2", WayType.PISTE, "Blue 2", 500.0, 60.0, PisteDifficulty.EASY)
        val legs = Itinerary.legs(route(), ways)
        assertEquals(listOf(LegKind.SKI, LegKind.WALK, LegKind.SKI), legs.map { it.kind })
    }

    @Test
    fun aSingleSlopeIsNamedDirectly() {
        add("r", WayType.PISTE, "Red 53", 1500.0, 200.0, PisteDifficulty.INTERMEDIATE)
        val leg = Itinerary.legs(route(), ways).single()
        assertEquals("Ski Red 53", leg.title)
        assertNull(leg.subtitle)
    }

    @Test
    fun onlyAnUnnamedSlopeStillGetsALine() {
        add("u", WayType.PISTE, "Unnamed red slope", 90.0, 20.0, PisteDifficulty.INTERMEDIATE, named = false)
        assertEquals("Ski Unnamed red slope", Itinerary.legs(route(), ways).single().title)
    }

    @Test
    fun theLineIsDrawnByKindAndColour() {
        daolasa()
        val r = route()
        val segs = Itinerary.segments(r, ways)
        assertEquals(LegKind.RIDE, segs.first().kind)
        assertEquals(LegKind.SKI, segs.last().kind)
        // Blue then red within the ski-down leg are separate colours, same leg.
        val down = segs.filter { it.leg == 1 && it.kind == LegKind.SKI }.map { it.difficulty }
        assertEquals(listOf(PisteDifficulty.EASY, PisteDifficulty.INTERMEDIATE, PisteDifficulty.EASY), down)
        assertEquals(r.geometry.size, segs.sumOf { it.points.size - 1 } + 1)
    }

    /** From the UI review: pieces of one slope merged, short links folded in, a long traverse kept. */
    @Test
    fun mergesPiecesAndFoldsShortLinks() {
        add("c0", WayType.CONNECTOR, "Walk", 20.0, 4.0)
        add("l1", WayType.LIFT, "Chairlift Fortini", 900.0, 180.0, lift = LiftType.CHAIR_LIFT)
        add("c1", WayType.CONNECTOR, "Link", 15.0, 3.0)
        add("p1", WayType.PISTE, "Red 53", 400.0, 80.0, PisteDifficulty.INTERMEDIATE)
        add("c2", WayType.CONNECTOR, "Link", 10.0, 2.0)
        add("p2", WayType.PISTE, "Red 53", 300.0, 60.0, PisteDifficulty.INTERMEDIATE)
        add("c3", WayType.CONNECTOR, "Long traverse", 250.0, 50.0)
        add("p3", WayType.PISTE, "Blue 12", 500.0, 100.0, PisteDifficulty.EASY)
        val legs = Itinerary.legs(route(), ways)
        assertEquals(listOf(LegKind.RIDE, LegKind.SKI, LegKind.WALK, LegKind.SKI), legs.map { it.kind })
        assertEquals(listOf("Ski Red 53", "Ski Blue 12"), listOf(legs[1].title, legs[3].title))
        assertEquals(0, legs[0].startIndex)
        assertEquals(920.0, legs[0].distance)
        assertEquals(725.0, legs[1].distance)
        assertEquals(listOf("Red 53"), legs[1].via)
        assertEquals(250.0, legs[2].distance)
    }
}
