package app.pistio.core.live

import app.pistio.core.map.MapEdge
import app.pistio.core.map.Provenance
import app.pistio.core.map.ResortMap
import app.pistio.core.map.Villages
import app.pistio.core.map.WayType

/**
 * The slopes a resort's list says nothing about: mostly short pieces the map has without a number (a link, a second
 * way round a bend, the last metres to a lift). While the slopes they belong to are closed they'd be the brightest
 * thing on the map, so each follows what it joins: it stays open when it's connected at both ends, so you can ski onto
 * it from something open and go on from it to something open. The far end may also be a town, where a slope just stops.
 *
 * In doubt it stays open: a lift or slope with no word on it that day counts as running, and a piece that has nothing
 * to do with a closed slope or lift is left alone. This is for drawing only: routes go by the closed slopes and lifts.
 */
internal object LoosePieces {
    /** This close (m) to a lift's station, a slope passing by is at it. */
    private const val PASSES_STATION = 40.0
    /** Further than this (m) across from where a slope ends, it doesn't connect to what's there. */
    private const val WALK = 200.0

    /** The unlisted slopes of [map] to draw as closed, when [closed] are and the resort's list has [listed]. */
    fun closed(map: ResortMap, listed: Set<String>, closed: Set<String>): Set<String> {
        if (closed.none { it in listed }) return emptySet()
        val loose = map.ways.values
            .filter { it.type == WayType.PISTE && it.id !in listed && it.id !in closed && !it.closedForGood }
            .mapTo(LinkedHashSet()) { it.id }
        if (loose.isEmpty()) return emptySet()

        // The map links a station with every slope passing within a walk of it. That doesn't connect a piece in its
        // middle, unless it's right there.
        val stations = HashSet<Int>()
        val middles = HashSet<Int>()
        val ends = HashSet<Int>()
        for (e in map.edges) {
            val way = map.ways[e.wayId] ?: continue
            if (way.type == WayType.CONNECTOR || way.closedForGood) continue
            for (n in listOf(e.from, e.to)) {
                if (way.isLift) stations += n
                val middle = e.wayId in loose && map.nodes[n] != way.geometry.firstOrNull() && map.nodes[n] != way.geometry.lastOrNull()
                if (middle) middles += n else ends += n
            }
        }
        middles -= ends

        val from = HashMap<Int, MutableList<MapEdge>>()
        val to = HashMap<Int, MutableList<MapEdge>>()
        val pieces = mutableListOf<MapEdge>()
        val reached = HashSet<Int>() // you can be here, coming from something open
        val leads = HashSet<Int>() // from here you get to something open
        val shut = HashSet<Int>() // on something closed
        val goesOn = HashSet<Int>() // a slope goes on from here, open or not
        for (e in map.edges) {
            val way = map.ways[e.wayId] ?: continue
            if (way.closedForGood) continue
            if (e.wayId in loose || way.type == WayType.CONNECTOR && e.wayId !in closed) {
                if (way.type == WayType.CONNECTOR && e.length > PASSES_STATION &&
                    (e.from in middles && e.to in stations || e.to in middles && e.from in stations)) continue
                from.getOrPut(e.from) { mutableListOf() } += e
                to.getOrPut(e.to) { mutableListOf() } += e
                if (e.wayId in loose) pieces += e
            } else if (e.wayId in closed) {
                shut += e.from; shut += e.to
            } else {
                reached += e.to
                leads += e.from
                if (!way.isLift) { reached += e.from; leads += e.to }
            }
            if (!way.isLift) goesOn += e.from
        }
        // A slope that ends in town.
        for (e in pieces) {
            if (e.to !in goesOn && map.settlements.any { it.at.distanceTo(map.nodes[e.to]) <= Villages.REACH }) leads += e.to
        }

        fun walk(e: MapEdge) = if (map.ways.getValue(e.wayId).provenance == Provenance.INFERRED) e.length else 0.0
        spread(reached) { n -> from[n].orEmpty().map { it.to to walk(it) } }
        spread(leads) { n -> to[n].orEmpty().map { it.from to walk(it) } }
        spread(shut) { n -> from[n].orEmpty().map { it.to to walk(it) } + to[n].orEmpty().map { it.from to walk(it) } }
        // Most of the piece, not just its first metres: the rest would lead nowhere.
        val open = pieces.groupBy { it.wayId }.filterValues { all ->
            all.filter { it.from in reached && it.to in leads }.sumOf { it.length } >= all.sumOf { it.length } / 2
        }.keys
        val touching = pieces.filter { it.from in shut || it.to in shut }.mapTo(HashSet()) { it.wayId }
        return loose.filterTo(LinkedHashSet()) { it !in open && it in touching }
    }

    /** Adds to [nodes] everything [next] leads to from them, with the metres to walk there: up to [WALK] in one go. */
    private fun spread(nodes: MutableSet<Int>, next: (Int) -> List<Pair<Int, Double>>) {
        val walked = nodes.associateWithTo(HashMap()) { 0.0 }
        val todo = ArrayDeque(nodes)
        while (todo.isNotEmpty()) {
            val n = todo.removeFirst()
            for ((there, metres) in next(n)) {
                val total = if (metres == 0.0) 0.0 else walked.getValue(n) + metres
                if (total > WALK || total >= (walked[there] ?: Double.MAX_VALUE)) continue
                walked[there] = total
                nodes += there
                todo += there
            }
        }
    }
}
