package app.pistio.core.activity

import app.pistio.core.Coordinate
import app.pistio.core.TrackPoint
import app.pistio.core.map.MapWay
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
        val lifts = map.ways.values.filter { it.type == WayType.LIFT && it.geometry.size > 1 }
            .sortedBy { it.geometry.first().distanceTo(from) }
        if (lifts.isEmpty()) return emptyList()
        // Three stops a few lifts apart, then home.
        val stops = listOfNotNull(lifts.getOrNull(3), lifts.getOrNull(8), lifts.getOrNull(1)).map { it.geometry.last() } + from
        return through(map, from, stops, end)
    }

    /**
     * The same by the tops of the lifts called [names], in that order, down to [to] at [end] ([altitude] m): a morning
     * that keeps out of an ad picture's way, with [queue] seconds at every lift and one coffee of [coffee] seconds.
     */
    fun byLifts(map: ResortMap, names: List<String>, to: Coordinate, end: Double, altitude: Double, queue: Double, coffee: Double): List<TrackPoint> {
        val tops = names.mapNotNull { n -> map.ways.values.firstOrNull { it.type == WayType.LIFT && it.name?.contains(n, ignoreCase = true) == true }?.geometry?.lastOrNull() }
        if (tops.isEmpty()) return emptyList()
        val day = through(map, tops.first(), tops.drop(1) + to, end)
        fun lift(p: TrackPoint) = p.speed == 5.0
        val rides = (1 until day.size).filter { lift(day[it]) && !lift(day[it - 1]) }
        val out = mutableListOf<TrackPoint>()
        var late = 0.0
        for (i in day.indices) {
            if (i in rides) {
                val wait = if (i == rides[rides.size / 2]) queue + coffee else queue
                var w = 10.0
                while (w < wait) { out += day[i - 1].copy(time = day[i - 1].time + late + w, speed = 0.0); w += 10.0 }
                late += wait
            }
            out += day[i].copy(time = day[i].time + late)
        }
        // Down to where it ends: the climbs and drops counted back from there.
        var alt = altitude
        for (i in out.indices.reversed()) {
            out[i] = out[i].copy(time = out[i].time - late, altitude = alt)
            if (i > 0) { val d = out[i - 1].coordinate.distanceTo(out[i].coordinate); val v = out[i].speed ?: 0.0; alt += if (v == 5.0) -0.25 * d else if (v > 5.0) 0.18 * d else 0.0 }
        }
        return out
    }

    private fun through(map: ResortMap, from: Coordinate, stops: List<Coordinate>, end: Double): List<TrackPoint> {
        val router = Router(map)
        val conditions = RoutingConditions(now = end)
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

    /**
     * [track] stopped [into] seconds into its last lift ride that follows a run (lifts are ridden at 5 m/s), and
     * retimed to end at [end]: the live map mid-lift, for screenshots. The whole [track] when it has no such ride.
     */
    fun midLift(track: List<TrackPoint>, end: Double, into: Double = 45.0): List<TrackPoint> {
        fun lift(p: TrackPoint) = p.speed == 5.0
        val start = (1 until track.size).lastOrNull { i ->
            lift(track[i]) && !lift(track[i - 1]) && track.subList(maxOf(0, i - 120), i).any { (it.speed ?: 0.0) > 5.0 } &&
                track.drop(i).takeWhile(::lift).let { it.isNotEmpty() && it.last().time - track[i].time > into + 10 }
        } ?: return track
        val cut = track.filterIndexed { i, p -> i < start || p.time <= track[start].time + into }
        val shift = end - cut.last().time
        return cut.map { it.copy(time = it.time + shift) }
    }

    /**
     * A made-up day for the Logbook, for simulator screenshots of the day view (debug builds only; a demo morning
     * is never saved as a real day): 4 minutes in the queue at the bottom of [lift] with the phone standing still,
     * the ride up with a good fix only every [cabinFix] seconds (as a phone in a gondola records it), then the demo
     * morning from its top, ending [end].
     */
    fun loggedDay(map: ResortMap, lift: MapWay, end: Double, cabinFix: Double = 75.0): List<TrackPoint> {
        val g = lift.geometry
        if (g.size < 2) return emptyList()
        val after = track(map, g.last(), end)
        if (after.isEmpty()) return emptyList()
        val legs = g.zipWithNext()
        val length = legs.sumOf { (a, b) -> a.distanceTo(b) }
        val climb = 0.35 * length
        val speed = 4.5
        val t0 = after.first().time - length / speed - 2
        val ride = mutableListOf<TrackPoint>()
        var s = 0.0
        while (s <= length) {
            var rest = s
            var c = g.last()
            for ((a, b) in legs) {
                val d = a.distanceTo(b)
                if (rest <= d && d > 0) {
                    c = Coordinate(a.latitude + (b.latitude - a.latitude) * rest / d, a.longitude + (b.longitude - a.longitude) * rest / d)
                    break
                }
                rest -= d
            }
            ride += TrackPoint(t0 + s / speed, c, 1500.0 + climb * s / length, 5.0, speed)
            s += speed * 2
        }
        val every = maxOf(1, (cabinFix / 2).toInt())
        val sparse = ride.filterIndexed { i, _ -> i % every == 0 } + ride.last()
        val queue = listOf(TrackPoint(t0 - 240, g.first(), 1500.0, 5.0, 0.0), TrackPoint(t0 - 225, g.first(), 1500.5, 5.0, 0.0))
        // The morning's made-up altitudes start at 1500 m: from the top of this ride instead.
        return queue + sparse.distinctBy { it.time } + after.map { p -> p.copy(altitude = p.altitude?.plus(climb)) }
    }
}
