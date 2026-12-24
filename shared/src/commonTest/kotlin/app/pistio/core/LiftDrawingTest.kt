package app.pistio.core

import app.pistio.core.map.OsmImporter
import app.pistio.core.map.ResortMap
import app.pistio.core.routing.Itinerary
import app.pistio.core.routing.Route
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Lifts and villages as OpenStreetMap really has them: drawn upside down, in sections, or on two sides of a town. */
class LiftDrawingTest {
    private val nodes = mutableListOf<String>()
    private val ways = mutableListOf<String>()

    private fun node(id: Int, lat: Double, lon: Double, tags: String = "") { nodes += """{"type":"node","id":$id,"lat":$lat,"lon":$lon,"tags":{$tags}}""" }
    private fun way(id: Int, tags: String, vararg refs: Int) { ways += """{"type":"way","id":$id,"nodes":[${refs.joinToString()}],"tags":{$tags}}""" }
    private fun slope(id: Int, ref: String, vararg refs: Int) = way(id, """"piste:type":"downhill","piste:difficulty":"easy","piste:ref":"$ref"""", *refs)
    private fun map(): ResortMap = OsmImporter.build("t", "T", """{"elements":[${(nodes + ways).joinToString()}]}""")

    private fun ResortMap.route(from: Coordinate, to: Coordinate): Route? =
        Router(this).route(from, nearestNode(to)!!, SkierProfile.INTERMEDIATE, RoutingConditions(1_800_000_000.0))

    private val base = Coordinate(46.000, 10.000)
    private val top = Coordinate(46.020, 10.000)

    private fun hill() {
        node(1, base.latitude, base.longitude)
        node(2, top.latitude, top.longitude)
        node(3, 46.010, 10.004)
    }

    @Test
    fun aLiftDrawnFromTheTopDownStillGoesUp() {
        hill()
        way(10, """"aerialway":"chair_lift","name":"Upside down"""", 2, 1)
        slope(20, "1", 2, 3, 1)
        val m = map()
        assertEquals(base, m.ways.getValue("osm-way-10").geometry.first())
        assertEquals("Take chairlift Upside down", Itinerary.legs(assertNotNull(m.route(base, top)), m.ways).single().title)
    }

    @Test
    fun aLiftDrawnUpwardsStaysAsItIs() {
        hill()
        way(10, """"aerialway":"chair_lift","name":"Up"""", 1, 2)
        slope(20, "1", 2, 3, 1)
        assertEquals(base, map().ways.getValue("osm-way-10").geometry.first())
    }

    @Test
    fun aGondolaInTwoSectionsIsBoardedOnceAndSharesItsRideTime() {
        hill()
        val both = """"aerialway":"gondola","ref":"A1","aerialway:duration":"12""""
        way(10, """$both,"name":"Silver I"""", 1, 4)
        way(11, """$both,"name":"Silver II"""", 4, 2)
        node(4, 46.010, 10.000)
        slope(20, "1", 2, 3, 1)
        val m = map()
        val route = assertNotNull(m.route(base, top))
        assertEquals("Take gondola A1 Silver", Itinerary.legs(route, m.ways).single().title)
        assertEquals(12 * 60.0, listOf(10, 11).sumOf { m.ways.getValue("osm-way-$it").rideTime!! }, 1.0)
        assertEquals(listOf(false, true), route.steps.map { it.stayOn })
    }

    @Test
    fun aCabinTakesPeopleDownAChairDoesNot() {
        hill()
        way(10, """"aerialway":"gondola","name":"Cabin"""", 1, 2)
        // A slope up there, but none to the village.
        node(5, 46.018, 10.010)
        slope(20, "1", 2, 5)
        val m = map()
        assertEquals("Take gondola Cabin down", Itinerary.legs(assertNotNull(m.route(top, base)), m.ways).single().title)
        ways[0] = ways[0].replace("gondola", "chair_lift")
        assertNull(map().route(top, base))
    }

    @Test
    fun twoSidesOfATownAreAWalkApart() {
        hill()
        way(10, """"aerialway":"chair_lift","name":"East"""", 1, 2)
        slope(20, "1", 2, 3, 1)
        // Across the river, 600 m away: its own lift and slope.
        node(6, 46.000, 9.9922)
        node(7, 46.020, 9.980)
        node(8, 46.010, 9.984)
        way(11, """"aerialway":"chair_lift","name":"West"""", 6, 7)
        slope(21, "2", 7, 8, 6)
        val m = map()
        val legs = Itinerary.legs(assertNotNull(m.route(top, Coordinate(46.020, 9.980))), m.ways)
        assertEquals(listOf("Ski blue 1", "Walk", "Take chairlift West"), legs.map { it.title })
        assertTrue(legs[1].duration > 600 / 1.7, "in ski boots, through streets")
    }

    @Test
    fun aNameThatRepeatsItsNumberIsReadOnce() {
        hill()
        way(10, """"aerialway":"chair_lift","name":"Up"""", 1, 2)
        way(20, """"piste:type":"downhill","piste:difficulty":"easy","ref":"1","name":"1 Village run"""", 2, 3, 1)
        assertEquals("Blue 1 Village run", map().ways.getValue("osm-way-20").displayName)
    }
}
