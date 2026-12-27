package app.pistio.core

import app.pistio.core.community.closedToday
import app.pistio.core.live.LiveBoard
import app.pistio.core.live.LoosePieces
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The pieces of slope the resort's list doesn't have: drawn closed unless they connect something open at both ends. */
class LoosePiecesTest {
    private fun map(name: String) = OsmImporter.build(name, name, javaClass.getResource("/$name-osm.json")!!.readText())
    private fun way(n: Long) = "osm-way-$n"

    private val sinaia = map("sinaia")
    private val laptici1 = way(741738625)
    /** The ways in Sinaia's own list (live-status/resorts/ska-249b71bbd0/connector.json). */
    private val slopes = listOf<Long>(741738625, 741738626, 1151935544, 1151935543, 1151935541, 741738634, 1468906880, 1468906887, 741738627,
        1153183356, 741738631, 690702589, 741738629, 1325590436, 1153182371, 1151935546, 1363144922, 1468906891, 912248675, 741738630,
        33414040, 741738633, 741738749).map(::way)
    private val lifts = listOf<Long>(29092491, 242343794, 233728068, 29092479, 1157966855, 390912030, 600678845).map(::way)
    private val listed = (slopes + lifts).toSet()
    /** 27 Dec 2026: one slope open out of 21. */
    private val openThen = setOf(laptici1, way(29092491), way(29092479), way(390912030), way(600678845))
    private val closedThen = listed - openThen

    private fun loose(map: ResortMap, listed: Set<String>) = map.ways.values.filter { it.type == WayType.PISTE && it.id !in listed }.map { it.id }.toSet()

    @Test
    fun aPieceBetweenClosedSlopesIsClosed() {
        val closed = LoosePieces.closed(sinaia, listed, closedThen)
        // Around 2 and 5, under 14 and 15, by lift 5 (closed), from 18 to 19: nothing open at one end or both.
        val beside = listOf<Long>(1468906877, 1468906876, 1468906878, 1468906879, 1468906881, 1468906882, 1468906884, 1468906888).map(::way)
        assertEquals(emptySet(), beside.toSet() - closed)
    }

    @Test
    fun aLinkBetweenOpenOnesStaysOpen() {
        val closed = LoosePieces.closed(sinaia, listed, closedThen)
        // From lift 8 to the 2000 m station, from slope 18 to the drag lift, and from the gondola to the cable car.
        for (id in listOf(way(1468906886), way(1151935545), way(1487307800))) assertTrue(id in loose(sinaia, listed) && id !in closed, id)
    }

    @Test
    fun oneOpenEndIsNotEnough() {
        // With 2 closed its two short cuts are too, and one closed slope elsewhere changes nothing.
        val two = setOf(way(741738631), way(690702589))
        assertTrue(LoosePieces.closed(sinaia, listed, two).containsAll(listOf(way(1468906876), way(1468906881))))
        // 2 to 5: with 5 closed it has nowhere to go, with 5 open it does.
        assertTrue(way(1468906877) in LoosePieces.closed(sinaia, listed, setOf(way(741738749))))
        assertTrue(way(1468906877) !in LoosePieces.closed(sinaia, listed, setOf(way(741738633))))
    }

    @Test
    fun aSlopeMayEndInTown() {
        // Ischgl's 60 has ways off it down to Compatsch and Laret, where they just stop.
        val ischgl = map("ischgl")
        val sixty = way(681240971)
        val toTown = setOf(way(645467073), way(645467070))
        val list = ischgl.ways.values.filter { it.type != WayType.CONNECTOR && it.id !in toTown }.map { it.id }.toSet()
        assertEquals(emptySet(), LoosePieces.closed(ischgl, list, list - sixty) intersect toTown)
        assertEquals(toTown, LoosePieces.closed(ischgl, list, list))
    }

    @Test
    fun withNothingClosedNothingChanges() {
        assertEquals(emptySet(), LoosePieces.closed(sinaia, listed, emptySet()))
        assertEquals(emptySet(), LoosePieces.closed(sinaia, emptySet(), closedThen))
    }

    @Test
    fun noRouteBetweenOpenPlacesTakesAClosedPiece() {
        val closed = LoosePieces.closed(sinaia, listed, closedThen)
        val router = Router(sinaia)
        val conditions = RoutingConditions(0.0).copy(closedWays = closedThen)
        val ends = sinaia.edges.filter { it.wayId in openThen }.groupBy { it.wayId }.values.flatMap { listOf(it.first().from, it.last().to) }.distinct()
        var routes = 0
        for (a in ends) for (b in ends) if (a != b) {
            val route = router.route(sinaia.nodes[a], b, SkierProfile.INTERMEDIATE, conditions) ?: continue
            routes++
            assertEquals(emptyList(), route.steps.filter { it.wayId in closed }.map { it.title })
        }
        assertTrue(routes > 20, "$routes")
    }

    @Test
    fun theMapFollowsTheResortsListOnlyWhileItSaysSo() {
        val now = 1_798_360_000.0
        fun item(id: String) = """{"id":"$id","name":"$id","kind":"${if (id in lifts) "lift" else "slope"}","ways":["$id"],""" +
            if (id in openThen) """"status":"open"}""" else """"status":"closed","closedUntil":${now + 3600}}"""
        val board = assertNotNull(LiveBoard.parse("""{"area":"sinaia","now":$now,"read":true,"status":{"source":"https://x","thirdParty":null,
            "updatedAt":$now,"checkedAt":$now,"stale":false,"tz":"UTC","hours":null,"items":[${listed.joinToString { item(it) }}]}}"""))
        val drawn = sinaia.closedToday(emptyList(), now, board)
        assertEquals(sinaia.closedWays + closedThen + LoosePieces.closed(sinaia, listed, sinaia.closedWays + closedThen), drawn)
        assertTrue(way(1468906877) in drawn)
        // The count is the resort's own.
        assertEquals(1 to 23, board.items.filter { !it.isLift }.let { all -> all.count { it.ways.single() !in board.closedWays(now) } to all.size })
        assertEquals(sinaia.closedWays, sinaia.closedToday(emptyList(), now + 4000, board))
        assertEquals(sinaia.closedWays, sinaia.closedToday(emptyList(), now))
    }
}
