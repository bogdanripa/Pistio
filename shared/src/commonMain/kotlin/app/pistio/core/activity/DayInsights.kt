package app.pistio.core.activity

import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import app.pistio.core.TrackPoint
import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay
import app.pistio.core.map.PisteMapStyle
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class DayEntryKind { RUN, LIFT, BREAK }

/**
 * One row of a day's timeline: a run (lift top to the next lift, short stops included), a lift ride, or a long
 * break. Indices are inclusive into the day's points; times are epoch seconds, distances metres, speeds m/s.
 */
data class DayEntry(
    val kind: DayEntryKind,
    /** Run number as counted in the stats (1, 2, …); 0 for lifts, breaks and flat stretches that aren't runs. */
    val number: Int,
    val startIndex: Int,
    val endIndex: Int,
    val start: Double,
    val end: Double,
    /** The slope skied furthest on this run, or the lift ridden. Null away from the map. */
    val way: MapWay?,
    /** Runs: every slope skied, in order. */
    val slopes: List<MapWay> = emptyList(),
    val distance: Double = 0.0,
    /** Metres descended (runs) or climbed (lifts). */
    val vertical: Double = 0.0,
    /** Runs: time moving; lifts: the ride. */
    val movingTime: Double = 0.0,
    /** Runs: time stopped inside the run; breaks: the break. */
    val pause: Double = 0.0,
    val topSpeed: Double = 0.0,
    /** Lifts: queue before boarding. */
    val wait: Double = 0.0,
    val box: BoundingBox? = null,
    /** Runs: the typical (median) moving speed, m/s ([StatsCalculator.typicalSpeed]); 0: not known. */
    val typicalSpeed: Double = 0.0,
) {
    val duration: Double get() = end - start
    /** Runs: the speed shown as "Typical": [typicalSpeed], else distance over moving time. */
    val averageSpeed: Double get() = when {
        kind != DayEntryKind.RUN -> 0.0
        typicalSpeed > 0 -> typicalSpeed
        movingTime > 0 -> distance / movingTime
        else -> 0.0
    }
    /** Seen by the GPS, so it can be drawn: not a ride only the pressure sensor knows of ([UnseenRides]). */
    val onTrack: Boolean get() = endIndex - startIndex > 1
    val isRun: Boolean get() = kind == DayEntryKind.RUN
    val isLift: Boolean get() = kind == DayEntryKind.LIFT
    val isBreak: Boolean get() = kind == DayEntryKind.BREAK
}

/** A stretch of track to draw: coloured like the slope it followed, lifts dark. [entry] indexes [DayInsights.entries]. */
data class TrackPiece(
    val kind: ActivityKind,
    val way: MapWay?,
    val startIndex: Int,
    val endIndex: Int,
    val path: List<Coordinate>,
    /** ARGB. */
    val color: Long,
    val lift: Boolean,
    val entry: Int,
)

/** A point on a chart: seconds since the start of what is charted, m/s, metres. */
data class ProfileSample(val seconds: Double, val speed: Double, val altitude: Double)

data class SlopeCount(val way: MapWay, val times: Int, val distance: Double)
data class LiftCount(val way: MapWay, val rides: Int, val rideTime: Double, val wait: Double)

/** Where the day's time went, in seconds. */
data class TimeSplit(val skiing: Double, val lifts: Double, val queues: Double, val breaks: Double) {
    val total: Double get() = skiing + lifts + queues + breaks
    fun fraction(part: Double): Double = if (total > 0) part / total else 0.0
}

/**
 * Everything the Logbook shows about one day, computed once so both apps show the same numbers: the timeline
 * (runs named after their slopes, lift rides with their queue), the track coloured by slope, and the day's
 * highlights. Stats and segments are recomputed from the stored points with the current rules.
 */
class DayInsights private constructor(
    val points: List<TrackPoint>,
    val segments: List<ActivitySegment>,
    val stats: SkiDayStats,
    val entries: List<DayEntry>,
    val pieces: List<TrackPiece>,
    internal val altitudes: DoubleArray,
    val hasAltitude: Boolean,
    /** Descents coloured by speed (drawn over the white edge of the run [pieces]); lifts stay in [pieces]. */
    val speedLines: List<SpeedLine> = emptyList(),
    /** The day's speed scale behind [speedLines], for the "slow → fast" legend. */
    val speedScale: SpeedBands.Scale = SpeedBands.Scale(3.0, 12.0),
    /** The track piece by piece in time order ([pieces] with their [speedLines]): draw each whole, one after another. */
    val units: List<TrackUnit> = emptyList(),
) {
    val runs: List<DayEntry> get() = entries.filter { it.isRun && it.number > 0 }
    val lifts: List<DayEntry> get() = entries.filter { it.isLift }

    val longestRun: DayEntry? get() = runs.maxByOrNull { it.distance }
    val fastestRun: DayEntry? get() = runs.maxByOrNull { it.topSpeed }

    /** The slope on the most runs (ties: the one skied furthest). */
    val mostSkiedSlope: SlopeCount?
        get() {
            val counts = HashMap<String, SlopeCount>()
            for (r in runs) for (w in r.slopes.distinctBy { slopeKey(it) }) {
                val key = slopeKey(w)
                val c = counts[key]
                counts[key] = SlopeCount(w, (c?.times ?: 0) + 1, (c?.distance ?: 0.0) + if (r.way?.let { slopeKey(it) } == key) r.distance else 0.0)
            }
            return counts.values.maxWithOrNull(compareBy<SlopeCount>({ it.times }, { it.distance }))
        }

    /** The lift ridden most (ties: most time on it). */
    val favouriteLift: LiftCount?
        get() = lifts.filter { it.way != null }.groupBy { it.way!!.id }.values
            .map { l -> LiftCount(l.first().way!!, l.size, l.sumOf { it.movingTime }, l.sumOf { it.wait }) }
            .maxWithOrNull(compareBy<LiftCount>({ it.rides }, { it.rideTime }))

    val timeSplit: TimeSplit
        get() {
            val ski = entries.filter { it.isRun }.sumOf { it.movingTime }
            val lift = lifts.sumOf { it.movingTime }
            val queue = lifts.sumOf { it.wait }
            val day = (points.lastOrNull()?.time ?: 0.0) - (points.firstOrNull()?.time ?: 0.0)
            return TimeSplit(ski, lift, queue, max(0.0, day - ski - lift - queue))
        }

    /** Altitude over the whole day, at most [maxSamples] points. */
    fun altitudeProfile(maxSamples: Int = 240): List<ProfileSample> {
        if (points.size < 2 || !hasAltitude) return emptyList()
        return profile(0, points.lastIndex, maxSamples)
    }

    /** Speed and altitude along one entry, at most [maxSamples] points. GPS jumps are left out of the speed. */
    fun profile(entry: DayEntry, maxSamples: Int = 120): List<ProfileSample> = profile(entry.startIndex, entry.endIndex, maxSamples)

    private fun profile(from: Int, to: Int, maxSamples: Int): List<ProfileSample> {
        if (to <= from) return emptyList()
        val acc = StatsCalculator.plausibleFixes(points, from, to)
        if (acc.size < 2) return emptyList()
        val t0 = points[from].time
        val raw = acc.mapIndexed { k, i ->
            val a = acc[max(0, k - 1)]
            val b = acc[min(acc.lastIndex, k + 1)]
            val dt = points[b].time - points[a].time
            var d = 0.0
            for (j in max(0, k - 1) + 1..min(acc.lastIndex, k + 1)) d += points[acc[j - 1]].coordinate.distanceTo(points[acc[j]].coordinate)
            ProfileSample(points[i].time - t0, if (dt > 0) min(d / dt, StatsCalculator.MAX_PLAUSIBLE_SPEED) else 0.0, altitudes[i])
        }
        if (raw.size <= maxSamples) return raw
        // Average into equal-time buckets.
        val span = raw.last().seconds.coerceAtLeast(1.0)
        val buckets = Array(maxSamples) { mutableListOf<ProfileSample>() }
        for (s in raw) buckets[min(maxSamples - 1, (s.seconds / span * maxSamples).toInt())] += s
        return buckets.filter { it.isNotEmpty() }.map { b ->
            ProfileSample(b.sumOf { it.seconds } / b.size, b.sumOf { it.speed } / b.size, b.sumOf { it.altitude } / b.size)
        }
    }

    companion object {
        /** Flat stretches that aren't runs are listed ("Skiing") only from this far (metres). */
        const val MIN_SKIING_ROW = 300.0

        /** Track colour away from every mapped slope. */
        const val UNMATCHED: Long = 0xFF4B5563
        /** Lifts ridden: dark. */
        const val LIFT: Long = PisteMapStyle.LIFT

        fun of(day: SkiDay, map: ResortMap?): DayInsights = of(day.points, day.liftQueues, map)

        fun of(points: List<TrackPoint>, queues: List<LiftQueue>, map: ResortMap?): DayInsights {
            val segmenter = ActivitySegmenter()
            val segments = segmenter.segment(points)
            val box = map?.boundingBox
            val onMap = map != null && box != null && points.isNotEmpty() && points.count { box.contains(it.coordinate) } * 2 >= points.size
            val huts = if (onMap) StatsCalculator.huts(map) else emptyList()
            val stats = StatsCalculator.compute(points, segments, segmenter, huts)
            val alt = segmenter.smoothedAltitudes(points)
            val hasAlt = points.any { it.altitude != null }
            if (points.size < 2) return DayInsights(points, segments, stats, emptyList(), emptyList(), alt, hasAlt)

            // Legs placed on the map (slope or lift for each stretch), or the bare segments off the map.
            val legs: List<DayLeg> = if (onMap) DayOnMap(map!!).legs(points, segments) else segments
                .filter { it.kind != ActivityKind.STOPPED }
                .map { s ->
                    DayLeg(s.kind, s.start, s.end, null, StatsCalculator.distance(points, s.startIndex, s.endIndex),
                        if (s.kind == ActivityKind.LIFT) max(0.0, alt[s.endIndex] - alt[s.startIndex]) else max(0.0, alt[s.startIndex] - alt[s.endIndex]),
                        0.0, points[s.startIndex].coordinate, points[s.endIndex].coordinate)
                }
            fun indexAt(t: Double): Int {
                var lo = 0
                var hi = points.lastIndex
                while (lo < hi) {
                    val mid = (lo + hi) / 2
                    if (points[mid].time < t) lo = mid + 1 else hi = mid
                }
                return lo
            }
            val legIdx = legs.map { indexAt(it.start) to max(indexAt(it.start), indexAt(it.end)) }

            val entries = mutableListOf<DayEntry>()
            // Runs: skiing between lifts, short stops included.
            var number = 0
            for (g in StatsCalculator.runParts(points, segments, huts)) {
                val r = StatsCalculator.summarize(points, segments, alt, g, 0)
                val inside = legs.indices.filter { k ->
                    legs[k].kind == ActivityKind.SKIING && legIdx[k].first >= r.startIndex && legIdx[k].second <= r.endIndex
                }
                val slopes = inside.mapNotNull { legs[it].way }.filter { it.type == WayType.PISTE }
                val ordered = slopes.fold(mutableListOf<MapWay>()) { acc, w -> if (acc.lastOrNull()?.let { slopeKey(it) } != slopeKey(w)) acc += w; acc }
                val main = inside.filter { legs[it].way?.type == WayType.PISTE }.groupBy { slopeKey(legs[it].way!!) }
                    .maxByOrNull { (_, ks) -> ks.sumOf { legs[it].distance } }?.let { legs[it.value.first()].way }
                val counted = r.vertical >= 30.0
                // A walk or a shuffle in a queue between two lifts (or over to a hut) isn't a row of its own.
                if (!counted && r.distance < MIN_SKIING_ROW) continue
                if (counted) number++
                entries += DayEntry(DayEntryKind.RUN, if (counted) number else 0, r.startIndex, r.endIndex, r.start, r.end, main,
                    ordered, r.distance, r.vertical, r.duration, r.pause, r.topSpeed, 0.0, boxOf(points, r.startIndex, r.endIndex),
                    typicalSpeed = r.typicalSpeed)
            }
            // Lift rides, with the queue measured for them (or the stop at the bottom station).
            for ((k, l) in legs.withIndex()) {
                if (l.kind != ActivityKind.LIFT) continue
                val q = queues.filter { kotlin.math.abs(it.boardedAt - l.start) <= 120 }.minByOrNull { kotlin.math.abs(it.boardedAt - l.start) }
                val (a, b) = legIdx[k]
                entries += DayEntry(DayEntryKind.LIFT, 0, a, b, l.start, l.end, l.way, emptyList(), l.distance, l.vertical,
                    l.duration, 0.0, 0.0, q?.wait ?: l.waitBefore, boxOf(points, a, b))
            }
            // Lift rides only the pressure sensor saw: which lift isn't known.
            for (l in Unseen.lifts(points, segments, alt)) {
                entries += DayEntry(DayEntryKind.LIFT, 0, l.startIndex, l.endIndex, l.start, l.end, null, vertical = l.vertical,
                    movingTime = l.end - l.start, box = boxOf(points, l.startIndex, l.endIndex))
            }
            // Long breaks outside runs (minus the queue they ended in).
            val waits = entries.filter { it.isLift && it.wait > 0 }.map { (it.start - it.wait) to it.start }
            for (s in segments) {
                if (s.kind != ActivityKind.STOPPED) continue
                val hidden = Unseen.inStop(points, s)
                if (hidden.isNotEmpty()) {
                    // Between rides nobody saw: a queue or a break, no telling, so only the long ones are breaks.
                    val edges = listOf(s.start) + hidden.flatMap { listOf(it.second.start, it.second.end) } + s.end
                    for (k in edges.indices step 2) if (edges[k + 1] - edges[k] > StatsCalculator.LONG_BREAK)
                        entries += DayEntry(DayEntryKind.BREAK, 0, s.startIndex, s.endIndex, edges[k], edges[k + 1], null,
                            pause = edges[k + 1] - edges[k], box = boxOf(points, s.startIndex, s.endIndex))
                    continue
                }
                if (entries.any { it.isRun && s.start >= it.start && s.end <= it.end }) continue
                val queued = waits.sumOf { (a, b) -> max(0.0, min(b, s.end) - max(a, s.start)) }
                val rest = s.duration - queued
                if (rest >= 180) entries += DayEntry(DayEntryKind.BREAK, 0, s.startIndex, s.endIndex, s.start, s.start + rest, null,
                    pause = rest, box = boxOf(points, s.startIndex, s.endIndex))
            }
            entries.sortBy { it.start }
            tidyBreaks(entries, points)

            // Track pieces, coloured by slope.
            val step = max(1, points.size / 3000)
            val pieces = legs.indices.mapNotNull { k ->
                val (a, b) = legIdx[k]
                if (b <= a) return@mapNotNull null
                val l = legs[k]
                val mid = (a + b) / 2
                val entry = entries.indexOfFirst { mid >= it.startIndex && mid <= it.endIndex && (it.isLift == (l.kind == ActivityKind.LIFT)) }
                val lift = l.kind == ActivityKind.LIFT
                TrackPiece(l.kind, l.way, a, b, thin(points, a, b, step), if (lift) LIFT else colorOf(l.way), lift, entry)
            }
            // Descents by speed, on the day's own scale.
            val descents = pieces.filter { !it.lift }
            val scale = SpeedBands.scaleFor(points, descents.map { it.startIndex..it.endIndex })
            val bands = SpeedBands.bands(points, scale)
            val linesOf = descents.associateWith { SpeedBands.lines(points, bands, it.startIndex, it.endIndex, step, it.entry) }
            val speedLines = descents.flatMap { linesOf.getValue(it) }
            // Drawn piece by piece in time order, each whole (see TrackUnit); a run without speed lines keeps its path.
            val units = pieces.map { p ->
                val lines = linesOf[p].orEmpty()
                TrackUnit(p.lift, p.startIndex, if (lines.isEmpty()) p.path else SpeedBands.casing(lines), lines, p.entry)
            }
            // The header counts what the list shows: a cabin ride in pieces is one ride there too.
            val shown = if (onMap) stats.copy(liftRides = entries.count { it.isLift }) else stats
            return DayInsights(points, segments, shown, entries, pieces, alt, hasAlt, speedLines, scale, units)
        }

        /**
         * Breaks as the skier remembers them: back-to-back ones (with only a shuffle that isn't a row between, the
         * walk out of a station, over to a hut) are one break, from the first one's start to the last one's end.
         * A day doesn't start or end with one: standing about before the first lift or after the last run (the
         * recording started at home, stopped on the bus) is no break of the day. [entries] is in time order.
         */
        internal fun tidyBreaks(entries: MutableList<DayEntry>, points: List<TrackPoint>) {
            var k = 1
            while (k < entries.size) {
                val a = entries[k - 1]
                val b = entries[k]
                if (a.isBreak && b.isBreak) {
                    entries[k - 1] = a.copy(endIndex = b.endIndex, end = b.end, pause = b.end - a.start,
                        box = boxOf(points, a.startIndex, b.endIndex))
                    entries.removeAt(k)
                } else k++
            }
            while (entries.firstOrNull()?.isBreak == true) entries.removeAt(0)
            while (entries.lastOrNull()?.isBreak == true) entries.removeAt(entries.lastIndex)
        }

        /**
         * One slope as the skier knows it. OSM often splits a piste into several ways with the same number and name
         * (Campiglio's red 73 is five); they are one slope in titles and counts. Unlabelled ways stay apart.
         */
        fun slopeKey(way: MapWay): String =
            if (way.ref == null && way.name == null) "id:${way.id}" else "${way.type}|${way.ref}|${way.name}|${way.signedDifficulty}"

        /** Colour of skiing on [way]: the slope's colour on the piste map, neutral elsewhere. */
        fun colorOf(way: MapWay?): Long = when {
            way == null -> UNMATCHED
            way.type == WayType.LIFT -> LIFT
            way.type == WayType.PISTE && way.signedDifficulty != null -> PisteMapStyle.pisteColor(way.signedDifficulty)
            else -> UNMATCHED
        }

        private fun thin(p: List<TrackPoint>, a: Int, b: Int, step: Int): List<Coordinate> {
            val out = ArrayList<Coordinate>((b - a) / step + 2)
            var i = a
            while (i < b) { out += p[i].coordinate; i += step }
            out += p[b].coordinate
            return out
        }

        private fun boxOf(p: List<TrackPoint>, a: Int, b: Int): BoundingBox? =
            if (b < a) null else BoundingBox.enclosing(p.subList(a, b + 1).map { it.coordinate })

        // ---- Words ----

        /** Most slopes named in a run's title; more end in "…". */
        const val MAX_TITLE_SLOPES = 3

        /** "Red 77 Fortini", "Blue 72 → Red 73", "Gondola 37 Spinale", "Run 4", "Break". */
        fun title(e: DayEntry, sp: Speech): String = when (e.kind) {
            DayEntryKind.RUN -> runName(e, sp)
                ?: if (e.number > 0) sp.texts.run(e.number) else sp.texts.skiingActivity
            DayEntryKind.LIFT -> e.way?.let { sp.shortName(it) } ?: sp.texts.lift
            DayEntryKind.BREAK -> sp.texts.breakLabel
        }

        /**
         * A run is named after every slope it took, in order, each once: "Blue 72 → Red 73"; past
         * [MAX_TITLE_SLOPES] the rest is "…". One slope: just its name. Null when no slope was matched.
         */
        private fun runName(e: DayEntry, sp: Speech): String? {
            // A bare "Blue slope" (a piece with no number or name) says nothing next to named slopes.
            val all = e.slopes.distinctBy { slopeKey(it) }
            val slopes = all.filter { it.isNamed }.ifEmpty { all }
            if (slopes.size <= 1) return (slopes.firstOrNull() ?: e.way)?.let { sp.shortName(it) }
            val named = slopes.take(MAX_TITLE_SLOPES).joinToString(" → ") { sp.shortName(it) }
            return if (slopes.size > MAX_TITLE_SLOPES) "$named …" else named
        }

        /** "2.1 km · 3 min · top 68 km/h", "8 min · waited 4 min", "25 min". */
        fun subtitle(e: DayEntry, sp: Speech): String = when (e.kind) {
            DayEntryKind.RUN -> listOfNotNull(
                if (e.distance > 0) distance(e.distance, sp) else sp.texts.down(distance(e.vertical, sp)), duration(e.movingTime),
                if (e.topSpeed > 0) sp.texts.topPart + speed(e.topSpeed) else null,
            ).joinToString(" · ")
            DayEntryKind.LIFT -> listOfNotNull(
                duration(e.movingTime),
                if (e.wait >= 30) sp.texts.waited + duration(e.wait) else null,
            ).joinToString(" · ")
            DayEntryKind.BREAK -> duration(e.pause)
        }

        /** The whole row: "Red 77 Fortini · 2.1 km · 3 min · top 68 km/h". */
        fun label(e: DayEntry, sp: Speech): String = "${title(e, sp)} · ${subtitle(e, sp)}"

        /** Every slope of a run in order: "Red 7 → Blue 5". */
        fun route(e: DayEntry, sp: Speech): String = e.slopes.joinToString(" → ") { sp.shortName(it) }

        fun distance(m: Double, sp: Speech): String =
            if (m >= 1000) decimal(m / 1000, sp) + " km" else "${m.roundToInt()} m"

        fun duration(s: Double): String {
            val mins = (s / 60).roundToInt()
            return if (mins >= 60) "${mins / 60} h ${mins % 60} min" else "${max(mins, 1)} min"
        }

        fun speed(mps: Double): String = "${(mps * 3.6).roundToInt()} km/h"

        private fun decimal(x: Double, sp: Speech): String {
            val r = (x * 10).roundToInt()
            return "${r / 10}${sp.texts.decimalSeparator}${r % 10}"
        }
    }
}
