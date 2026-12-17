package app.pistio.core.activity

import app.pistio.core.Coordinate
import app.pistio.core.TrackPoint
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlin.math.PI
import kotlin.math.sin

/**
 * A made-up morning on [map] for the developer sign-in (screenshots, demos, reviewers far from snow):
 * the way from [from] to a few lifts and back, ridden at lift speed and skied at skiing speed, ending [end].
 */
object DemoDay {
    fun track(map: ResortMap, from: Coordinate, end: Double): List<TrackPoint> {
        val router = Router(map)
        val conditions = RoutingConditions(now = end)
        val lifts = map.ways.values.filter { it.type == WayType.LIFT && it.geometry.size > 1 }
            .sortedBy { it.geometry.first().distanceTo(from) }
        if (lifts.isEmpty()) return emptyList()
        // Three stops a few lifts apart, then home.
        val stops = listOfNotNull(lifts.getOrNull(3), lifts.getOrNull(8), lifts.getOrNull(1)).map { it.geometry.last() } + from
        val coords = mutableListOf<Pair<Coordinate, Double>>() // point, speed (m/s; <3 lift-ish handled below)
        val kinds = mutableListOf<WayType>()
        var at = from
        for (target in stops) {
            val node = map.nearestNode(target) ?: continue
            val route = router.route(at, node, SkierProfile.INTERMEDIATE, conditions) ?: continue
            for (s in route.steps) {
                val g = route.geometry.subList(s.startIndex.coerceIn(0, route.geometry.lastIndex), (s.endIndex + 1).coerceIn(1, route.geometry.size))
                for (c in g) { coords += c to 0.0; kinds += s.type }
            }
            at = route.geometry.lastOrNull() ?: at
        }
        if (coords.size < 2) return emptyList()
        // Walk the line at the right speed, a point every 2 s, climbing on lifts and dropping on slopes.
        val out = mutableListOf<TrackPoint>()
        var t = 0.0
        var alt = 1500.0
        var skied = 0.0
        out += TrackPoint(0.0, coords[0].first, alt, 5.0, 0.0)
        for (i in 1 until coords.size) {
            val a = coords[i - 1].first; val b = coords[i].first
            val d = a.distanceTo(b)
            if (d < 0.5) continue
            val kind = kinds[i]
            val speed = when (kind) {
                WayType.LIFT -> 5.0
                WayType.PISTE -> 11.0 + 5.5 * sin(skied / 180.0 * PI)
                WayType.CONNECTOR -> 1.4
            }
            val climb = when (kind) { WayType.LIFT -> 0.35; WayType.PISTE -> -0.22; WayType.CONNECTOR -> 0.0 }
            var done = 0.0
            while (done < d) {
                val stepLen = minOf(speed * 2.0, d - done)
                done += stepLen
                t += stepLen / speed
                if (kind == WayType.PISTE) skied += stepLen
                alt = (alt + climb * stepLen).coerceIn(1200.0, 2600.0)
                val f = done / d
                val c = Coordinate(a.latitude + (b.latitude - a.latitude) * f, a.longitude + (b.longitude - a.longitude) * f)
                out += TrackPoint(t, c, alt, 5.0, speed)
            }
        }
        val shift = end - t
        return out.map { it.copy(time = it.time + shift) }
    }
}
