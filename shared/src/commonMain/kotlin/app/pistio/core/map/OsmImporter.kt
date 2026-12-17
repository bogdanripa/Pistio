package app.pistio.core.map

import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max

/**
 * Builds a [ResortMap] from OpenStreetMap data in Overpass `[out:json]` form.
 * Seed data is © OpenStreetMap contributors, ODbL: keep attribution and share-alike terms.
 */
object OsmImporter {
    const val ATTRIBUTION = "Map data © OpenStreetMap contributors (ODbL)"

    /** Overpass QL for downhill pistes, lifts, restaurants and lift stations in a box. */
    fun overpassQuery(box: BoundingBox): String {
        val b = "${box.minLatitude},${box.minLongitude},${box.maxLatitude},${box.maxLongitude}"
        return """
            [out:json][timeout:60];
            (
              way["piste:type"~"^(downhill|connection|skitour)$"]($b);
              way["aerialway"]($b);
              relation["route"="piste"]["piste:type"="downhill"]($b);
              node["amenity"~"^(restaurant|cafe|bar|fast_food)$"]($b);
              node["aerialway"="station"]($b);
            );
            (._;>;);
            out body;
        """.trimIndent()
    }

    data class Options(
        /** Max gap bridged between a slope end and another slope that don't share a node. */
        val snapRadius: Double = 40.0,
        /** Walking distance considered around lift stations (top-station exits are often long). */
        val stationRadius: Double = 250.0,
        /** How far apart one lift's top and the next lift's bottom may be and still count as one station. */
        val liftTransferRadius: Double = 120.0,
        /** OSM way ids of lifts that run both ways; see [ResortInfo.twoWayLifts]. */
        val twoWayLifts: Set<Long> = emptySet(),
    ) {
        companion object {
            /** Defaults plus whatever is known about this resort. */
            fun forResort(id: String) = Options(twoWayLifts = ResortInfo.preset(id)?.twoWayLifts.orEmpty().toSet())
        }
    }

    @Serializable
    private data class Element(
        val type: String,
        val id: Long,
        val lat: Double? = null,
        val lon: Double? = null,
        val nodes: List<Long>? = null,
        val members: List<Member>? = null,
        val tags: Map<String, String>? = null,
    )

    @Serializable
    private data class Member(val type: String, val ref: Long, val role: String? = null)

    @Serializable
    private data class Response(val elements: List<Element>)

    private val json = Json { ignoreUnknownKeys = true }

    fun build(id: String, name: String, overpassJson: String, options: Options = Options.forResort(id)): ResortMap {
        val response = json.decodeFromString(Response.serializer(), overpassJson)
        val osmNodes = HashMap<Long, Coordinate>()
        val nodeTags = HashMap<Long, Map<String, String>>()
        val rawWays = mutableListOf<Element>()
        val relations = mutableListOf<Element>()
        for (e in response.elements) {
            when (e.type) {
                "node" -> {
                    if (e.lat != null && e.lon != null) osmNodes[e.id] = Coordinate(e.lat, e.lon)
                    if (!e.tags.isNullOrEmpty()) nodeTags[e.id] = e.tags
                }
                "way" -> rawWays += e
                "relation" -> relations += e
            }
        }

        // Piste route relations often carry the name/ref that member ways lack.
        val inherited = HashMap<Long, MutableMap<String, String>>()
        for (r in relations) {
            val tags = r.tags ?: continue
            for (m in r.members.orEmpty()) if (m.type == "way") {
                val target = inherited.getOrPut(m.ref) { mutableMapOf() }
                for ((k, v) in tags) if (k !in target) target[k] = v
            }
        }

        val g = GraphBuilder()
        val ways = LinkedHashMap<String, MapWay>()
        val lifts = mutableListOf<Pair<String, List<Int>>>()
        val pistes = mutableListOf<Pair<String, List<Int>>>()

        for (w in rawWays) {
            val tags = (w.tags ?: emptyMap()).toMutableMap()
            inherited[w.id]?.let { parent ->
                for (key in listOf("name", "ref", "piste:name", "piste:ref", "piste:difficulty")) {
                    if (tags[key] == null) parent[key]?.let { tags[key] = it }
                }
            }
            val refs = w.nodes ?: continue
            val draft = wayFromTags(tags) ?: continue
            // Closed piste areas describe surfaces, not routable lines.
            if (tags["area"] == "yes" || (refs.first() == refs.last() && draft.type != WayType.LIFT)) continue
            val coords = refs.mapNotNull { osmNodes[it] }
            if (coords.size != refs.size || coords.size < 2) continue

            val wayId = "osm-way-${w.id}"
            val closed = tags["piste:status"] == "closed" || tags["disused"] == "yes"
            val way = draft.copy(
                id = wayId,
                name = tags["piste:name"] ?: tags["name"],
                ref = tags["piste:ref"] ?: tags["ref"],
                status = if (closed) OperatingStatus.CLOSED else OperatingStatus.UNKNOWN,
                geometry = coords,
                bidirectional = draft.type == WayType.CONNECTOR || tags["piste:oneway"] == "no" ||
                    (draft.type == WayType.LIFT && (w.id in options.twoWayLifts || tags["oneway"] == "no")),
                bubble = tags["aerialway:bubble"]?.let { it == "yes" },
                occupancy = tags["aerialway:occupancy"]?.toIntOrNull(),
            )
            ways[wayId] = way
            val ids = refs.map { g.node(it, osmNodes.getValue(it)) }
            for (i in 1 until ids.size) {
                val len = coords[i - 1].distanceTo(coords[i])
                g.edges += MapEdge(ids[i - 1], ids[i], wayId, len, boardsLift = way.isLift && i == 1)
                // Riding a two-way lift backwards boards at its far end.
                if (way.bidirectional) g.edges += MapEdge(ids[i], ids[i - 1], wayId, len, boardsLift = way.isLift && i == ids.size - 1)
            }
            if (way.isLift) lifts += wayId to ids else pistes += wayId to ids
        }

        // Bridge small gaps. Connectors are flagged INFERRED so the apps can say so.
        val grid = SpatialGrid(g.coords, options.snapRadius)
        var connectorCount = 0
        fun connect(a: Int, b: Int) {
            if (a == b) return
            val d = g.coords[a].distanceTo(g.coords[b])
            if (d <= 0.5) return
            val wid = "connector-${++connectorCount}"
            ways[wid] = MapWay(wid, WayType.CONNECTOR, provenance = Provenance.INFERRED,
                geometry = listOf(g.coords[a], g.coords[b]))
            g.edges += MapEdge(a, b, wid, d, boardsLift = false)
        }
        val pisteNodes = pistes.flatMap { it.second }.toSet()
        val twoWay = lifts.filter { ways.getValue(it.first).bidirectional }.map { it.second }
        val liftBottoms = lifts.map { it.second.first() }.toSet() + twoWay.map { it.last() }
        val liftTops = lifts.map { it.second.last() }.toSet() + twoWay.map { it.first() }
        val outgoing = HashMap<Int, MutableSet<Int>>()
        val incoming = HashMap<Int, MutableSet<Int>>()
        for (e in g.edges) {
            outgoing.getOrPut(e.from) { mutableSetOf() } += e.to
            incoming.getOrPut(e.to) { mutableSetOf() } += e.from
        }
        fun nearest(n: Int, allowed: (Int) -> Boolean, own: Set<Int>): Int? =
            grid.neighbours(g.coords[n], options.snapRadius)
                .filter { it != n && it !in own && allowed(it) }
                .minByOrNull { g.coords[it].distanceTo(g.coords[n]) }

        for ((_, nodes) in pistes) {
            val own = nodes.toSet()
            val end = nodes.last()
            if (outgoing[end].orEmpty().all { it in own }) {
                nearest(end, { it in liftBottoms || it in pisteNodes }, own)?.let { connect(end, it) }
            }
            val start = nodes.first()
            if (incoming[start].orEmpty().all { it in own }) {
                nearest(start, { it in pisteNodes || it in liftTops }, own)?.let { connect(it, start) }
            }
        }
        // Lift stations serve several runs: link each slope that passes within walking distance.
        fun nearestPerPiste(n: Int): List<Int> {
            val here = g.coords[n]
            val near = grid.neighbours(here, options.stationRadius).toSet()
            return pistes.mapNotNull { (_, nodes) ->
                if (n in nodes) null else nodes.filter { it in near }.minByOrNull { g.coords[it].distanceTo(here) }
            }
        }
        for ((wayId, nodes) in lifts) {
            val ends = if (ways.getValue(wayId).bidirectional) listOf(nodes.first(), nodes.last()) else listOf(nodes.last())
            for (top in ends) nearestPerPiste(top).forEach { connect(top, it) }
            val starts = if (ways.getValue(wayId).bidirectional) ends else listOf(nodes.first())
            for (bottom in starts) nearestPerPiste(bottom).forEach { connect(it, bottom) }
        }
        // Multi-section lifts (Pinzolo–Campiglio Express) are separate ways meeting at one station:
        // let riders stay on, or change to any lift that starts at the station they arrive at.
        val liftGrid = SpatialGrid(g.coords, options.liftTransferRadius)
        for ((wayId, nodes) in lifts) {
            val arrivals = if (ways.getValue(wayId).bidirectional) listOf(nodes.first(), nodes.last()) else listOf(nodes.last())
            for (top in arrivals) liftGrid.neighbours(g.coords[top], options.liftTransferRadius)
                .filter { it in liftBottoms && it !in nodes }
                .forEach { connect(top, it) }
        }

        // Points of interest: restaurants and lift stations, plus every lift bottom.
        val pois = mutableListOf<PointOfInterest>()
        for ((osmId, tags) in nodeTags) {
            val c = osmNodes[osmId] ?: continue
            val kind = when {
                tags["amenity"] in setOf("restaurant", "cafe", "bar", "fast_food") -> PointOfInterest.Kind.RESTAURANT
                tags["aerialway"] == "station" -> PointOfInterest.Kind.LIFT_STATION
                else -> continue
            }
            val node = g.index[osmId]
                ?: grid.neighbours(c, 150.0).minByOrNull { g.coords[it].distanceTo(c) }
                ?: continue
            pois += PointOfInterest("osm-node-$osmId", kind, tags["name"], c, node)
        }
        for ((wayId, nodes) in lifts) {
            val bottom = nodes.first()
            if (pois.any { it.nodeId == bottom }) continue
            pois += PointOfInterest("lift-bottom-$wayId", PointOfInterest.Kind.LIFT_STATION,
                "${ways.getValue(wayId).displayName} (bottom)", g.coords[bottom], bottom)
        }

        return ResortMap(id, name, g.coords.toList(), g.edges.toList(), ways, pois.sortedBy { it.id }, ATTRIBUTION)
    }

    private fun wayFromTags(tags: Map<String, String>): MapWay? {
        val blank = emptyList<Coordinate>()
        tags["aerialway"]?.let { a ->
            val t = LiftType.fromOsm(a) ?: return null // station, pylon, goods, zip_line…
            return MapWay("", WayType.LIFT, liftType = t, geometry = blank)
        }
        if (tags["railway"] == "funicular") return MapWay("", WayType.LIFT, liftType = LiftType.FUNICULAR, geometry = blank)
        return when (tags["piste:type"]) {
            "downhill" -> MapWay("", WayType.PISTE, difficulty = PisteDifficulty.fromOsm(tags["piste:difficulty"]), geometry = blank)
            "connection" -> MapWay("", WayType.CONNECTOR, geometry = blank)
            else -> null
        }
    }

    private class GraphBuilder {
        val coords = mutableListOf<Coordinate>()
        val index = HashMap<Long, Int>()
        val edges = mutableListOf<MapEdge>()

        fun node(osm: Long, at: Coordinate): Int = index.getOrPut(osm) {
            coords += at
            coords.size - 1
        }
    }
}

/** Uniform grid for radius queries over coordinates. */
internal class SpatialGrid(private val points: List<Coordinate>, cellMetres: Double) {
    private val latStep = cellMetres / 110_540.0
    private val lonStep = cellMetres / (111_320.0 * max(0.1, cos((points.firstOrNull()?.latitude ?: 45.0) * kotlin.math.PI / 180)))
    private val cells = HashMap<Long, MutableList<Int>>()

    init {
        points.forEachIndexed { i, p -> cells.getOrPut(key(cx(p), cy(p))) { mutableListOf() } += i }
    }

    private fun cx(c: Coordinate) = floor(c.latitude / latStep).toLong()
    private fun cy(c: Coordinate) = floor(c.longitude / lonStep).toLong()
    private fun key(x: Long, y: Long) = x * 1_000_003L + y

    fun neighbours(c: Coordinate, radius: Double): List<Int> {
        val r = kotlin.math.ceil(radius / (latStep * 110_540.0)).toLong()
        val x0 = cx(c)
        val y0 = cy(c)
        val out = mutableListOf<Int>()
        for (dx in -r..r) for (dy in -r..r) {
            cells[key(x0 + dx, y0 + dy)]?.forEach { if (points[it].distanceTo(c) <= radius) out += it }
        }
        return out
    }
}
