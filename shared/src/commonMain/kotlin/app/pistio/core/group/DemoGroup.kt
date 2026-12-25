package app.pistio.core.group

import app.pistio.core.Coordinate
import app.pistio.core.routing.Route
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile

/**
 * Simulated friends skiing down to a meeting point, so the regroup screen can be tried before the
 * live-location backend exists: one arrives quickly, one takes a few minutes, one stops halfway
 * for six minutes (to show the "hasn't moved" alert) and then carries on.
 */
class DemoGroup(router: Router, meetingPoint: Coordinate, private val start: Double, conditions: RoutingConditions) {
    private class Skier(val id: String, val name: String, val profile: SkierProfile, val route: Route, val pauseAt: Double, val pauseFor: Double)

    private val skiers: List<Skier>

    init {
        val map = router.map
        val target = map.nearestNode(meetingPoint)
        // Starting points uphill from which the meeting point is 1.5 to 8 minutes away.
        val candidates = if (target == null) emptyList() else map.nodes.indices
            .filter { it != target && map.nodes[it].distanceTo(meetingPoint) > 200 }
            .sortedBy { (it * 7919) % map.nodes.size } // deterministic shuffle
            .take(150)
            .mapNotNull { n -> router.route(map.nodes[n], target, SkierProfile.INTERMEDIATE, conditions) }
            .sortedBy { it.duration }
            .let { all -> all.filter { it.duration in 90.0..480.0 }.ifEmpty { all.filter { it.duration > 30 } } }
        val people = listOf(
            Triple("demo-emma", "Emma", SkierProfile.ADVANCED),
            Triple("demo-jack", "Jack", SkierProfile.INTERMEDIATE),
            Triple("demo-olivia", "Olivia", SkierProfile.INTERMEDIATE),
        )
        skiers = if (candidates.isEmpty()) emptyList() else people.mapIndexed { i, (id, name, profile) ->
            val route = candidates[(i * candidates.size / people.size).coerceAtMost(candidates.size - 1)]
            Skier(id, name, profile, route, pauseAt = if (i == 2) 0.4 else 2.0, pauseFor = if (i == 2) 360.0 else 0.0)
        }
    }

    fun fixes(now: Double): List<FriendFix> = skiers.map { s ->
        val elapsed = now - start
        val pauseStart = s.route.duration * s.pauseAt
        val moving = when {
            elapsed < pauseStart -> elapsed
            elapsed < pauseStart + s.pauseFor -> pauseStart
            else -> elapsed - s.pauseFor
        }
        val fraction = (moving / s.route.duration).coerceIn(0.0, 1.0)
        FriendFix(s.id, s.name, pointAlong(s.route.geometry, fraction), s.profile, now)
    }

    private fun pointAlong(g: List<Coordinate>, fraction: Double): Coordinate {
        if (g.size < 2) return g.first()
        val lengths = g.zipWithNext { a, b -> a.distanceTo(b) }
        var remaining = lengths.sum() * fraction
        for ((i, l) in lengths.withIndex()) {
            if (remaining <= l && l > 0) return lerp(g[i], g[i + 1], remaining / l)
            remaining -= l
        }
        return g.last()
    }

    private fun lerp(a: Coordinate, b: Coordinate, t: Double) =
        Coordinate(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t)
}
