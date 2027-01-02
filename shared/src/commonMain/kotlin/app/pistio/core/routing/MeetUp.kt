package app.pistio.core.routing

import app.pistio.core.Coordinate
import app.pistio.core.Geo
import app.pistio.core.map.PointOfInterest
import kotlin.math.abs
import kotlin.math.max

data class Participant(
    val id: String,
    val displayName: String,
    val position: Coordinate,
    val profile: SkierProfile,
    /** Epoch seconds of the last position update. */
    val updatedAt: Double,
)

data class MeetUpPlan(
    val meetingNode: Int,
    val meetingName: String,
    /** Participant id → route. */
    val routes: Map<String, Route>,
    /** Participants who cannot get there with open lifts/slopes at their level. */
    val unreachable: List<String>,
    /** Seconds until the last person arrives — what the planner minimises. */
    val latestArrival: Double,
    /** When this was worked out (epoch seconds). Every time of day on the page counts from it, or the last person could be later than "everyone". */
    val madeAt: Double,
) {
    val everyoneAt: Double get() = madeAt + latestArrival
    fun arrival(route: Route): Double = madeAt + route.duration

    /**
     * Everyone's way for the map, in drawing order. Friends meet by skiing the same slopes, and lines of one width would
     * hide all but the top one: where several go the same way the lines lie on each other, wider the further down, so
     * each one's colour shows at the edges. [people] are the ids in the order of their colours; the first is on top.
     */
    fun lines(people: List<String>): List<MeetUpLine> {
        val on = HashMap<Pair<Coordinate, Coordinate>, MutableList<Int>>()
        fun piece(a: Coordinate, b: Coordinate) = if (compareValuesBy(a, b, { it.latitude }, { it.longitude }) <= 0) a to b else b to a
        val ways = people.map { routes[it]?.geometry.orEmpty() }
        ways.forEachIndexed { i, g -> g.zipWithNext { a, b -> on.getOrPut(piece(a, b)) { mutableListOf() }.let { if (i !in it) it += i } } }
        val out = mutableListOf<MeetUpLine>()
        ways.forEachIndexed { i, g ->
            var from = 0
            fun width(at: Int): Double = on.getValue(piece(g[at], g[at + 1])).let { LINE + it.indexOf(i) * minOf(EDGE, MOST / max(1, it.size - 1)) }
            for (at in 1 until g.size) if (at == g.size - 1 || width(at) != width(from)) {
                out += MeetUpLine(i, g.subList(from, at + 1), width(from))
                from = at
            }
        }
        // Mine last: a friend's line of the same width, joining or crossing, doesn't cover it.
        return out.sortedWith(compareByDescending<MeetUpLine> { it.width }.thenByDescending { it.person })
    }

    private companion object {
        /** In screen points: one line, how much wider the next one under it, and how much wider the lowest at most. */
        const val LINE = 5.0
        const val EDGE = 4.0
        const val MOST = 15.0
    }
}

/** A stretch of the way of [person] (their place in the group), [width] screen points wide. */
data class MeetUpLine(val person: Int, val points: List<Coordinate>, val width: Double)

/** Smart Meet Up: individual routes for the whole group to one meeting point. */
class MeetUpPlanner(val router: Router, val conditions: RoutingConditions) {
    /** Positions older than this (s) are reported as stale. */
    var staleAfter = 180.0

    /** Routes everyone to a chosen meeting point. */
    fun plan(group: List<Participant>, node: Int, name: String): MeetUpPlan =
        makePlan(group.map { ways(it) { t -> t.costTo(node).isFinite() } }, node, name)

    /**
     * Recommends meeting points nobody has to walk to where there are any, minimising the latest arrival, then total travel (near-ties within a
     * minute go to the option with less total travel, avoiding detours for everyone to save one
     * person a few seconds). Returns up to [limit] options at least [minSeparation] m apart, each with its own name.
     */
    fun recommend(
        group: List<Participant>,
        candidates: List<PointOfInterest> = router.map.pointsOfInterest.filter { it.kind != PointOfInterest.Kind.RENTAL }, // a shop isn't where to wait
        limit: Int = 3,
        minSeparation: Double = 250.0,
    ): List<MeetUpPlan> {
        if (group.isEmpty() || candidates.isEmpty()) return emptyList()
        val ways = group.map { ways(it) { t -> candidates.any { c -> t.costTo(c.nodeId).isFinite() } } }
        data class Score(val poi: PointOfInterest, val worst: Double, val sum: Double)
        val scored = candidates.mapNotNull { poi ->
            var worst = 0.0
            var sum = 0.0
            for (w in ways) {
                val c = w.tree.effortTo(poi.nodeId)
                if (!c.isFinite()) return@mapNotNull null
                worst = max(worst, c)
                sum += c
            }
            Score(poi, worst, sum)
        }
        val ranked = ranked(scored, { it.worst }, { it.sum })
        val picked = mutableListOf<PointOfInterest>()
        for (s in ranked) {
            if (picked.size >= limit) break
            // Two places can share a name (a hut mapped twice, or its bar): only the better one, or nobody could tell them apart.
            if (picked.all { it.coordinate.distanceTo(s.poi.coordinate) >= minSeparation && !name(it).equals(name(s.poi), ignoreCase = true) }) picked += s.poi
        }
        return picked.map { makePlan(ways, it.nodeId, name(it)) }
    }

    private fun name(poi: PointOfInterest): String = router.speech.poiName(poi, router.map).trim()

    fun staleParticipants(group: List<Participant>): List<Participant> =
        group.filter { conditions.now - it.updatedAt > staleAfter }

    private class Ways(val person: Participant, val profile: SkierProfile, val tree: ShortestPathTree)

    /**
     * Everywhere [p] can get to. Standing on a slope above their level (a red skier on a black), nowhere is: then the
     * way off it counts too, as their own phone guides them ([Router.routeRespecting]). One friend there left the whole
     * group without a meeting point.
     */
    private fun ways(p: Participant, enough: (ShortestPathTree) -> Boolean): Ways {
        val own = Ways(p, p.profile, router.tree(p.position, p.profile, conditions))
        if (enough(own.tree)) return own
        val relaxed = p.profile.relaxed()
        return Ways(p, relaxed, router.tree(p.position, relaxed, conditions)).takeIf { enough(it.tree) } ?: own
    }

    private fun makePlan(ways: List<Ways>, node: Int, name: String): MeetUpPlan {
        val routes = LinkedHashMap<String, Route>()
        val unreachable = mutableListOf<String>()
        ways.forEach { w ->
            val r = router.route(node, w.tree, w.profile, conditions, 0.0, w.person.position)
            if (r != null) routes[w.person.id] = r else unreachable += w.person.id
        }
        val durations = routes.values.map { it.duration }
        return MeetUpPlan(node, name, routes, unreachable, durations.maxOrNull() ?: 0.0, conditions.now)
    }
}

/**
 * The earliest [worst] first, and among those within a minute of it the smallest [sum]; then the same for the rest.
 * Not one comparison "a minute apart, or else by sum": that has no order (A before B before C before A), and sorting a
 * resort's dozens of huts with it crashed ("Comparison method violates its general contract!").
 */
internal fun <T> ranked(all: List<T>, worst: (T) -> Double, sum: (T) -> Double): List<T> {
    val out = ArrayList<T>(all.size)
    var tie = ArrayList<T>()
    for (x in all.sortedBy(worst)) {
        if (tie.isNotEmpty() && worst(x) - worst(tie[0]) > 60) { out += tie.sortedBy(sum); tie = ArrayList() }
        tie += x
    }
    return out + tie.sortedBy(sum)
}

/** Follows a skier along their route: detects wrong turns (filtering GPS jitter) and arrival. */
class RouteProgress(val route: Route) {
    enum class State { ON_ROUTE, OFF_ROUTE, ARRIVED }

    /** Metres from the route that count as a wrong turn (GPS on a slope is good to ~15 m). */
    var offRouteThreshold = 40.0
    var offRouteFixesRequired = 3
    /** ...and for at least this long (s), so one bad fix or a quick swerve doesn't reroute. */
    var offRouteSeconds = 10.0
    private var offRouteCount = 0
    private var offSince: Double? = null

    fun update(position: Coordinate): State = update(position, null)

    /** [time] in epoch seconds; without it only the fix count applies. */
    fun update(position: Coordinate, time: Double?): State {
        val dest = route.geometry.lastOrNull() ?: return State.ARRIVED
        if (position.distanceTo(dest) < 40) return State.ARRIVED
        val d = Geo.distanceToPath(position, route.geometry)
        if (d > offRouteThreshold) {
            offRouteCount++
            if (offSince == null) offSince = time
        } else {
            offRouteCount = 0; offSince = null
        }
        val longEnough = time == null || offSince == null || time - offSince!! >= offRouteSeconds
        return if (offRouteCount >= offRouteFixesRequired && longEnough) State.OFF_ROUTE else State.ON_ROUTE
    }

    companion object {
        /** Whether an ETA change (seconds) is worth notifying the group about. */
        fun isMaterialChange(old: Double, new: Double): Boolean = abs(new - old) >= max(120.0, old * 0.2)
    }
}
