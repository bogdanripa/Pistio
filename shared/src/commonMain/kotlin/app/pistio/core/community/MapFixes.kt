package app.pistio.core.community

import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import app.pistio.core.Geo
import app.pistio.core.TrackPoint
import app.pistio.core.activity.LiveTrack
import app.pistio.core.i18n.Speech
import app.pistio.core.map.LiftType
import app.pistio.core.map.MapEdge
import app.pistio.core.map.MapWay
import app.pistio.core.map.NotHereMark
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.Provenance
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayDetails
import app.pistio.core.map.WayType
import app.pistio.core.routing.ItineraryLeg
import app.pistio.core.routing.LegKind
import app.pistio.core.routing.Route
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A slope or lift someone sees and the map doesn't have. Kept as [Contribution.value]; [line] once their track drew it. */
@Serializable
data class MissingWay(
    val lift: Boolean = false,
    val difficulty: PisteDifficulty? = null,
    val liftType: LiftType? = null,
    /** What's on the sign: "77", "Fortini", "77 Fortini". */
    val label: String = "",
    /** Where it is, in words: only asked when they aren't there. */
    val note: String = "",
    /** Said on the spot, so where it starts is known and a track can draw it. */
    val placed: Boolean = true,
    val line: List<Coordinate> = emptyList(),
) {
    /** "77 Fortini" has a number and a name. */
    val ref: String? get() = label.trim().substringBefore(' ').takeIf { w -> w.length <= 5 && w.any { it.isDigit() } }
    val name: String? get() = label.trim().removePrefix(ref.orEmpty()).trim().ifEmpty { null }

    fun way(id: String): MapWay = MapWay(id, if (lift) WayType.LIFT else WayType.PISTE, difficulty.takeIf { !lift },
        if (lift) liftType ?: LiftType.CHAIR_LIFT else null, name, ref, provenance = Provenance.COMMUNITY, geometry = line)
}

/** One line of "At the top" / "At the bottom" on a slope or lift card. */
data class SpotRow(
    val title: String,
    val detail: String,
    /** What it stands for: the pieces of one slope. Empty for one that's missing from the map. */
    val ways: List<MapWay>,
    /** Mine to take back: "not here", or the one I added. Its row is grey. */
    val said: Contribution? = null,
    /** For the badge when there's no way: what I said is missing. */
    val missing: MissingWay? = null,
)

/** A slope or lift in the searchable list: [gone] when I took it off my map, [added] when I put it there. Both can be undone. */
data class ListRow(val way: MapWay, val gone: Boolean, val added: Contribution?)

/**
 * What I see isn't what the map says. "Not here" takes a slope or lift off one spot ("at the top of this chair"): routes
 * don't send me onto it there any more, but it stays on the map, as it may well start somewhere else. One that isn't
 * anywhere is [ClosedForGood]. "Something missing?" adds one, drawn by my own track the next time I ski it.
 * Both change my map only; the team gets them ([teamText]) and changes everyone's.
 */
object MapFixes {
    /** How close (m) a slope has to start to be "here": as on the card ([WayDetails.LINK]). */
    const val SPOT = WayDetails.LINK
    private const val MINE = "mine-"
    private val json = Json { ignoreUnknownKeys = true }

    // MARK: not here

    /** I'm at [spot] (the end of [from]) and [way], a lift or any piece of a slope, isn't there. */
    fun notHere(way: MapWay, spot: Coordinate, from: MapWay?, resortId: String, user: String, now: Double): Contribution =
        Contribution.create(ContributionKind.NOT_HERE, resortId, way.id, spot, from?.displayName.orEmpty(), user, now)

    /** A line of the itinerary isn't there: its lift, or the run it follows, where [route] gets onto it. Null for a walk. */
    fun notHere(leg: ItineraryLeg, route: Route, map: ResortMap, user: String, now: Double): Contribution? {
        val runs = leg.steps.filter { it.type == if (leg.kind == LegKind.RIDE) WayType.LIFT else WayType.PISTE }
        // The way to a run can start with an unnamed bit: it's the run itself they mean.
        val step = runs.firstOrNull { map.ways[it.wayId]?.isNamed == true } ?: runs.maxByOrNull { it.distance } ?: return null
        return notHere(map.ways[step.wayId] ?: return null, route.geometry.getOrNull(step.startIndex) ?: return null, null, map.id, user, now)
    }

    /** The slopes and lifts I said aren't at some spot, for the map. */
    fun marks(all: List<Contribution>): List<NotHereMark> =
        all.filter { it.kind == ContributionKind.NOT_HERE }.mapNotNull { c -> c.wayId?.let { NotHereMark(it, c.coordinate) } }

    /** Without the ways that can't be got onto at the spots I said they aren't at. */
    internal fun cut(map: ResortMap, marks: List<NotHereMark>): ResortMap {
        if (marks.isEmpty()) return map
        val gone = marks.flatMap { m -> map.ways[m.wayId]?.let { map.slopePieces(it) }.orEmpty().map { it.id to m.at } }
            .groupBy({ it.first }, { it.second })
        return map.copy(edges = map.edges.filterNot { e -> gone[e.wayId].orEmpty().any { map.nodes[e.from].distanceTo(it) <= SPOT } },
            notHere = marks)
    }

    /** "Not here" said in the last quarter of an hour, newest first: Undo next to a route it changed. */
    fun justSaid(all: List<Contribution>, resortId: String?, now: Double): List<Contribution> =
        all.filter { it.kind == ContributionKind.NOT_HERE && it.resortId == resortId && now - it.createdAt < 15 * 60 }.sortedByDescending { it.createdAt }

    /** Whether [route] (what's left of it) goes over something [map] no longer has: it needs a new way. */
    fun breaks(route: Route, map: ResortMap): Boolean = route.steps.any { s ->
        val way = map.ways[s.wayId]
        // One I added and took back is no longer on this map (nor on another resort's, but that one is elsewhere).
        if (way == null) s.wayId.startsWith(MINE) && map.boundingBox?.contains(s.endCoordinate) == true
        else (way.closedForGood || !s.riding && map.notHere.any { m ->
            val start = route.geometry.getOrNull(s.startIndex)
            start != null && start.distanceTo(m.at) <= SPOT && map.ways[m.wayId]?.let { w -> map.slopePieces(w).any { it.id == way.id } } == true
        })
    }

    // MARK: missing

    fun missing(m: MissingWay, start: Coordinate, resortId: String, user: String, now: Double): Contribution =
        Contribution.create(ContributionKind.MISSING_WAY, resortId, null, start, json.encodeToString(MissingWay.serializer(), m), user, now)

    fun missing(c: Contribution): MissingWay? =
        if (c.kind != ContributionKind.MISSING_WAY) null else runCatching { json.decodeFromString(MissingWay.serializer(), c.value) }.getOrNull()

    /** The way [c] became on my map. */
    fun wayId(c: Contribution): String = MINE + c.id

    /** What I added that is now [way], or null when the map has it by itself. */
    fun added(way: MapWay, all: List<Contribution>): Contribution? = all.firstOrNull { it.kind == ContributionKind.MISSING_WAY && wayId(it) == way.id }

    /** Added here and not drawn yet. */
    fun waiting(all: List<Contribution>, resortId: String?): List<Contribution> =
        all.filter { it.resortId == resortId && missing(it)?.line?.isEmpty() == true }

    /** [waiting] ones [track] has now been down (or up): with their line. */
    fun drawn(all: List<Contribution>, track: List<TrackPoint>, map: ResortMap): List<Contribution> =
        waiting(all, map.id).mapNotNull { c ->
            val m = missing(c)?.takeIf { it.placed } ?: return@mapNotNull null
            val line = trace(track, c.coordinate, map, m.lift) ?: return@mapNotNull null
            c.copy(value = json.encodeToString(MissingWay.serializer(), m.copy(line = line)))
        }

    /** What the team reads. */
    fun teamText(c: Contribution, map: ResortMap? = null): String {
        if (c.kind == ContributionKind.POINT_OF_INTEREST) return MapPlaces.teamText(c)
        if (c.kind == ContributionKind.NOT_HERE) return "Not here${if (c.value.isEmpty()) "" else ", at the end of ${c.value}"}: ${c.wayId?.let { map?.ways?.get(it)?.displayName } ?: "see the map"}"
        val m = missing(c) ?: return "Missing"
        val what = m.way("").displayName
        return "Missing on the map: $what" + (if (m.note.isEmpty()) "" else ". ${m.note}") +
            if (m.line.isEmpty()) "" else ". Drawn from their track: ${(Geo.pathLength(m.line) / 10).toInt() * 10} m"
    }

    // MARK: the rows on a card

    /** What's at the end of [d]'s way: what the map has, then what I said about it. */
    fun rows(d: WayDetails, map: ResortMap, all: List<Contribution>, sp: Speech): List<SpotRow> {
        val end = d.way.geometry.last()
        fun row(ways: List<MapWay>, said: Contribution? = null) = SpotRow(sp.shortName(ways.first()),
            if (said != null) sp.texts.notHereSaid else length(ways.flatMap(map::slopePieces).distinctBy { it.id }.sumOf { it.length }), ways, said)
        // The pieces of a named slope are one line, with the whole slope's length; unnamed ones are each their own, told
        // apart by their length. An unnamed bit that only links two slopes is nothing anyone would count.
        val here = d.leadsTo.filter { it.isLift || it.isNamed || it.length >= LINK }.groupBy { if (it.isNamed) sp.shortName(it) else it.id }.values.map { row(it) }
        val mine = all.filter { it.resortId == map.id && it.coordinate.distanceTo(end) <= SPOT }
        return here + mine.filter { it.kind == ContributionKind.NOT_HERE }.mapNotNull { c -> map.ways[c.wayId]?.let { row(listOf(it), c) } } +
            waiting(mine, map.id).map { c -> missing(c)!!.let { m -> SpotRow(sp.shortName(m.way("")), waitingText(m, sp), emptyList(), c, m) } }
    }

    fun waitingText(m: MissingWay, sp: Speech): String =
        if (!m.placed) sp.texts.missingSent else if (m.lift) sp.texts.missingWaitingLift else sp.texts.missingWaiting

    private fun goneByMe(map: ResortMap, all: List<Contribution>, user: String): List<MapWay> =
        map.ways.values.filter { w -> w.closedForGood && ClosedForGood.about(w, all)?.let { user in it.confirmations } == true }

    /** Off my map by my own word, for the end of the list of slopes and lifts: one per slope. */
    fun removed(map: ResortMap, all: List<Contribution>, user: String, sp: Speech): List<MapWay> =
        goneByMe(map, all, user).sortedBy { it.displayName }.distinctBy { if (it.isNamed) sp.shortName(it) else it.id }

    /**
     * The searchable list: [found] when it was opened, as each is now, so that one swiped away stays where it was. One gone
     * by someone else's word is left out. [before]: also the slopes and/or lifts I took off my map earlier, at the end.
     */
    fun list(found: List<MapWay>, map: ResortMap, all: List<Contribution>, user: String, sp: Speech, before: Boolean, slopes: Boolean, lifts: Boolean): List<ListRow> {
        val added = all.filter { it.kind == ContributionKind.MISSING_WAY }.associateBy { wayId(it) }
        val mine = goneByMe(map, all, user).mapTo(HashSet()) { it.id }
        val rows = found.mapNotNull { map.ways[it.id] }.filter { !it.closedForGood || it.id in mine }
            .map { ListRow(it, it.closedForGood, added[it.id]) }
        if (!before) return rows
        val ids = rows.mapTo(HashSet()) { it.way.id }
        // A slope swiped just now is there already, by any of its pieces.
        return rows + removed(map, all, user, sp).filter { w -> (if (w.isLift) lifts else slopes) && map.slopePieces(w).none { it.id in ids } && w.id !in ids }.map { ListRow(it, true, null) }
    }

    private fun length(m: Double): String = if (m >= 1000) "${kotlin.math.round(m / 100) / 10} km" else "${kotlin.math.round(m / 10).toInt() * 10} m"

    /** Shorter than this (m), an unnamed slope is a link. */
    private const val LINK = 120.0

    // MARK: drawing it

    /** On a slope or lift the map has, when this close to it (m). */
    private const val ON_KNOWN = 22.0
    /** Along a known one for this far (m), the new one has ended: less is only crossing it. */
    private const val JOINED = 60.0
    /** Shorter than this away from everything known, it isn't one (m). */
    private const val SHORTEST = 120.0
    /** Two fixes further apart than this don't say what's in between (m). */
    private const val HOLE = 200.0

    /**
     * The stretch of [track] that starts at [start], leaves everything [map] knows and ends where it's back on it:
     * downhill for a slope, uphill for a [lift]. The latest one, or null when it hasn't been skied yet.
     */
    fun trace(track: List<TrackPoint>, start: Coordinate, map: ResortMap, lift: Boolean): List<Coordinate>? {
        val passes = mutableListOf<Int>()
        var best = -1
        for (i in track.indices) {
            val d = track[i].coordinate.distanceTo(start)
            if (d <= SPOT / 2) { if (best < 0 || d < track[best].coordinate.distanceTo(start)) best = i }
            else if (best >= 0) { passes += best; best = -1 }
        }
        if (best >= 0) passes += best
        if (passes.isEmpty()) return null
        val box = BoundingBox.enclosing(track.subList(passes.first(), track.size).map { it.coordinate })?.expanded(ON_KNOWN * 2) ?: return null
        val known = map.ways.values.filter { w -> w.type != WayType.CONNECTOR && !w.closedForGood && w.geometry.size >= 2 &&
            BoundingBox.enclosing(w.geometry)?.let { it.minLatitude <= box.maxLatitude && it.maxLatitude >= box.minLatitude &&
                it.minLongitude <= box.maxLongitude && it.maxLongitude >= box.minLongitude } == true }
        return passes.asReversed().firstNotNullOfOrNull { traceFrom(track, it, known, lift) }
    }

    private fun traceFrom(track: List<TrackPoint>, from: Int, known: List<MapWay>, lift: Boolean): List<Coordinate>? {
        var left = from       // the last fix before it leaves what's known
        var away = 0.0        // metres off everything known
        var along = 0.0       // metres on something known, since it was last off
        var joined = -1       // where it came back
        var same = emptyList<MapWay>() // on these all that way: crossing three slopes in a row isn't being on one
        var end = -1
        for (i in from + 1 until track.size) {
            val step = track[i].coordinate.distanceTo(track[i - 1].coordinate)
            if (step > HOLE) break
            val on = known.filter { Geo.distanceToPath(track[i].coordinate, it.geometry) <= ON_KNOWN }
            if (on.isEmpty()) { away += step; along = 0.0; joined = -1; same = on; continue }
            val still = same.filter { it in on }
            if (still.isEmpty()) { along = 0.0; joined = i }
            same = still.ifEmpty { on }
            if (away < SHORTEST) {
                // Still on the way there, or it only strayed off a known slope for a moment.
                along += step
                if (along > JOINED) away = 0.0
                if (away == 0.0) left = i
                if (track[i].coordinate.distanceTo(track[from].coordinate) > 2 * SPOT) return null
                continue
            }
            along += step
            if (along >= JOINED) { end = joined; break }
        }
        // Or the track stops right where it's back: the end of the run at a lift, or of the day.
        if (end < 0) end = joined
        if (end < 0 || away < SHORTEST) return null
        val stretch = track.subList(left, end + 1)
        val drop = stretch.first().altitude?.let { a -> stretch.last().altitude?.let { a - it } }
        if (drop != null && (if (lift) -drop else drop) < 10) return null
        return LiveTrack.simplify(stretch.map { it.coordinate }, if (lift) 12.0 else 6.0).takeIf { it.size >= 2 }
    }

    /** How far (m) the ends of a drawn one may be from the slopes and lifts they lead to. */
    private const val REACH = 60.0

    /** How high the points of a drawn [line] are: the ground of the map at its two ends, evenly in between. Every node has a
     * height or the map goes back to guessing them all ([ResortMap.terrain]). */
    private fun heights(map: ResortMap, line: List<Coordinate>): List<Double> {
        if (map.terrain.isEmpty() || map.terrain.size != map.nodes.size) return emptyList()
        fun ground(p: Coordinate) = map.terrain[map.nodes.indices.minBy { map.nodes[it].distanceTo(p) }]
        val from = ground(line.first())
        val to = ground(line.last())
        val length = Geo.pathLength(line).coerceAtLeast(1.0)
        var gone = 0.0
        return line.indices.map { i ->
            if (i > 0) gone += line[i - 1].distanceTo(line[i])
            from + (to - from) * gone / length
        }
    }

    /** [map] with what I added and my track drew, joined to what's at its two ends. */
    internal fun add(map: ResortMap, all: List<Contribution>): ResortMap {
        var out = map
        for (c in all) {
            val m = missing(c)?.takeIf { it.line.size >= 2 } ?: continue
            val way = m.way(wayId(c))
            if (way.id in out.ways) continue
            val nodes = out.nodes.toMutableList()
            val edges = out.edges.toMutableList()
            val ways = out.ways.toMutableMap()
            val first = nodes.size
            nodes += m.line
            ways[way.id] = way
            for (i in 1 until m.line.size) edges += MapEdge(first + i - 1, first + i, way.id, m.line[i - 1].distanceTo(m.line[i]), m.lift && i == 1)
            fun join(end: Int, into: Boolean) {
                val p = nodes[end]
                (0 until first).filter { out.nodes[it].distanceTo(p) <= REACH }.sortedBy { out.nodes[it].distanceTo(p) }.take(8).forEach { n ->
                    val link = "${way.id}-${if (into) "in" else "out"}-$n"
                    val (a, b) = if (into) n to end else end to n
                    ways[link] = MapWay(link, WayType.CONNECTOR, provenance = Provenance.COMMUNITY, geometry = listOf(nodes[a], nodes[b]))
                    edges += MapEdge(a, b, link, nodes[a].distanceTo(nodes[b]), false)
                }
            }
            join(first, into = true); join(nodes.lastIndex, into = false)
            out = out.copy(nodes = nodes, edges = edges, ways = ways, terrain = out.terrain + heights(out, m.line))
        }
        return out
    }
}
