package app.pistio.core.routing

import app.pistio.core.Coordinate
import app.pistio.core.Geo
import app.pistio.core.map.MapEdge
import app.pistio.core.map.OperatingStatus
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import kotlinx.serialization.Serializable

/** How a skier moves: which slopes they accept and how fast they ski them. */
@Serializable
data class SkierProfile(
    val maxDifficulty: PisteDifficulty,
    /** Average speed along the slope (m/s), incl. turns and short pauses, at their level. */
    val cruisingSpeed: Double,
    /** Route over slopes whose difficulty the map doesn't know. */
    val allowUnknownDifficulty: Boolean = true,
    /** "Avoid black slopes": never on these (unless there is no other way, see [Router.routeRespecting]). */
    val avoid: Set<PisteDifficulty> = emptySet(),
    /** "Prefer red over black": these only when they save a lot of time. */
    val preferAvoid: Set<PisteDifficulty> = emptySet(),
) {
    fun accepts(d: PisteDifficulty?): Boolean =
        if (d == null) allowUnknownDifficulty else d <= maxDifficulty && d != PisteDifficulty.FREERIDE && d !in avoid

    /** Routing cost multiplier: a slope the skier would rather not take counts as [PREFER_AVOID_FACTOR] times longer. */
    fun weight(d: PisteDifficulty?): Double = if (d != null && d in preferAvoid) PREFER_AVOID_FACTOR else 1.0

    /** The same skier with the hard "avoid" lifted (no other way down). */
    fun relaxed(): SkierProfile = copy(avoid = emptySet(), preferAvoid = preferAvoid + avoid, maxDifficulty = PisteDifficulty.EXPERT)

    /** Slower on slopes near the skier's limit. */
    fun speedOn(d: PisteDifficulty?): Double {
        if (d == null) return cruisingSpeed * 0.85
        return when (maxDifficulty.ordinal - d.ordinal) {
            in Int.MIN_VALUE..0 -> cruisingSpeed * 0.75
            1 -> cruisingSpeed
            else -> cruisingSpeed * 1.1
        }
    }

    companion object {
        val BEGINNER = SkierProfile(PisteDifficulty.EASY, 3.5, allowUnknownDifficulty = false)
        val INTERMEDIATE = SkierProfile(PisteDifficulty.INTERMEDIATE, 6.0)
        val ADVANCED = SkierProfile(PisteDifficulty.EXPERT, 9.0)
        const val PREFER_AVOID_FACTOR = 4.0
    }
}

/** Live conditions that affect routing. Times are epoch seconds. */
data class RoutingConditions(
    val now: Double,
    /** Lifts stop boarding at this time (null: no limit). */
    val liftsCloseAt: Double? = null,
    /** Extra queue time (s) per lift way id. */
    val queueDelay: Map<String, Double> = emptyMap(),
    /** Closed by official status or verified reports, on top of [app.pistio.core.map.MapWay.status]. */
    val closedWays: Set<String> = emptySet(),
)

/** One instruction: "Ski Red 53 — 1.2 km, ~4 min". */
@Serializable
data class RouteStep(
    val wayId: String,
    val title: String,
    val type: WayType,
    val distance: Double,
    val duration: Double,
    val endCoordinate: Coordinate,
    /** Indices into [Route.geometry] where this step starts and ends. */
    val startIndex: Int = 0,
    val endIndex: Int = 0,
    /** Graph nodes where this step starts and ends (decision points for guidance). */
    val startNode: Int = -1,
    val endNode: Int = -1,
) {
    val instruction: String
        get() = when (type) {
            WayType.LIFT -> "Take $title"
            WayType.PISTE -> "Ski $title"
            WayType.CONNECTOR -> title
        }
}

@Serializable
data class Route(
    val steps: List<RouteStep>,
    /** Seconds. */
    val duration: Double,
    val distance: Double,
    val geometry: List<Coordinate>,
    val destinationNode: Int,
    /** Slopes on this route the skier asked to avoid: there was no other way ("Only way down includes black 12"). */
    val avoidedSlopes: List<String> = emptyList(),
    /** The lifts on it have closed for the day: this is the way for when they open. */
    val liftsClosed: Boolean = false,
) {
    /** The itinerary as [RouteLeg]s; links shorter than [minLink] metres are folded into a neighbour. */
    fun legs(map: ResortMap?, minLink: Double = 80.0): List<RouteLeg> = routeLegs(this, map, minLink)

    /** "Red 53 → Chairlift Fortini → Blue 12". */
    val summary: String
        get() = steps.filter { it.type != WayType.CONNECTOR }.joinToString(" → ") { it.title }
}

/** Shortest-time tree from one start; reuse it to route to many destinations. */
class ShortestPathTree internal constructor(
    internal val cost: DoubleArray,
    internal val viaEdge: IntArray,
    internal val startEdge: Map<Int, Int>,
) {
    fun isReachable(node: Int): Boolean = cost[node].isFinite()
    fun costTo(node: Int): Double = cost[node]
}

/** Dijkstra over the directed piste/lift graph; edge costs are travel times in seconds. */
class Router(val map: ResortMap) {
    companion object {
        /** From a hotel or the village, how far Pistio will send you on foot to reach the slopes (m). */
        const val WALK_RADIUS = 2_500.0
    }

    /** Walking / skating speed on connectors (m/s). */
    var connectorSpeed = 1.5
    private val outgoing: Array<MutableList<Int>> = Array(map.nodes.size) { mutableListOf() }

    init {
        map.edges.forEachIndexed { i, e -> outgoing[e.from] += i }
    }

    /** Travel time for this skier, or null when the edge may not be used. */
    fun edgeCost(e: MapEdge, profile: SkierProfile, conditions: RoutingConditions, elapsed: Double, weighted: Boolean = true): Double? {
        val way = map.ways[e.wayId] ?: return null
        if (way.status == OperatingStatus.CLOSED || way.id in conditions.closedWays) return null
        return when (way.type) {
            WayType.PISTE -> if (!profile.accepts(way.difficulty)) null else e.length / profile.speedOn(way.difficulty) * (if (weighted) profile.weight(way.difficulty) else 1.0)
            WayType.LIFT -> {
                val t = way.liftType ?: return null
                var cost = e.length / t.lineSpeed
                if (e.boardsLift) {
                    conditions.liftsCloseAt?.let { if (conditions.now + elapsed > it) return null }
                    cost += t.boardingTime + (conditions.queueDelay[way.id] ?: 0.0)
                }
                cost
            }
            WayType.CONNECTOR -> e.length / connectorSpeed
        }
    }

    /** Tree from a GPS position; the skier is snapped onto the nearby network. */
    fun tree(from: Coordinate, profile: SkierProfile, conditions: RoutingConditions, snapRadius: Double = 150.0): ShortestPathTree {
        data class Seed(val node: Int, val cost: Double, val edge: Int?)
        val seeds = mutableListOf<Seed>()
        map.nearestNode(from)?.let { n ->
            val d = map.nodes[n].distanceTo(from)
            if (d <= snapRadius) seeds += Seed(n, d / connectorSpeed, null)
        }
        // Partway along the nearest edge: finish that edge first.
        var best: Triple<Int, Double, Double>? = null
        map.edges.forEachIndexed { i, e ->
            val a = map.nodes[e.from]
            val b = map.nodes[e.to]
            val d = Geo.distanceToSegment(from, a, b)
            if (d <= 40 && (best == null || d < best!!.second)) {
                val total = a.distanceTo(b)
                best = Triple(i, d, if (total > 0) minOf(1.0, from.distanceTo(b) / total) else 0.0)
            }
        }
        best?.let { (i, _, frac) ->
            val e = map.edges[i]
            // Standing at a lift's bottom station is not riding it: board normally.
            val atBottom = e.boardsLift && map.nodes[e.from].distanceTo(from) < 50
            if (!atBottom) {
                edgeCost(e.copy(boardsLift = false), profile, conditions, 0.0)?.let { seeds += Seed(e.to, it * frac, i) }
            }
        }
        if (seeds.isEmpty()) {
            // In the village, off the slopes: walk to the nearest bits of the network (lift bases usually).
            map.nodes.indices.asSequence()
                .map { it to map.nodes[it].distanceTo(from) }
                .filter { it.second <= WALK_RADIUS }
                .sortedBy { it.second }
                .take(12)
                .forEach { (n, d) -> seeds += Seed(n, d / connectorSpeed, null) }
        }
        return dijkstra(seeds.map { Triple(it.node, it.cost, it.edge) }, profile, conditions)
    }

    fun tree(fromNode: Int, profile: SkierProfile, conditions: RoutingConditions): ShortestPathTree =
        dijkstra(listOf(Triple(fromNode, 0.0, null)), profile, conditions)

    private fun dijkstra(seeds: List<Triple<Int, Double, Int?>>, profile: SkierProfile, conditions: RoutingConditions): ShortestPathTree {
        val cost = DoubleArray(map.nodes.size) { Double.POSITIVE_INFINITY }
        val via = IntArray(map.nodes.size) { -1 }
        val startEdge = HashMap<Int, Int>()
        val heap = MinHeap()
        for ((node, c, edge) in seeds) {
            if (c < cost[node]) {
                cost[node] = c
                if (edge != null) startEdge[node] = edge else startEdge.remove(node)
                heap.push(c, node)
            }
        }
        while (true) {
            val (c, n) = heap.pop() ?: break
            if (c > cost[n]) continue
            for (ei in outgoing[n]) {
                val e = map.edges[ei]
                val w = edgeCost(e, profile, conditions, c) ?: continue
                val nc = c + w
                if (nc < cost[e.to]) {
                    cost[e.to] = nc
                    via[e.to] = ei
                    startEdge.remove(e.to)
                    heap.push(nc, e.to)
                }
            }
        }
        return ShortestPathTree(cost, via, startEdge)
    }

    /** Route to [node], merging consecutive edges of the same slope/lift into one step. */
    fun route(to: Int, tree: ShortestPathTree, profile: SkierProfile, conditions: RoutingConditions): Route? {
        if (!tree.isReachable(to)) return null
        val edgeIds = mutableListOf<Int>()
        var n = to
        var guard = 0
        while (tree.viaEdge[n] >= 0 && guard++ < map.edges.size) {
            val ei = tree.viaEdge[n]
            edgeIds += ei
            n = map.edges[ei].from
        }
        val partial = tree.startEdge[n]
        if (partial != null) edgeIds += partial
        edgeIds.reverse()

        val steps = mutableListOf<RouteStep>()
        val geometry = mutableListOf<Coordinate>()
        var elapsed = 0.0
        var distance = 0.0
        edgeIds.forEachIndexed { k, ei ->
            val e = map.edges[ei]
            val way = map.ways.getValue(e.wayId)
            // Real minutes here: preferences only steer the search, they don't make the ETA longer.
            val dt = if (k == 0 && partial != null) tree.cost[e.to] else edgeCost(e, profile, conditions, elapsed, weighted = false) ?: 0.0
            elapsed += dt
            distance += e.length
            if (geometry.isEmpty()) geometry += map.nodes[e.from]
            geometry += map.nodes[e.to]
            val last = steps.lastOrNull()
            if (last != null && (last.wayId == e.wayId || (last.type == WayType.CONNECTOR && way.type == WayType.CONNECTOR))) {
                steps[steps.size - 1] = last.copy(distance = last.distance + e.length, duration = last.duration + dt,
                    endCoordinate = map.nodes[e.to], endIndex = geometry.size - 1, endNode = e.to)
            } else {
                steps += RouteStep(e.wayId, way.displayName, way.type, e.length, dt, map.nodes[e.to],
                    startIndex = geometry.size - 2, endIndex = geometry.size - 1, startNode = e.from, endNode = e.to)
            }
        }
        return Route(steps, elapsed, distance, geometry, to)
    }

    /**
     * For a skier who isn't in the ski area yet: the way to [toNode] from a lift base, the ones nearest the
     * middle of the area first (that's where people usually arrive).
     */
    fun routeFromBase(toNode: Int, profile: SkierProfile, conditions: RoutingConditions): Route? {
        val middle = map.boundingBox?.center ?: return null
        val bases = map.ways.values.asSequence()
            .filter { it.isLift && it.geometry.isNotEmpty() }
            .map { it.geometry.first() }
            .sortedBy { it.distanceTo(middle) }
            .take(12)
        for (b in bases) directions(b, toNode, profile, conditions)?.let { return it }
        return null
    }

    /**
     * "Take me there": like [route], but after the lifts close it still gives the way (for when they open),
     * marked [Route.liftsClosed], rather than nothing.
     */
    fun directions(from: Coordinate, toNode: Int, profile: SkierProfile, conditions: RoutingConditions): Route? =
        route(from, toNode, profile, conditions)
            ?: conditions.liftsCloseAt?.let { route(from, toNode, profile, conditions.copy(liftsCloseAt = null))?.copy(liftsClosed = true) }

    fun route(from: Coordinate, toNode: Int, profile: SkierProfile, conditions: RoutingConditions): Route? =
        route(toNode, tree(from, profile, conditions), profile, conditions)
            ?: relaxedRoute(profile) { p -> route(toNode, tree(from, p, conditions), p, conditions) }

    /**
     * "Avoid black slopes" is firm, unless there is no other way at all: then the route is given anyway, naming
     * the slopes the skier wanted to avoid so the app can warn about them.
     */
    private fun relaxedRoute(profile: SkierProfile, plan: (SkierProfile) -> Route?): Route? {
        if (profile.avoid.isEmpty() && profile.maxDifficulty == PisteDifficulty.EXPERT) return null
        val r = plan(profile.relaxed()) ?: return null
        val avoided = r.steps.mapNotNull { st ->
            val d = map.ways[st.wayId]?.difficulty
            st.title.takeIf { st.type == WayType.PISTE && d != null && !profile.accepts(d) }
        }.distinct()
        return r.copy(avoidedSlopes = avoided)
    }
}

internal class MinHeap {
    private var keys = DoubleArray(64)
    private var vals = IntArray(64)
    private var size = 0

    fun push(k: Double, v: Int) {
        if (size == keys.size) { keys = keys.copyOf(size * 2); vals = vals.copyOf(size * 2) }
        var i = size++
        keys[i] = k; vals[i] = v
        while (i > 0) {
            val p = (i - 1) / 2
            if (keys[p] <= keys[i]) break
            swap(p, i); i = p
        }
    }

    fun pop(): Pair<Double, Int>? {
        if (size == 0) return null
        val top = keys[0] to vals[0]
        size--
        if (size > 0) {
            keys[0] = keys[size]; vals[0] = vals[size]
            var i = 0
            while (true) {
                val l = 2 * i + 1
                val r = l + 1
                var m = i
                if (l < size && keys[l] < keys[m]) m = l
                if (r < size && keys[r] < keys[m]) m = r
                if (m == i) break
                swap(i, m); i = m
            }
        }
        return top
    }

    private fun swap(a: Int, b: Int) {
        val k = keys[a]; keys[a] = keys[b]; keys[b] = k
        val v = vals[a]; vals[a] = vals[b]; vals[b] = v
    }
}

/** What a skier thinks of a slope colour: "avoid black slopes", "prefer red over black". */
enum class SlopeChoice(val en: String, val ro: String) {
    ALLOW("Fine", "Da"), PREFER_AVOID("Rather not", "Mai bine nu"), AVOID("Avoid", "Evită");
}

/** Route preferences per colour, set at onboarding from the skier's level and editable in Settings. */
data class RoutePreferences(
    val blue: SlopeChoice = SlopeChoice.ALLOW,
    val red: SlopeChoice = SlopeChoice.ALLOW,
    val black: SlopeChoice = SlopeChoice.ALLOW,
) {
    /** [base] gives the speed; colours decide the rest (the skier's own choice beats the level's limit). */
    fun applyTo(base: SkierProfile): SkierProfile {
        fun colours(c: SlopeChoice) = buildSet {
            if (blue == c) { add(PisteDifficulty.NOVICE); add(PisteDifficulty.EASY) }
            if (red == c) add(PisteDifficulty.INTERMEDIATE)
            if (black == c) { add(PisteDifficulty.ADVANCED); add(PisteDifficulty.EXPERT) }
        }
        return base.copy(maxDifficulty = PisteDifficulty.EXPERT, avoid = colours(SlopeChoice.AVOID), preferAvoid = colours(SlopeChoice.PREFER_AVOID))
    }

    /** These preferences with a spoken change applied ("avoid black slopes"): keys "blue", "red", "black". */
    fun with(changes: Map<String, SlopeChoice>) = RoutePreferences(
        blue = changes["blue"] ?: blue, red = changes["red"] ?: red, black = changes["black"] ?: black)

    /** "Avoid black slopes · Rather not red". Empty when everything is fine. */
    fun summary(s: app.pistio.core.i18n.Speech): String = listOfNotNull(
        line(blue, s.t("blue", "albastre"), s), line(red, s.t("red", "roșii"), s), line(black, s.t("black", "negre"), s),
    ).joinToString(" · ")

    private fun line(c: SlopeChoice, colour: String, s: app.pistio.core.i18n.Speech) = when (c) {
        SlopeChoice.ALLOW -> null
        SlopeChoice.PREFER_AVOID -> s.t("Rather not $colour", "Mai bine fără $colour")
        SlopeChoice.AVOID -> s.t("Avoid $colour", "Fără pârtii $colour")
    }

    companion object {
        /** A beginner shouldn't be sent down a black when a blue exists. */
        val BEGINNER = RoutePreferences(red = SlopeChoice.PREFER_AVOID, black = SlopeChoice.AVOID)
        val INTERMEDIATE = RoutePreferences(black = SlopeChoice.PREFER_AVOID)
        val ADVANCED = RoutePreferences()
    }
}

/**
 * One line of the itinerary: consecutive pieces of the same slope or lift merged, and short links
 * between them (a few metres of flat or a junction) folded in, so the list reads like the plan you'd
 * tell a friend: "Chairlift Fortini, then Red 53, then Blue 12".
 */
data class RouteLeg(
    val wayId: String,
    val title: String,
    val type: WayType,
    val difficulty: PisteDifficulty?,
    val distance: Double,
    val duration: Double,
    val startIndex: Int,
    val endIndex: Int,
) {
    fun instruction(s: app.pistio.core.i18n.Speech): String = when (type) {
        WayType.LIFT -> s.t("Take $title", "Urcă cu $title")
        WayType.PISTE -> s.t("Ski $title", "Coboară pe $title")
        WayType.CONNECTOR -> title
    }
}

/** The itinerary as [RouteLeg]s; links shorter than [minLink] metres are folded into a neighbour. */
internal fun routeLegs(route: Route, map: ResortMap?, minLink: Double): List<RouteLeg> {
    fun leg(st: RouteStep) = RouteLeg(st.wayId, st.title, st.type, map?.ways?.get(st.wayId)?.difficulty,
        st.distance, st.duration, st.startIndex, st.endIndex)
    fun RouteLeg.plus(o: RouteLeg) = copy(distance = distance + o.distance, duration = duration + o.duration,
        startIndex = minOf(startIndex, o.startIndex), endIndex = maxOf(endIndex, o.endIndex))
    fun sameWay(a: RouteLeg, b: RouteLeg) = a.type == b.type && a.title == b.title

    val out = ArrayList<RouteLeg>()
    var carry: RouteLeg? = null // a short link at the very start, waiting for the first real leg
    for (st in route.steps) {
        val l = leg(st)
        val last = out.lastOrNull()
        when {
            last != null && sameWay(last, l) -> out[out.size - 1] = last.plus(l)
            l.type == WayType.CONNECTOR && l.distance < minLink && last != null -> out[out.size - 1] = last.plus(l)
            l.type == WayType.CONNECTOR && l.distance < minLink -> carry = carry?.plus(l) ?: l
            else -> { out += carry?.let { c -> l.plus(c).copy(startIndex = minOf(c.startIndex, l.startIndex)) } ?: l; carry = null }
        }
    }
    if (out.isEmpty()) carry?.let { out += it }
    // Folding links can bring two pieces of the same slope together: merge them again.
    return out.fold(ArrayList()) { acc, l ->
        val last = acc.lastOrNull()
        if (last != null && sameWay(last, l)) acc[acc.size - 1] = last.plus(l) else acc += l
        acc
    }
}
