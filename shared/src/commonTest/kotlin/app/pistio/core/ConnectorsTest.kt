package app.pistio.core

import app.pistio.core.map.MapEdge
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Connectors: skied or walked, which way they run, and the links between slopes the map doesn't draw. */
class ConnectorsTest {
    // A chairlift up the middle; slope 1 down beside it (starting at the top, ending at the bottom); slope 2 passing
    // the top station a little way down the lift's line; slope 3 passing beside the bottom station.
    // Slope 4 ends on slope 5, where slope 6 starts; slope 4 passes 39 m from where slope 6 starts.
    // Then two mapped connections: a footpath and a one-way groomed track.
    private val json = """
    {"elements":[
      {"type":"node","id":1,"lat":45.000,"lon":25.000},
      {"type":"node","id":2,"lat":45.010,"lon":25.000},
      {"type":"node","id":10,"lat":45.0098,"lon":25.0004},
      {"type":"node","id":11,"lat":45.005,"lon":25.0006},
      {"type":"node","id":12,"lat":45.0002,"lon":25.0004},
      {"type":"node","id":20,"lat":45.013,"lon":25.003},
      {"type":"node","id":21,"lat":45.008,"lon":25.0004},
      {"type":"node","id":22,"lat":45.004,"lon":25.004},
      {"type":"node","id":30,"lat":45.003,"lon":25.002},
      {"type":"node","id":31,"lat":45.0000,"lon":25.002},
      {"type":"node","id":32,"lat":44.997,"lon":25.002},
      {"type":"node","id":40,"lat":45.020,"lon":25.020},
      {"type":"node","id":41,"lat":45.015,"lon":25.020},
      {"type":"node","id":42,"lat":45.010,"lon":25.020},
      {"type":"node","id":50,"lat":45.018,"lon":25.022},
      {"type":"node","id":51,"lat":45.015,"lon":25.0205},
      {"type":"node","id":52,"lat":45.012,"lon":25.021},
      {"type":"node","id":53,"lat":45.005,"lon":25.025},
      {"type":"node","id":60,"lat":45.030,"lon":25.030},
      {"type":"node","id":61,"lat":45.031,"lon":25.030},
      {"type":"node","id":62,"lat":45.032,"lon":25.030},
      {"type":"way","id":100,"nodes":[1,2],"tags":{"aerialway":"chair_lift","name":"Up"}},
      {"type":"way","id":101,"nodes":[10,11,12],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"1"}},
      {"type":"way","id":102,"nodes":[20,21,22],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"2"}},
      {"type":"way","id":103,"nodes":[30,31,32],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"3"}},
      {"type":"way","id":104,"nodes":[40,41,42],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"4"}},
      {"type":"way","id":105,"nodes":[50,51,52],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"5"}},
      {"type":"way","id":106,"nodes":[51,53],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"6"}},
      {"type":"way","id":107,"nodes":[60,61],"tags":{"piste:type":"connection","highway":"footway"}},
      {"type":"way","id":108,"nodes":[61,62],"tags":{"piste:type":"connection","piste:grooming":"classic","oneway":"yes"}}
    ]}
    """
    private val map = OsmImporter.build("t", "T", json)

    @Test
    fun aMappersClosedTagClosesASlopeButNeverALift() {
        val tagged = OsmImporter.build("t", "T", json.replace("\"name\":\"Up\"", "\"name\":\"Up\",\"piste:status\":\"closed\"")
            .replace("\"ref\":\"3\"", "\"ref\":\"3\",\"piste:status\":\"closed\""))
        assertEquals(setOf("osm-way-103"), tagged.closedWays)
    }

    private fun node(lat: Double, lon: Double) = map.nearestNode(Coordinate(lat, lon))!!
    private fun connectors(from: Int, to: Int): List<Pair<MapEdge, Boolean>> =
        map.edges.filter { it.from == from && it.to == to && map.ways.getValue(it.wayId).type == WayType.CONNECTOR }
            .map { it to map.ways.getValue(it.wayId).walkOnly }

    private val bottom get() = node(45.000, 25.000)
    private val top get() = node(45.010, 25.000)

    @Test
    fun stationAreasCanBeCrossedBothWaysTheWayBackOnFoot() {
        // Slope 3 passes beside the bottom station: skied in, walked out.
        val beside = node(45.0000, 25.002)
        assertEquals(listOf(false), connectors(beside, bottom).map { it.second })
        assertEquals(listOf(true), connectors(bottom, beside).map { it.second })
        // Slope 1 starts at the top and ends at the bottom: level with each station, so on foot both ways too.
        assertEquals(listOf(true), connectors(node(45.0098, 25.0004), top).map { it.second })
        assertEquals(listOf(true), connectors(bottom, node(45.0002, 25.0004)).map { it.second })
    }

    @Test
    fun nobodyWalksUpTheSlopeTheLiftServes() {
        // Slope 2 passes 220 m down the lift's line from the top: ski there from the top, but don't walk up it.
        val below = node(45.008, 25.0004)
        assertTrue(connectors(top, below).isNotEmpty())
        assertTrue(connectors(below, top).isEmpty())
        // So from the bottom, the way to the top is still the lift.
        val r = assertNotNull(Router(map).route(Coordinate(45.0, 25.0), top, SkierProfile.ADVANCED, RoutingConditions(0.0)))
        assertTrue(r.steps.any { it.type == WayType.LIFT }, r.summary)
    }

    @Test
    fun aRunCanBeJoinedAtItsStartFromASlopeAlongside() {
        // Slope 6 starts on slope 5; slope 4 passes 39 m away without touching either.
        val from4 = node(45.015, 25.020)
        val start6 = node(45.015, 25.0205)
        assertEquals(1, connectors(from4, start6).size)
        val r = assertNotNull(Router(map).route(map.nodes[node(45.020, 25.020)], node(45.005, 25.025), SkierProfile.ADVANCED, RoutingConditions(0.0)))
        assertEquals("Blue 4 → Blue 6", r.summary)
    }

    @Test
    fun mappedConnectionsKeepTheirTags() {
        val foot = map.ways.getValue("osm-way-107")
        assertTrue(foot.walkOnly)
        assertTrue(foot.bidirectional)
        val track = map.ways.getValue("osm-way-108")
        assertFalse(track.walkOnly) // groomed: skied
        assertFalse(track.bidirectional) // oneway=yes
        assertNull(map.edges.firstOrNull { it.wayId == track.id && it.from == node(45.032, 25.030) })
    }

    @Test
    fun skiableConnectorsAreSkiedFootpathsWalked() {
        val router = Router(map)
        val c = RoutingConditions(0.0)
        val walk = map.edges.first { it.wayId == "osm-way-107" }
        val ski = map.edges.first { it.wayId == "osm-way-108" }
        val p = SkierProfile.ADVANCED
        assertEquals(walk.length / Router.CONNECTOR_SPEED, router.edgeCost(walk, p, c, 0.0)!!, 1e-6)
        assertEquals(ski.length / (p.cruisingSpeed * SkierProfile.CONNECTOR_SKI_FACTOR), router.edgeCost(ski, p, c, 0.0)!!, 1e-6)
        // Never slower than walking, whatever the level.
        assertTrue(SkierProfile.BEGINNER.skateSpeed >= Router.CONNECTOR_SPEED)
        assertTrue(SkierProfile.BEGINNER.skateSpeed <= SkierProfile.INTERMEDIATE.skateSpeed)
        assertTrue(SkierProfile.INTERMEDIATE.skateSpeed < SkierProfile.ADVANCED.skateSpeed)
    }

    @Suppress("unused")
    private fun ResortMap.dump() = edges.joinToString("\n") { "${it.from}->${it.to} ${it.wayId} ${ways.getValue(it.wayId).walkOnly}" }
}
