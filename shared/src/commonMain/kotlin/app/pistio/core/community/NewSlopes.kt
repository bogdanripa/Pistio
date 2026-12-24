package app.pistio.core.community

import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import app.pistio.core.Geo
import app.pistio.core.TrackPoint
import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.LiveTrack
import app.pistio.core.activity.SkiDay
import app.pistio.core.i18n.Speech
import app.pistio.core.map.Provenance
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/** A stretch skied where the map has nothing: from the known slope or lift it left to the one it came back to. */
data class UnknownRun(val line: List<Coordinate>, val drop: Double?)

/**
 * Slopes the map doesn't have, learned from finished ski days: the server (foundslopes.js) puts together what several people skied.
 *
 * Only a stretch that starts and ends at something on the map counts, so the way to a home, a hotel or a car never leaves
 * the phone. It must be long enough, downhill and well away from what's known: people ski the edge of a wide slope too.
 */
object NewSlopes {
    /** On a known slope, when this close to its line (m). */
    private const val ON_KNOWN = 22.0
    /** At a lift, when this close to either station (m). */
    private const val AT_LIFT = 60.0
    /** Along the same known slope for this far (m), the stretch has ended: less is only crossing it. */
    private const val JOINED = 60.0
    /** This much of it (m) has to be off the known ones... */
    private const val SHORTEST = 250.0
    /** ...and this much (m) further than [CLEAR] from them: a slope can be a hundred metres wide. */
    private const val CLEAR_FOR = 150.0
    private const val CLEAR = 50.0
    private const val LONGEST = 8000.0
    private const val MIN_DROP = 30.0
    /** Climbing more than this on the way (m), it was a lift or a walk. */
    private const val MAX_CLIMB = 30.0
    /** Two fixes further apart than this don't say what's in between (m). */
    private const val HOLE = 200.0
    /** Fixes less sure than this say nothing (m). */
    private const val UNSURE = 35.0

    /** POST /api/found-runs body for a finished [day], or null when nothing was skied off the map. The date goes along, never the time of day. */
    fun body(day: SkiDay, map: ResortMap): String? = body(day, map, TimeZone.currentSystemDefault())

    fun body(day: SkiDay, map: ResortMap, zone: TimeZone): String? {
        val runs = find(day, map).ifEmpty { return null }
        return JsonObject(mapOf(
            "area" to JsonPrimitive(map.id),
            "day" to JsonPrimitive(Instant.fromEpochMilliseconds((day.start * 1000).toLong()).toLocalDateTime(zone).date.toString()),
            "runs" to JsonArray(runs.map { r ->
                JsonObject(buildMap {
                    put("line", JsonArray(r.line.map { JsonArray(listOf(JsonPrimitive(it.latitude), JsonPrimitive(it.longitude))) }))
                    r.drop?.let { put("drop", JsonPrimitive(round(it).toInt())) }
                })
            }),
        )).toString()
    }

    fun find(day: SkiDay, map: ResortMap): List<UnknownRun> {
        val box = around(map) ?: return emptyList()
        val points = day.points
        if (points.none { box.contains(it.coordinate) }) return emptyList()
        val known = Known(map)
        // Stops belong to the run they're on; a lift ride ends it.
        val out = mutableListOf<UnknownRun>()
        var from = 0
        for (lift in day.segments.filter { it.kind == ActivityKind.LIFT }) {
            out += between(points.subList(min(from, lift.startIndex), min(lift.startIndex + 1, points.size)), box, known)
            from = lift.endIndex
        }
        out += between(points.subList(min(from, points.size), points.size), box, known)
        return out
    }

    /** Where the map would have it: a slope it misses can be the outermost one. Further out there may be another resort's. */
    private fun around(map: ResortMap): BoundingBox? = map.boundingBox?.expanded(1000.0)

    private fun between(track: List<TrackPoint>, box: BoundingBox, known: Known): List<UnknownRun> {
        val p = track.filter { (it.horizontalAccuracy ?: 0.0) <= UNSURE }
        val out = mutableListOf<UnknownRun>()
        var left = -1           // the last fix before it leaves what's known; -1: it hasn't been on anything yet
        var away = 0.0          // metres off everything known since
        var along = 0.0         // metres on the same known one, since it was last off
        var joined = -1         // where it came back
        var same = emptySet<String>()
        fun emit() { if (left >= 0 && joined > left && away >= SHORTEST) run(p.subList(left, joined + 1), known)?.let { out += it } }
        fun restart(at: Int) { left = at; away = 0.0; along = 0.0; joined = -1; same = emptySet() }
        for (i in p.indices) {
            val step = if (i == 0) 0.0 else p[i].coordinate.distanceTo(p[i - 1].coordinate)
            if (step > HOLE || !box.contains(p[i].coordinate)) { emit(); restart(-1); if (!box.contains(p[i].coordinate)) continue }
            val on = known.at(p[i].coordinate)
            if (on.isEmpty()) {
                if (left >= 0) away += step
                along = 0.0; joined = -1; same = on
                continue
            }
            if (left < 0 || away == 0.0) { restart(i); continue }
            val still = same intersect on
            if (still.isEmpty()) { along = 0.0; joined = i; same = on } else { along += step; same = still }
            if (along >= JOINED) { emit(); restart(i) }
        }
        emit()
        return out
    }

    private fun run(stretch: List<TrackPoint>, known: Known): UnknownRun? {
        val line = stretch.map { it.coordinate }
        if (Geo.pathLength(line) > LONGEST) return null
        val altitudes = stretch.mapNotNull { it.altitude }
        val drop = if (altitudes.size < 2) null else altitudes.first() - altitudes.last()
        if (drop != null && drop < MIN_DROP) return null
        var low = Double.MAX_VALUE
        for (a in altitudes) { low = min(low, a); if (a - low > MAX_CLIMB) return null }
        val clear = line.zipWithNext().sumOf { (a, b) -> if (known.nothingWithin(b, CLEAR)) a.distanceTo(b) else 0.0 }
        if (clear < CLEAR_FOR) return null
        // To about a metre: enough to draw it.
        return UnknownRun(LiveTrack.simplify(line, 6.0).map { Coordinate(round(it.latitude * 1e5) / 1e5, round(it.longitude * 1e5) / 1e5) }, drop)
    }

    /**
     * The slopes and stations of a map, on a coarse grid. What I added myself isn't known yet (it counts as one of the
     * people who skied it), nor are the links the app drew between slopes.
     */
    private class Known(map: ResortMap) {
        private class Piece(val way: String, val a: Coordinate, val b: Coordinate, val reach: Double)

        private val lat0 = map.boundingBox?.center?.latitude ?: 0.0
        private val kx = cos(lat0 * PI / 180) * 111_320.0
        private val grid = HashMap<Long, MutableList<Piece>>()

        init {
            for (w in map.ways.values) {
                if (w.geometry.size < 2 || w.provenance == Provenance.COMMUNITY || w.provenance == Provenance.INFERRED) continue
                if (w.type == WayType.LIFT) for (end in listOf(w.geometry.first(), w.geometry.last())) put(Piece(w.id, end, end, AT_LIFT))
                else w.geometry.zipWithNext().forEach { (a, b) -> put(Piece(w.id, a, b, ON_KNOWN)) }
            }
        }

        private fun x(c: Coordinate) = floor(c.longitude * kx / CELL).toInt()
        private fun y(c: Coordinate) = floor(c.latitude * 110_540.0 / CELL).toInt()
        private fun key(x: Int, y: Int) = (x.toLong() shl 32) xor (y.toLong() and 0xffffffffL)

        private fun put(p: Piece) {
            for (x in min(x(p.a), x(p.b))..max(x(p.a), x(p.b))) for (y in min(y(p.a), y(p.b))..max(y(p.a), y(p.b)))
                grid.getOrPut(key(x, y)) { mutableListOf() } += p
        }

        private fun near(c: Coordinate): Sequence<Piece> = sequence {
            for (dx in -1..1) for (dy in -1..1) grid[key(x(c) + dx, y(c) + dy)]?.let { yieldAll(it) }
        }

        /** The slopes and lifts [c] is on or at. */
        fun at(c: Coordinate): Set<String> = near(c).filter { Geo.distanceToSegment(c, it.a, it.b) <= it.reach }.mapTo(HashSet()) { it.way }

        fun nothingWithin(c: Coordinate, metres: Double): Boolean = near(c).none { Geo.distanceToSegment(c, it.a, it.b) <= metres }

        private companion object { const val CELL = 150.0 }
    }

    // MARK: said once, before the first one is sent

    fun title(sp: Speech) = sp.texts.newSlopesTitle
    fun text(sp: Speech) = sp.texts.newSlopesText
    fun dontSend(sp: Speech) = sp.texts.newSlopesDont
}
