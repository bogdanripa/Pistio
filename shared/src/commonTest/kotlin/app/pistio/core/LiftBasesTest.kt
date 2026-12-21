package app.pistio.core

import app.pistio.core.map.LiftType
import app.pistio.core.map.MapWay
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import app.pistio.core.presence.LiftBases
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LiftBasesTest {
    private fun lift(id: String, type: LiftType, from: Coordinate, toLat: Double) =
        MapWay(id, WayType.LIFT, liftType = type, geometry = listOf(from, Coordinate(toLat, from.longitude)))

    private val village = Coordinate(45.3500, 25.5500)

    private val map = ResortMap("t", "T", emptyList(), emptyList(), listOf(
        // A gondola from the village, and a chairlift from the same station 40 m away: one fence.
        lift("gondola", LiftType.GONDOLA, village, 45.37),
        lift("chair1", LiftType.CHAIR_LIFT, Coordinate(45.3503, 25.5502), 45.36),
        // A chairlift up the mountain, 3 km away.
        lift("chair2", LiftType.CHAIR_LIFT, Coordinate(45.3770, 25.5500), 45.39),
        // A drag lift 1 km from the village.
        lift("drag", LiftType.T_BAR, Coordinate(45.3590, 25.5500), 45.365),
        // A rope tow and a 50 m lift: no fences.
        lift("rope", LiftType.ROPE_TOW, Coordinate(45.3520, 25.5600), 45.36),
        lift("tiny", LiftType.CHAIR_LIFT, Coordinate(45.3400, 25.5600), 45.3404),
    ).associateBy { it.id }, attribution = "")

    @Test
    fun basesAreLiftStartsMergedAndOrdered() {
        val bases = LiftBases.of(map, village, 10)
        assertEquals(3, bases.size, "gondola+chair1 merged; rope tow and the 50 m lift skipped")
        val first = bases.first()
        assertEquals(setOf("gondola", "chair1"), first.lifts.toSet())
        assertTrue(first.main)
        assertTrue(first.center.distanceTo(village) < 1.0, "the fence is at the bottom station, not the top")
        assertEquals(listOf("drag"), bases[1].lifts)
        assertEquals(listOf("chair2"), bases[2].lifts)
        assertTrue(bases.all { it.id.startsWith(LiftBases.PREFIX) })
    }

    @Test
    fun aGondolaCountsAsTwoKilometresNearer() {
        // Standing at the drag lift: the gondola 1 km away still comes first.
        val atDrag = LiftBases.of(map, Coordinate(45.3590, 25.5500), 10)
        assertEquals("gondola", atDrag.first().lifts.first())
        // Standing at the top chairlift: it's nearest by far.
        val atTop = LiftBases.of(map, Coordinate(45.3770, 25.5500), 10)
        assertEquals(listOf("chair2"), atTop.first().lifts)
    }

    @Test
    fun capped() {
        assertEquals(2, LiftBases.of(map, village, 2).size)
        assertEquals(0, LiftBases.of(map, village, 0).size)
    }
}
