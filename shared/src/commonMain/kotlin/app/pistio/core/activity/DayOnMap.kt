package app.pistio.core.activity

import app.pistio.core.Coordinate
import app.pistio.core.Geo
import app.pistio.core.TrackPoint
import app.pistio.core.map.MapWay
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** One stretch of a recorded day, placed on the resort map. Times are epoch seconds. */
data class DayLeg(
    val kind: ActivityKind,
    val start: Double,
    val end: Double,
    /** The lift ridden or slope skied; null when the track is away from every mapped slope or lift. */
    val way: MapWay?,
    val distance: Double,
    /** Metres climbed (lifts) or descended (slopes), from smoothed altitude. */
    val vertical: Double,
    /** Lifts: time standing still near the bottom station just before boarding. */
    val waitBefore: Double = 0.0,
    val from: Coordinate,
    val to: Coordinate,
) {
    val duration: Double get() = end - start
    val speed: Double get() = if (duration > 0) distance / duration else 0.0
}

/**
 * Places a recorded day on the map: which lifts were ridden, which slopes were skied, how long the
 * lift queues were, and where the track left every mapped slope (a gap in the map, or off-piste).
 *
 * Each point is matched to the nearest lift (on lift segments) or slope (on skiing segments) within
 * [Config.liftMatch] / [Config.pisteMatch] metres. Runs of the same match shorter than
 * [Config.minLeg] seconds are absorbed into their neighbours, so a skier crossing another slope
 * doesn't count as skiing it.
 */
class DayOnMap(private val map: ResortMap, private val config: Config = Config()) {
    data class Config(
        val liftMatch: Double = 80.0,
        val pisteMatch: Double = 40.0,
        val minLeg: Double = 25.0,
        val waitRadius: Double = 120.0,
    )

    private companion object {
        /** Fixes further apart than this (s) leave a gap: nothing is known about the time between them. */
        const val GAP = 60.0
        /** Legs this close (s) are back to back. */
        const val TOUCH = 5.0
    }

    private val index = EdgeIndex(map)

    fun legs(points: List<TrackPoint>, segments: List<ActivitySegment> = ActivitySegmenter().segment(points)): List<DayLeg> {
        if (points.size < 2) return emptyList()
        val alt = ActivitySegmenter().smoothedAltitudes(points)
        val out = mutableListOf<DayLeg>()
        for ((k, seg) in segments.withIndex()) {
            if (seg.kind == ActivityKind.STOPPED) continue
            val lift = seg.kind == ActivityKind.LIFT
            val ids = Array(seg.endIndex - seg.startIndex + 1) { j ->
                val p = points[seg.startIndex + j].coordinate
                index.nearest(p, if (lift) config.liftMatch else config.pisteMatch) { w ->
                    if (lift) w.type == WayType.LIFT else w.type != WayType.LIFT
                }?.id
            }
            for (run in smooth(ids, points, seg.startIndex)) {
                val a = seg.startIndex + run.first
                val b = seg.startIndex + run.last
                val way = ids[run.first]?.let { map.ways[it] }
                val wait = if (lift && run.first == 0 && way != null) waitBefore(points, segments, k, way) else 0.0
                var dist = 0.0
                for (i in a + 1..b) {
                    val d = points[i - 1].coordinate.distanceTo(points[i].coordinate)
                    val dt = points[i].time - points[i - 1].time
                    if (dt > 0 && d / dt <= StatsCalculator.MAX_PLAUSIBLE_SPEED) dist += d // skip GPS jumps
                }
                // A ride's last good fix can be short of the top (no fix in the cabin's last minute): it ends where
                // the next stretch starts.
                val end = if (lift && run.last == ids.lastIndex && seg.end - points[b].time > 2) seg.end else points[b].time
                out += DayLeg(seg.kind, points[a].time, end, way, dist,
                    if (lift) max(0.0, alt[b] - alt[a]) else max(0.0, alt[a] - alt[b]), wait,
                    points[a].coordinate, points[b].coordinate)
            }
        }
        return joinCabinRides(out).map { if (it.kind == ActivityKind.LIFT) boarded(points, it) else it }
    }

    /**
     * A ride seen across a gap in the recording (paused while standing at the bottom, no good fix in the queue
     * or the cabin) starts where the gap starts, queue and all. When that makes it clearly longer than the lift
     * takes, it starts one ride time before it ended, never after the first fix past the gap: the rest was the queue.
     */
    private fun boarded(points: List<TrackPoint>, leg: DayLeg): DayLeg {
        val way = leg.way ?: return leg
        val type = way.liftType ?: return leg
        val ride = way.rideTime?.takeIf { it > 0 } ?: (way.length / type.lineSpeed)
        if (ride <= 0 || leg.duration <= ride * 1.3 + 60) return leg
        var i = indexAt(points, leg.start)
        while (i < points.lastIndex && points[i + 1].time <= leg.end && points[i + 1].time - points[i].time <= GAP) i++
        if (i >= points.lastIndex || points[i + 1].time > leg.end) return leg
        val start = minOf(points[i + 1].time, maxOf(leg.start, leg.end - ride))
        if (start <= leg.start) return leg
        return leg.copy(start = start, waitBefore = leg.waitBefore + (start - leg.start))
    }

    private fun indexAt(p: List<TrackPoint>, t: Double): Int {
        var lo = 0
        var hi = p.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (p[mid].time < t) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /**
     * One ride can still arrive in pieces (GPS drift in the cabin, a level stretch, a stop at a mid-station
     * the cabin passes through). Pieces of the same lift with only level travel along its line in between are one ride.
     */
    private fun joinCabinRides(legs: List<DayLeg>): List<DayLeg> {
        val out = mutableListOf<DayLeg>()
        var i = 0
        while (i < legs.size) {
            var cur = legs[i]
            val lift = cur.way
            if (cur.kind == ActivityKind.LIFT && lift != null) {
                var j = i + 1
                var last = i
                while (j < legs.size) {
                    val l = legs[j]
                    val along = Geo.distanceToPath(l.from, lift.geometry) <= config.liftMatch &&
                        Geo.distanceToPath(l.to, lift.geometry) <= config.liftMatch
                    if (!along || l.start - legs[last].end > 120) break
                    if (l.kind == ActivityKind.LIFT && (l.way == null || l.way.id == lift.id)) last = j
                    else if (l.kind == ActivityKind.LIFT || l.vertical > 30 || l.end - cur.end > 600) break
                    j++
                }
                if (last > i) {
                    val parts = legs.subList(i, last + 1)
                    cur = cur.copy(end = legs[last].end, to = legs[last].to, distance = parts.sumOf { it.distance },
                        vertical = parts.filter { it.kind == ActivityKind.LIFT }.sumOf { it.vertical })
                    i = last
                }
            }
            // A lift "ride" of a few seconds is noise at a station.
            if (!(cur.kind == ActivityKind.LIFT && cur.duration < 15 && cur.vertical < 10)) out += cur
            i++
        }
        return foldSlivers(out)
    }

    /**
     * A ride matched to the next lift's line (or a lift crossing above) for its first or last seconds (Grostè 1's
     * top station is Grostè 2's bottom one) is still one ride: a lift piece shorter than a lift ride with barely any
     * climb, right against another ride, joins it.
     */
    private fun foldSlivers(legs: List<DayLeg>): List<DayLeg> {
        val cfg = ActivitySegmenter.Config()
        fun sliver(l: DayLeg) = l.kind == ActivityKind.LIFT && l.duration < cfg.minLiftDuration && l.vertical < cfg.minLiftClimb / 2
        fun ride(l: DayLeg?) = l != null && l.kind == ActivityKind.LIFT && !sliver(l)
        val out = legs.toMutableList()
        var k = 0
        while (k < out.size) {
            val r = out[k]
            if (sliver(r)) {
                val prev = out.getOrNull(k - 1)?.takeIf { ride(it) && r.start - it.end <= TOUCH }
                val next = out.getOrNull(k + 1)?.takeIf { ride(it) && it.start - r.end <= TOUCH }
                if (prev != null) {
                    out[k - 1] = prev.copy(end = r.end, to = r.to, distance = prev.distance + r.distance, vertical = prev.vertical + r.vertical)
                    out.removeAt(k); continue
                }
                if (next != null) {
                    out[k + 1] = next.copy(start = r.start, from = r.from, distance = next.distance + r.distance,
                        vertical = next.vertical + r.vertical, waitBefore = maxOf(next.waitBefore, r.waitBefore))
                    out.removeAt(k); continue
                }
            }
            k++
        }
        return out
    }

    /** Groups matched ids into runs, absorbing short flickers (crossing another slope) into their neighbours. */
    private fun smooth(ids: Array<String?>, points: List<TrackPoint>, offset: Int): List<IntRange> {
        fun runs(): List<IntRange> {
            val r = mutableListOf<IntRange>()
            var s = 0
            for (i in 1..ids.size) if (i == ids.size || ids[i] != ids[s]) { r += s until i; s = i }
            return r
        }
        fun dur(r: IntRange) = points[offset + r.last].time - points[offset + r.first].time
        while (true) {
            val r = runs()
            if (r.size <= 1) return r
            val shortest = r.indices.filter { dur(r[it]) < config.minLeg }.minByOrNull { dur(r[it]) } ?: return r
            val prev = r.getOrNull(shortest - 1)
            val next = r.getOrNull(shortest + 1)
            // Prefer a matched neighbour, then the longer one.
            val target = listOfNotNull(prev, next).maxWith(compareBy<IntRange>({ ids[it.first] != null }, { dur(it) }))
            for (i in r[shortest]) ids[i] = ids[target.first]
        }
    }

    private fun waitBefore(points: List<TrackPoint>, segments: List<ActivitySegment>, k: Int, lift: MapWay): Double {
        var wait = 0.0
        var j = k - 1
        val bottom = lift.geometry.first()
        while (j >= 0 && segments[j].kind == ActivityKind.STOPPED) {
            val s = segments[j]
            if (points[s.endIndex].coordinate.distanceTo(bottom) > config.waitRadius) break
            // Waiting only since the last ride the pressure sensor saw.
            val hidden = Unseen.inStop(points, s).lastOrNull()?.second
            wait += if (hidden != null) max(0.0, s.end - hidden.end) else s.duration
            if (hidden != null) break
            j--
        }
        return wait
    }

    /** A coarse grid over the map's edges so each point checks only nearby ones. */
    private class EdgeIndex(private val map: ResortMap, private val cell: Double = 150.0) {
        private val lat0 = map.nodes.firstOrNull()?.latitude ?: 0.0
        private val kx = cos(lat0 * kotlin.math.PI / 180) * 111_320.0
        private val ky = 110_540.0
        private val grid = HashMap<Long, MutableList<Int>>()

        init {
            for ((i, e) in map.edges.withIndex()) {
                val a = map.nodes[e.from]
                val b = map.nodes[e.to]
                val x0 = cx(min(a.longitude, b.longitude)); val x1 = cx(max(a.longitude, b.longitude))
                val y0 = cy(min(a.latitude, b.latitude)); val y1 = cy(max(a.latitude, b.latitude))
                for (x in x0..x1) for (y in y0..y1) grid.getOrPut(key(x, y)) { mutableListOf() } += i
            }
        }

        private fun cx(lon: Double) = floor(lon * kx / cell).toInt()
        private fun cy(lat: Double) = floor(lat * ky / cell).toInt()
        private fun key(x: Int, y: Int) = (x.toLong() shl 32) xor (y.toLong() and 0xffffffffL)

        fun nearest(p: Coordinate, maxDistance: Double, accept: (MapWay) -> Boolean): MapWay? {
            val x = cx(p.longitude)
            val y = cy(p.latitude)
            var best: MapWay? = null
            var bestD = maxDistance
            for (dx in -1..1) for (dy in -1..1) {
                for (i in grid[key(x + dx, y + dy)] ?: continue) {
                    val e = map.edges[i]
                    val way = map.ways[e.wayId] ?: continue
                    if (!accept(way)) continue
                    val d = Geo.distanceToSegment(p, map.nodes[e.from], map.nodes[e.to])
                    if (d < bestD) { bestD = d; best = way }
                }
            }
            return best
        }
    }
}
