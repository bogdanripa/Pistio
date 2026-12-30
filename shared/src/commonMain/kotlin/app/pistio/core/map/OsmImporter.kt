package app.pistio.core.map

import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import app.pistio.core.Geo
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
    /** Who made the map, in More; a tap opens the licence. Not on the map itself (Bogdan's decision, 28 Dec 2026). */
    const val MAP_CREDIT = "Map data © OpenStreetMap contributors (ODbL)"
    const val MAP_LICENCE = "https://www.openstreetmap.org/copyright"
    /** Android's relief background. */
    const val RELIEF_CREDIT = "Relief © OpenTopoMap (CC-BY-SA)"
    const val RELIEF_LICENCE = "https://opentopomap.org/about"

    /** Overpass QL for downhill pistes, lifts, huts, bars, toilets, lift stations, peaks and towns in a box. */
    fun overpassQuery(box: BoundingBox): String {
        val b = "${box.minLatitude},${box.minLongitude},${box.maxLatitude},${box.maxLongitude}"
        return """
            [out:json][timeout:60];
            (
              way["piste:type"~"^(downhill|connection|skitour)$"]($b);
              way["aerialway"]($b);
              relation["route"="piste"]["piste:type"="downhill"]($b);
              node["amenity"~"^(restaurant|cafe|bar|pub|fast_food|toilets)$"]($b);
              way["amenity"~"^(restaurant|cafe|bar|pub|fast_food|toilets)$"]($b);
              nw["tourism"="alpine_hut"]($b);
              node["aerialway"="station"]($b);
              node["natural"~"^(peak|saddle)$"]["ele"]($b);
              node["place"~"^(city|town|village|hamlet)$"]["name"]($b);
            );
            (._;>;);
            out body;
        """.trimIndent()
    }

    data class Options(
        /** Max gap bridged between a slope end and another slope that don't share a node. */
        val snapRadius: Double = 40.0,
        /** A slope passing this close to where another run starts can join it there (m). */
        val joinRadius: Double = 60.0,
        /** Walking distance considered around lift stations (top-station exits are often long). */
        val stationRadius: Double = 250.0,
        /** How far apart one lift's top and the next lift's bottom may be and still count as one station. */
        val liftTransferRadius: Double = 120.0,
        /** OSM way ids of lifts that run both ways; see [ResortInfo.twoWayLifts]. */
        val twoWayLifts: Set<Long> = emptySet(),
        /** Huts and toilets further than this from any slope or lift are in the village: left out. */
        val poiSlopeRadius: Double = 120.0,
        /** The same for one that skiers added themselves. */
        val skiersPoiRadius: Double = 400.0,
        /** Toilets this close to a hut are that hut's toilets. */
        val toiletsBelongToHut: Double = 60.0,
        /** Local names for areas, lifts and slopes; see [ResortInfo.names]. */
        val names: List<SeedName> = emptyList(),
        /** A tagged height (a station, hut or peak) this close to the network says how high the nearest node is (m). */
        val heightRadius: Double = 100.0,
        /** A lift with no slope or ski connection this close to either station isn't a ski lift: left off (m). */
        val liftSlopeRadius: Double = 150.0,
    ) {
        companion object {
            /** Defaults plus whatever is known about this resort. */
            fun forResort(id: String): Options {
                val info = ResortInfo.preset(id) ?: return Options()
                return Options(twoWayLifts = info.twoWayLifts.toSet(), names = info.names)
            }
        }
    }

    @Serializable
    private data class Element(
        val type: String,
        val id: Long,
        val lat: Double? = null,
        val lon: Double? = null,
        /** The terrain's height here (m), which our server adds (server/maps.js); OpenStreetMap's own is the `ele` tag. */
        val h: Double? = null,
        val nodes: List<Long>? = null,
        val members: List<Member>? = null,
        val tags: Map<String, String>? = null,
    )

    @Serializable
    private data class Member(val type: String, val ref: Long, val role: String? = null)

    @Serializable
    private data class Response(val elements: List<Element>)

    private val json = Json { ignoreUnknownKeys = true }

    /** [skiAreas]: the ski areas of the world, to know which villages are resorts ([Towns.across]). */
    fun build(id: String, name: String, overpassJson: String, options: Options = Options.forResort(id),
              skiAreas: SkiAreaCatalog = SkiAreaCatalog.EMPTY): ResortMap {
        val response = json.decodeFromString(Response.serializer(), overpassJson)
        val osmNodes = HashMap<Long, Coordinate>()
        val terrain = HashMap<Long, Double>()
        val nodeTags = HashMap<Long, Map<String, String>>()
        val rawWays = mutableListOf<Element>()
        val relations = mutableListOf<Element>()
        for (e in response.elements) {
            when (e.type) {
                "node" -> {
                    if (e.lat != null && e.lon != null) {
                        osmNodes[e.id] = Coordinate(e.lat, e.lon)
                        e.h?.let { terrain[e.id] = it }
                    }
                    if (!e.tags.isNullOrEmpty()) nodeTags[e.id] = e.tags
                }
                "way" -> if (!closedForGood(e.tags)) rawWays += e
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
        val poiWays = mutableListOf<Pair<Long, Map<String, String>>>()
        val poiWayNodes = HashMap<Long, List<Long>>()

        // A lift is on the ski map only if a slope comes near one of its stations: tourist cable cars and village
        // gondolas serving no slope (Bușteni–Babele next to the Kalinderu run) would otherwise show as a lift with
        // nothing to ski.
        val slopePoints = rawWays.filter { w -> w.tags?.get("piste:type").let { it == "downhill" || it == "connection" } || w.id in inherited }
            .flatMap { w -> w.nodes.orEmpty().mapNotNull { osmNodes[it] } }
        // A lower section of a multi-section lift (Pinzolo–Campiglio Express I) counts through the section it feeds.
        // Data with no slopes at all (an area whose pistes aren't mapped) keeps its lifts: nothing to judge by.
        val keptLifts = HashSet<Long>()
        val slopeGrid = SpatialGrid(slopePoints, options.liftSlopeRadius)
        if (slopePoints.isEmpty()) {
            rawWays.filter { it.tags?.get("aerialway") != null || it.tags?.get("railway") == "funicular" }.forEach { keptLifts += it.id }
        } else {
            val liftEnds = rawWays.filter { w -> w.tags?.let { LiftType.fromOsm(it["aerialway"]) != null || it["railway"] == "funicular" } == true }
                .mapNotNull { w -> val r = w.nodes.orEmpty(); if (r.size < 2) null else
                    Triple(w.id, osmNodes[r.first()] ?: return@mapNotNull null, osmNodes[r.last()] ?: return@mapNotNull null) }
            liftEnds.filter { (_, a, b) -> listOf(a, b).any { slopeGrid.neighbours(it, options.liftSlopeRadius).isNotEmpty() } }
                .forEach { keptLifts += it.first }
            var grew = true
            while (grew) {
                grew = false
                for ((id, a, b) in liftEnds) if (id !in keptLifts && liftEnds.any { (k, c, d) -> k in keptLifts &&
                        listOf(a, b).any { p -> p.distanceTo(c) <= options.liftTransferRadius || p.distanceTo(d) <= options.liftTransferRadius } }) {
                    keptLifts += id; grew = true
                }
            }
        }
        fun servesSlope(id: Long): Boolean = id in keptLifts
        val drawnDown = liftsDrawnDown(rawWays, osmNodes, nodeTags, terrain)

        for (w in rawWays) {
            val tags = (w.tags ?: emptyMap()).toMutableMap()
            inherited[w.id]?.let { parent ->
                for (key in listOf("name", "ref", "piste:name", "piste:ref", "piste:difficulty")) {
                    if (tags[key] == null) parent[key]?.let { tags[key] = it }
                }
            }
            val refs = w.nodes?.let { if (w.id in drawnDown) it.reversed() else it } ?: continue
            if (isPoi(tags)) { poiWays += w.id to tags; poiWayNodes[w.id] = refs }
            val draft = wayFromTags(tags) ?: continue
            // Closed piste areas describe surfaces, not routable lines.
            if (tags["area"] == "yes" || (refs.first() == refs.last() && draft.type != WayType.LIFT)) continue
            if (draft.type == WayType.LIFT && !servesSlope(w.id)) continue
            val coords = refs.mapNotNull { osmNodes[it] }
            if (coords.size != refs.size || coords.size < 2) continue

            val wayId = "osm-way-${w.id}"
            // A lift is open until skiers there say otherwise: this tag is as old as its last mapper.
            val closed = draft.type != WayType.LIFT && tags["piste:status"] == "closed"
            val way = draft.copy(
                id = wayId,
                name = nameWithoutRef(tags["piste:name"] ?: tags["name"], tags["piste:ref"] ?: tags["ref"]),
                ref = (tags["piste:ref"] ?: tags["ref"])?.split(";")?.joinToString("/") { it.trim() }, // "67;66" is two numbers
                status = if (closed) OperatingStatus.CLOSED else OperatingStatus.UNKNOWN,
                geometry = coords,
                bidirectional = (draft.type == WayType.CONNECTOR && tags["oneway"] != "yes" && tags["piste:oneway"] != "yes") ||
                    tags["piste:oneway"] == "no" ||
                    (draft.type == WayType.LIFT && (w.id in options.twoWayLifts || tags["oneway"] == "no" ||
                        // Cabins take people down as well, unless the map says otherwise; chairs mostly don't.
                        (tags["oneway"] != "yes" && draft.liftType in CABINS))),
                bubble = tags["aerialway:bubble"]?.let { it == "yes" },
                occupancy = tags["aerialway:occupancy"]?.toIntOrNull(),
                rideTime = if (draft.type == WayType.LIFT) parseDuration(tags["aerialway:duration"])
                    ?.takeIf { Geo.pathLength(coords) / it in 0.3..12.0 } else null,
                // Going up is what matters: the way down often stays open longer.
                hours = if (draft.type == WayType.LIFT) tags["opening_hours:ascent"] ?: tags["opening_hours"] else null,
            )
            ways[wayId] = way
            // A slope passing under a lift may share a point with its cable (69b under Ischgl's N6): nobody gets on or
            // off there, so between its stations a lift has points of its own.
            val ids = refs.mapIndexed { i, ref ->
                if (way.isLift && i in 1 until refs.lastIndex) g.add(osmNodes.getValue(ref), terrain[ref]) else g.node(ref, osmNodes.getValue(ref), terrain[ref])
            }
            for (i in 1 until ids.size) {
                val len = coords[i - 1].distanceTo(coords[i])
                g.edges += MapEdge(ids[i - 1], ids[i], wayId, len, boardsLift = way.isLift && i == 1)
                // Riding a two-way lift backwards boards at its far end.
                if (way.bidirectional) g.edges += MapEdge(ids[i], ids[i - 1], wayId, len, boardsLift = way.isLift && i == ids.size - 1)
            }
            if (way.isLift) for (i in 1 until refs.lastIndex) if (nodeTags[refs[i]]?.get("aerialway") == "station") middleStation(g, ways, way, ids, i, refs[i])
            if (way.isLift) lifts += wayId to ids else pistes += wayId to ids
        }

        // Bridge small gaps. Connectors are flagged INFERRED so the apps can say so.
        val grid = SpatialGrid(g.coords, options.snapRadius)
        var connectorCount = 0
        fun connect(a: Int, b: Int, walkOnly: Boolean = false) {
            if (a == b) return
            // Two points drawn on one spot aren't joined on the map either: a step of a metre does it.
            val d = maxOf(1.0, g.coords[a].distanceTo(g.coords[b]))
            val wid = "connector-${++connectorCount}"
            ways[wid] = MapWay(wid, WayType.CONNECTOR, provenance = Provenance.INFERRED,
                geometry = listOf(g.coords[a], g.coords[b]), walkOnly = walkOnly)
            g.edges += MapEdge(a, b, wid, d, boardsLift = false)
        }
        // Across a station area the other way (from the bottom station out to a slope passing by, from a slope
        // up to a top station): people do it, on foot or skating, so it costs walking pace rather than skiing.
        // Not to or from a slope point up or down the lift's own line, though: that's the slope the lift serves,
        // and walking it instead of riding is no way round (unless it's where that slope ends at a bottom station,
        // or starts at a top one: level with the station).
        val pisteEnds = pistes.map { it.second.last() }.toSet()
        val pisteStarts = pistes.map { it.second.first() }.toSet()
        fun station(a: Int, b: Int, lift: List<Coordinate>, stationNode: Int, atTop: Boolean) {
            connect(a, b)
            val p = if (a == stationNode) b else a
            val off = g.coords[p].distanceTo(g.coords[stationNode])
            val level = if (atTop) p in pisteStarts else p in pisteEnds
            if (level || Geo.distanceToPath(g.coords[p], lift) >= off * 0.7) connect(b, a, walkOnly = true)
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
        // A run can be joined at its start from a slope running alongside (OSM draws each piste as a line down
        // its middle, so neighbouring slopes on one snowfield rarely share that node).
        val starts = pistes.map { it.second.first() }.toSet()
        for ((_, nodes) in pistes) {
            val own = nodes.toSet()
            val s = nodes.first()
            val here = g.coords[s]
            val near = grid.neighbours(here, options.joinRadius).toSet()
            for ((_, other) in pistes) {
                if (s in other) continue
                val from = other.filter { it in near && it !in starts }.minByOrNull { g.coords[it].distanceTo(here) } ?: continue
                if (outgoing[from].orEmpty().any { it in own }) continue
                connect(from, s)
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
            val line = ways.getValue(wayId).geometry
            for (top in ends) nearestPerPiste(top).forEach { station(top, it, line, top, atTop = true) }
            // A two-way lift's upper station (Spinale Express, `oneway=no`, drawn upwards like every lift) is boarded
            // to ride down, but it's still at the top: slopes pass it lower down, so getting there from one is the walk
            // up that the top-station pass above already adds. Skating "into" it from a slope 230 m below made routes
            // end with an unannounced climb. Only the village links, which may be drawn either way, skate in at both.
            val drawnEitherWay = wayId.removePrefix("osm-way-").toLongOrNull() in options.twoWayLifts
            val starts = if (drawnEitherWay) ends else listOf(nodes.first())
            for (bottom in starts) nearestPerPiste(bottom).forEach { station(it, bottom, line, bottom, atTop = false) }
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

        joinLiftSections(g, ways, lifts, options.liftTransferRadius)
        joinBases(g, ways, lifts.filter { ways.getValue(it.first).liftType != LiftType.MAGIC_CARPET }.map { it.second.first() }.distinct())

        // Points of interest: huts, bars and toilets on the mountain, lift stations, every lift bottom.
        val pois = mutableListOf<PointOfInterest>()
        data class Raw(val id: String, val tags: Map<String, String>, val at: Coordinate, val osmNode: Long?)
        val raw = mutableListOf<Raw>()
        for ((osmId, tags) in nodeTags) if (isPoi(tags) || tags["aerialway"] == "station") {
            raw += Raw("osm-node-$osmId", tags, osmNodes[osmId] ?: continue, osmId)
        }
        for ((osmId, tags) in poiWays) {
            val pts = poiWayNodes[osmId].orEmpty().mapNotNull { osmNodes[it] }
            if (pts.isEmpty()) continue
            raw += Raw("osm-way-$osmId", tags, Coordinate(pts.map { it.latitude }.average(), pts.map { it.longitude }.average()), null)
        }
        // Nobody steps off a lift halfway up: attach places to slopes, paths and stations only.
        val liftInterior = lifts.flatMap { (_, n) -> n.drop(1).dropLast(1) }.toSet() - pisteNodes
        fun attach(r: Raw, radius: Double): Int? =
            r.osmNode?.let { g.index[it] }?.takeIf { it !in liftInterior }
                ?: grid.neighbours(r.at, radius).filter { it !in liftInterior }.minByOrNull { g.coords[it].distanceTo(r.at) }

        // One a skier stood at and added (server/foundplaces.js) is on the mountain, also a little off the slope.
        fun reach(r: Raw) = if ("pistio" in r.tags) options.skiersPoiRadius else options.poiSlopeRadius

        val huts = raw.filter { foodOrDrink(it.tags) != null }
        val toiletsRaw = raw.filter { it.tags["amenity"] == "toilets" }
        val claimedToilets = mutableSetOf<String>()
        for (r in huts) {
            val node = attach(r, reach(r)) ?: continue // in the village
            var toilets: Boolean? = when (r.tags["toilets"]) { "yes" -> true; "no" -> false; else -> null }
            var level = levelFrom(r.tags, "toilets:")
            if (level != ToiletLevel.UNKNOWN && toilets == null) toilets = true
            val nearby = toiletsRaw.filter { it.at.distanceTo(r.at) <= options.toiletsBelongToHut }
            for (t in nearby) {
                claimedToilets += t.id
                toilets = true
                if (level == ToiletLevel.UNKNOWN) level = levelFrom(t.tags, "")
            }
            // The same hut mapped twice (a point and a building): keep one, merging what each knows.
            val twin = pois.indexOfFirst { p -> p.name != null && r.tags["name"] != null && p.coordinate.distanceTo(r.at) < 100 &&
                Places.fold(p.name) == Places.fold(r.tags["name"]!!) }
            // Step-free (wheelchair) toilets are probably at slope level, but nobody has said so: INFERRED.
            val source = when {
                toilets == null -> null
                r.tags["pistio"] == "slope_level" || nearby.any { it.tags["pistio"] == "slope_level" } -> Provenance.COMMUNITY
                level == ToiletLevel.SLOPE_LEVEL -> Provenance.INFERRED
                else -> Provenance.OPEN_STREET_MAP
            }
            if (twin >= 0) {
                val p = pois[twin]
                pois[twin] = p.copy(toilets = p.toilets ?: toilets,
                    toiletLevel = if (p.toiletLevel != ToiletLevel.UNKNOWN) p.toiletLevel else level,
                    toiletSource = p.toiletSource ?: source)
                continue
            }
            pois += PointOfInterest(r.id, foodOrDrink(r.tags)!!, r.tags["name"], r.at, node,
                toilets = toilets, toiletLevel = level, toiletSource = source)
        }
        for (r in toiletsRaw) if (r.id !in claimedToilets) {
            val node = attach(r, reach(r)) ?: continue
            val level = levelFrom(r.tags, "")
            pois += PointOfInterest(r.id, PointOfInterest.Kind.TOILETS, r.tags["name"], r.at, node, toilets = true,
                toiletLevel = level, toiletSource = if ("pistio" in r.tags) Provenance.COMMUNITY else if (level == ToiletLevel.SLOPE_LEVEL) Provenance.INFERRED else Provenance.OPEN_STREET_MAP)
        }
        for (r in raw) if (isRental(r.tags)) {
            val node = attach(r, reach(r)) ?: continue
            pois += PointOfInterest(r.id, PointOfInterest.Kind.RENTAL, r.tags["name"], r.at, node)
        }
        for (r in raw) if (r.tags["aerialway"] == "station") {
            val node = attach(r, 150.0) ?: continue
            pois += PointOfInterest(r.id, PointOfInterest.Kind.LIFT_STATION, r.tags["name"], r.at, node)
        }
        for ((wayId, nodes) in lifts) {
            val bottom = nodes.first()
            if (pois.any { it.nodeId == bottom }) continue
            pois += PointOfInterest("${PointOfInterest.LIFT_BOTTOM}$wayId", PointOfInterest.Kind.LIFT_STATION,
                "${ways.getValue(wayId).displayName} (bottom)", g.coords[bottom], bottom)
        }

        // Heights OSM gives (stations, huts, peaks, the odd slope node), pinned to the network; see [Elevation].
        val marks = mutableListOf<HeightMark>()
        fun mark(at: Coordinate, metres: Double, osmNode: Long?) {
            osmNode?.let { g.index[it] }?.let { marks += HeightMark(it, metres); return }
            val near = grid.neighbours(at, options.heightRadius).filter { it !in liftInterior }
                .minByOrNull { g.coords[it].distanceTo(at) } ?: return
            marks += HeightMark(near, metres, g.coords[near].distanceTo(at))
        }
        for ((osmId, tags) in nodeTags) if (!Towns.isTown(tags)) Elevation.parseEle(tags["ele"])?.let { mark(osmNodes[osmId] ?: return@let, it, osmId) }
        for ((osmId, tags) in poiWays) Elevation.parseEle(tags["ele"])?.let { metres ->
            val pts = poiWayNodes[osmId].orEmpty().mapNotNull { osmNodes[it] }
            if (pts.isNotEmpty()) mark(Coordinate(pts.map { it.latitude }.average(), pts.map { it.longitude }.average()), metres, null)
        }

        val towns = Towns.across(nodeTags.filterValues(Towns::isTown).mapNotNull { (osmId, tags) -> osmNodes[osmId]?.let { tags to it } },
            lifts.flatMap { (_, nodes) -> listOf(g.coords[nodes.first()], g.coords[nodes.last()]) },
            BoundingBox.enclosing(g.coords)?.let { box -> skiAreas.areas.filter { box.contains(it.box.center) } }.orEmpty())

        val settlements = nodeTags.mapNotNull { (osmId, tags) ->
            val place = tags["place"].takeIf { Towns.isTown(tags) } ?: return@mapNotNull null
            Settlement(Towns.nameOf(tags) ?: return@mapNotNull null, osmNodes[osmId] ?: return@mapNotNull null,
                main = place != "hamlet" && (tags["population"]?.filter { it.isDigit() }?.toIntOrNull() ?: 0) > 0)
        }

        return ResortMap(id, name, g.coords.toList(), g.edges.toList(), ways, pois.sortedBy { it.id }, ATTRIBUTION,
            places = Places.resolve(options.names, ways.values), heightMarks = marks, towns = towns, settlements = settlements,
            terrain = g.heights.takeIf { hs -> hs.isNotEmpty() && hs.all { it != null } }?.filterNotNull().orEmpty()).withSlopeColours()
    }

    /** "80" numbered 80 has no name; "1 Idalp – Mittelstation" numbered 1 is called "Idalp – Mittelstation" (not "Red 1 1 Idalp …"). */
    private fun nameWithoutRef(name: String?, ref: String?): String? {
        val r = ref?.trim().orEmpty()
        val n = name?.trim().orEmpty()
        return when {
            r.isEmpty() -> name
            n.equals(r, ignoreCase = true) -> null
            n.startsWith("$r ", ignoreCase = true) -> n.substring(r.length + 1).trim().ifEmpty { null }
            else -> name
        }
    }

    /** A station halfway along a lift's line: people get off there, and get on (with the queue) to ride on. */
    private fun middleStation(g: GraphBuilder, ways: MutableMap<String, MapWay>, lift: MapWay, line: List<Int>, i: Int, osmNode: Long) {
        val at = g.coords[line[i]]
        val station = g.node(osmNode, at, g.heights[line[i]])
        val exit = "exit-${lift.id}-$station"
        ways[exit] = MapWay(exit, WayType.CONNECTOR, provenance = Provenance.INFERRED, geometry = listOf(at, at))
        g.edges += MapEdge(line[i], station, exit, 1.0, boardsLift = false)
        for (to in listOfNotNull(line[i + 1], line[i - 1].takeIf { lift.bidirectional })) {
            g.edges += MapEdge(station, to, lift.id, at.distanceTo(g.coords[to]), boardsLift = true)
        }
    }

    /** This close (m) to a lift's end, a slope is at that station. */
    private const val AT_STATION = 150.0
    /** Between two stations, a height difference the terrain data can't have by mistake (m). */
    private const val MORE_THAN_LEVEL = 15.0

    /**
     * Lifts mapped from the top station down (Azuga's gondola, Șuior's chair), against the custom: slopes lead from
     * where the line starts to where it ends, and none the other way. Where one end is tagged as the way in, that's it.
     * With the terrain's heights there's nothing to guess: it starts higher than it ends.
     */
    private fun liftsDrawnDown(raw: List<Element>, at: Map<Long, Coordinate>, tagsOf: Map<Long, Map<String, String>>, terrain: Map<Long, Double>): Set<Long> {
        val next = HashMap<Long, MutableList<Long>>()
        for (w in raw) if (w.tags?.get("piste:type") == "downhill" && w.tags["area"] != "yes") {
            w.nodes.orEmpty().zipWithNext { a, b -> next.getOrPut(a) { mutableListOf() } += b }
        }
        val points = next.keys.toList() + next.values.flatten()
        val spots = points.distinct().mapNotNull { n -> at[n]?.let { n to it } }
        val grid = SpatialGrid(spots.map { it.second }, AT_STATION)
        return raw.filter { w ->
            val tags = w.tags.orEmpty()
            val ends = w.nodes.orEmpty().let { if (it.size < 2) emptyList() else listOfNotNull(at[it.first()], at[it.last()]) }
            if (LiftType.fromOsm(tags["aerialway"]) == null && tags["railway"] != "funicular" || tags["oneway"] == "yes" || ends.size < 2) return@filter false
            if (tagsOf[w.nodes!!.first()]?.get("aerialway:access") == "entry") return@filter false
            val from = terrain[w.nodes.first()]
            val to = terrain[w.nodes.last()]
            if (from != null && to != null) return@filter from - to > MORE_THAN_LEVEL
            val reach = minOf(AT_STATION, ends[0].distanceTo(ends[1]) / 3)
            fun around(c: Coordinate) = grid.neighbours(c, reach).map { spots[it].first }
            fun leads(from: List<Long>, to: List<Long>): Boolean {
                val goal = to.toSet()
                val seen = from.toHashSet()
                val queue = ArrayDeque(from)
                while (queue.isNotEmpty()) for (n in next[queue.removeFirst()].orEmpty()) if (seen.add(n)) { if (n in goal) return true; queue += n }
                return false
            }
            val first = around(ends[0])
            val last = around(ends[1])
            leads(first, last) && !leads(last, first)
        }.map { it.id }.toSet()
    }

    /**
     * Two sides of one town with no slope or lift between them (Livigno's Mottolino and Carosello, Vatra Dornei's
     * chair and the lifts in the park): people walk across, skis on the shoulder, so there is a way from one lift's
     * bottom to the other's ([bottoms]), up to [VILLAGE_WALK] m. Only where the slopes and lifts don't get you there.
     */
    private fun joinBases(g: GraphBuilder, ways: MutableMap<String, MapWay>, bottoms: List<Int>) {
        val next = HashMap<Int, MutableList<Int>>()
        for (e in g.edges) next.getOrPut(e.from) { mutableListOf() } += e.to
        fun reached(from: Int): Set<Int> {
            val seen = hashSetOf(from)
            val queue = ArrayDeque(listOf(from))
            while (queue.isNotEmpty()) for (n in next[queue.removeFirst()].orEmpty()) if (seen.add(n)) queue += n
            return seen
        }
        val apart = bottoms.flatMap { a ->
            val seen = reached(a)
            bottoms.filter { it !in seen }.map { b -> Triple(a, b, g.coords[a].distanceTo(g.coords[b])) }
        }.filter { it.third <= VILLAGE_WALK }.sortedBy { it.third }
        for ((a, b, d) in apart) {
            if (b in reached(a)) continue
            val id = "$VILLAGE_LINK$a-$b"
            ways[id] = MapWay(id, WayType.CONNECTOR, provenance = Provenance.INFERRED, geometry = listOf(g.coords[a], g.coords[b]), walkOnly = true)
            g.edges += MapEdge(a, b, id, d * STREET_DETOUR, boardsLift = false)
            next.getOrPut(a) { mutableListOf() } += b
        }
    }

    /** Lifts people also ride down in. */
    private val CABINS = setOf(LiftType.GONDOLA, LiftType.CABLE_CAR, LiftType.FUNICULAR)

    /** Faster than this (m/s) over all its sections, a lift's `aerialway:duration` is per section after all. */
    private const val FASTEST_LIFT = 7.5

    /**
     * One lift drawn as several ways, a section each (Silvrettabahn I and II, Pas du Lac 1 and 2): riders stay in
     * their cabin at the middle station, so there is a way through it that doesn't board again. The two sections are
     * often tagged with the same ride time, the whole lift's: it is shared out by length.
     */
    private fun joinLiftSections(g: GraphBuilder, ways: MutableMap<String, MapWay>, lifts: List<Pair<String, List<Int>>>, radius: Double) {
        val pairs = lifts.flatMap { a -> lifts.filter { b -> a !== b && sameLift(ways.getValue(a.first), ways.getValue(b.first)) &&
            g.coords[a.second.last()].distanceTo(g.coords[b.second.first()]) <= radius }.map { a to it } }

        val chainOf = HashMap<String, MutableSet<String>>()
        for ((a, b) in pairs) {
            val chain = (chainOf[a.first] ?: mutableSetOf(a.first)).apply { addAll(chainOf[b.first] ?: setOf(b.first)) }
            chain.forEach { chainOf[it] = chain }
        }
        for (chain in chainOf.values.distinctBy { it.sorted() }) {
            val sections = chain.map { ways.getValue(it) }
            val time = sections.mapNotNull { it.rideTime }.distinct().singleOrNull()?.takeIf { sections.all { s -> s.rideTime != null } } ?: continue
            val length = sections.sumOf { it.length }
            if (length / time <= FASTEST_LIFT) sections.forEach { ways[it.id] = it.copy(rideTime = time * it.length / length) }
        }

        // Where riders arriving on a section are while still in the cabin, if both sections share the station's node:
        // others get on there too, and they do have to board.
        val aboard = HashMap<Pair<String, Int>, Int>()
        fun through(from: String, arriving: Int, to: String, leaving: Int) {
            val first = g.edges.firstOrNull { it.wayId == to && it.from == leaving && it.boardsLift } ?: return
            val at = if (arriving != leaving) arriving else aboard.getOrPut(from to arriving) {
                val cabin = g.add(g.coords[arriving], g.heights[arriving])
                for (i in g.edges.indices) if (g.edges[i].wayId == from && g.edges[i].to == arriving) g.edges[i] = g.edges[i].copy(to = cabin)
                val exit = "exit-$from-$arriving"
                ways[exit] = MapWay(exit, WayType.CONNECTOR, provenance = Provenance.INFERRED, geometry = listOf(g.coords[cabin], g.coords[arriving]))
                g.edges += MapEdge(cabin, arriving, exit, 1.0, boardsLift = false)
                cabin
            }
            g.edges += MapEdge(at, first.to, to, first.length + g.coords[arriving].distanceTo(g.coords[leaving]), boardsLift = false)
        }
        for ((a, b) in pairs) {
            through(a.first, a.second.last(), b.first, b.second.first())
            if (ways.getValue(a.first).bidirectional && ways.getValue(b.first).bidirectional) {
                through(b.first, b.second.first(), a.first, a.second.last())
            }
        }
    }

    private fun sameLift(a: MapWay, b: MapWay): Boolean = a.liftType == b.liftType &&
        (a.liftType in CABINS || a.liftType == LiftType.CHAIR_LIFT || a.liftType == LiftType.MIXED_LIFT) &&
        a.liftName.isNotEmpty() && a.liftName.equals(b.liftName, ignoreCase = true)

    private fun isPoi(tags: Map<String, String>) = foodOrDrink(tags) != null || tags["amenity"] == "toilets" || isRental(tags)

    /** Ours only so far (server/extraplaces.js): the query doesn't ask OpenStreetMap for every rental shop. */
    private fun isRental(tags: Map<String, String>) = tags["amenity"] == "ski_rental"

    private fun foodOrDrink(tags: Map<String, String>): PointOfInterest.Kind? = when {
        tags["amenity"] in setOf("restaurant", "fast_food") || tags["tourism"] == "alpine_hut" -> PointOfInterest.Kind.RESTAURANT
        tags["amenity"] in setOf("bar", "pub", "cafe") -> PointOfInterest.Kind.BAR
        else -> null
    }

    /**
     * Only what OSM says outright: step-free (wheelchair) toilets need no stairs; a toilet on another
     * floor than the entrance does. Usually unknown: the community fills it in.
     */
    private fun levelFrom(tags: Map<String, String>, prefix: String): ToiletLevel {
        if (tags["pistio"] == "slope_level") return ToiletLevel.SLOPE_LEVEL // said by skiers
        if (tags["${prefix}wheelchair"] == "yes" || (prefix.isEmpty() && tags["wheelchair"] == "yes")) return ToiletLevel.SLOPE_LEVEL
        val lvl = tags["${prefix}level"] ?: if (prefix.isEmpty()) tags["level"] else null
        return when {
            lvl == null -> ToiletLevel.UNKNOWN
            lvl.trim() == "0" -> ToiletLevel.UNKNOWN // ground floor isn't necessarily the slope side
            else -> ToiletLevel.STAIRS
        }
    }

    /**
     * OSM `aerialway:duration` in seconds: minutes ("12", "2.5"), "mm:ss" ("6:10", "6:30 min") or "hh:mm:ss";
     * null when unreadable.
     */
    fun parseDuration(v: String?): Double? {
        val s = v?.lowercase()?.replace("minutes", "")?.replace("min", "")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (':' in s) {
            val p = s.split(':').map { it.trim().toDoubleOrNull() ?: return null }
            return when (p.size) {
                2 -> p[0] * 60 + p[1]
                3 -> p[0] * 3600 + p[1] * 60 + p[2]
                else -> null
            }?.takeIf { it > 0 }
        }
        return s.toDoubleOrNull()?.takeIf { it > 0 }?.let { it * 60 }
    }

    /**
     * A slope or lift that no longer runs (an old chairlift still standing) isn't on the map at all. The server's
     * published maps leave them out already (closedways.js, same rule plus a list of its own); this is for the others.
     */
    internal fun closedForGood(tags: Map<String, String>?): Boolean {
        val t = tags ?: return false
        if (t["aerialway"] == null && t["piste:type"] == null && t["railway"] != "funicular") return false
        if (t["piste:abandoned"] == "yes") return true
        if (listOf("abandoned", "disused", "demolished", "razed").none { t[it] == "yes" }) return false
        // On a slope that's also a road or an old railway, the tag is about that.
        return t["aerialway"] != null || t["railway"] == "funicular" || (t["highway"] == null && t["railway"] == null)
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
            // A footpath or stairs with no grooming is walked; cat tracks and other connections are skied.
            "connection" -> MapWay("", WayType.CONNECTOR, geometry = blank,
                walkOnly = tags["highway"] in setOf("steps", "footway", "path", "pedestrian") && tags["piste:grooming"] == null)
            else -> null
        }
    }

    private class GraphBuilder {
        val coords = mutableListOf<Coordinate>()
        val index = HashMap<Long, Int>()
        val edges = mutableListOf<MapEdge>()

        /** The terrain's height at each node, where the map file says. */
        val heights = mutableListOf<Double?>()

        fun node(osm: Long, at: Coordinate, height: Double?): Int = index.getOrPut(osm) { add(at, height) }

        fun add(at: Coordinate, height: Double?): Int {
            coords += at
            heights += height
            return coords.size - 1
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
