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
)

/** Smart Meet Up: individual routes for the whole group to one meeting point. */
class MeetUpPlanner(val router: Router, val conditions: RoutingConditions) {
    /** Positions older than this (s) are reported as stale. */
    var staleAfter = 180.0

    /** Routes everyone to a chosen meeting point. */
    fun plan(group: List<Participant>, node: Int, name: String): MeetUpPlan =
        makePlan(group, trees(group), node, name)

    /**
     * Recommends meeting points minimising the latest arrival, then total travel (near-ties within a
     * minute go to the option with less total travel, avoiding detours for everyone to save one
     * person a few seconds). Returns up to [limit] options at least [minSeparation] m apart.
     */
    fun recommend(
        group: List<Participant>,
        candidates: List<PointOfInterest> = router.map.pointsOfInterest.filter { it.kind != PointOfInterest.Kind.RENTAL }, // a shop isn't where to wait
        limit: Int = 3,
        minSeparation: Double = 250.0,
    ): List<MeetUpPlan> {
        if (group.isEmpty() || candidates.isEmpty()) return emptyList()
        val trees = trees(group)
        data class Score(val poi: PointOfInterest, val worst: Double, val sum: Double)
        val scored = candidates.mapNotNull { poi ->
            var worst = 0.0
            var sum = 0.0
            for (t in trees) {
                val c = t.costTo(poi.nodeId)
                if (!c.isFinite()) return@mapNotNull null
                worst = max(worst, c)
                sum += c
            }
            Score(poi, worst, sum)
        }.sortedWith { a, b ->
            if (abs(a.worst - b.worst) > 60) a.worst.compareTo(b.worst) else a.sum.compareTo(b.sum)
        }
        val picked = mutableListOf<PointOfInterest>()
        for (s in scored) {
            if (picked.size >= limit) break
            if (picked.all { it.coordinate.distanceTo(s.poi.coordinate) >= minSeparation }) picked += s.poi
        }
        return picked.map { makePlan(group, trees, it.nodeId, router.speech.poiName(it, router.map)) }
    }

    fun staleParticipants(group: List<Participant>): List<Participant> =
        group.filter { conditions.now - it.updatedAt > staleAfter }

    private fun trees(group: List<Participant>) = group.map { router.tree(it.position, it.profile, conditions) }

    private fun makePlan(group: List<Participant>, trees: List<ShortestPathTree>, node: Int, name: String): MeetUpPlan {
        val routes = LinkedHashMap<String, Route>()
        val unreachable = mutableListOf<String>()
        group.zip(trees).forEach { (p, t) ->
            val r = router.route(node, t, p.profile, conditions)
            if (r != null) routes[p.id] = r else unreachable += p.id
        }
        val durations = routes.values.map { it.duration }
        return MeetUpPlan(node, name, routes, unreachable, durations.maxOrNull() ?: 0.0)
    }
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
