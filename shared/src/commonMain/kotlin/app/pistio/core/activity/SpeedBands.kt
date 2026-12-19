package app.pistio.core.activity

import app.pistio.core.Coordinate
import app.pistio.core.TrackPoint
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A stretch of descent in one speed band ([SpeedBands.COLORS]); [entry] is the day entry it belongs to (-1 live). */
data class SpeedLine(val band: Int, val coordinates: List<Coordinate>, val entry: Int = -1)

/**
 * Descents coloured by speed: yellow where you went slowly, through orange, to a clear red where you were
 * fastest, like Ski Tracks: one thin opaque line over a thin light edge, so laps that cross stay readable (each
 * later lap is cut out of the ones below by its edge) and the colours stay bright, never maroon. The slopes step
 * back while recording (faded), so the track is what stands out.
 *
 * Until the day has [FULL_SCALE_SECONDS] of skiing its scale leans on [FALLBACK] (10–60 km/h), blending into the
 * day's own percentiles as runs come in: a first run is never measured against a morning of walking and queues
 * (which put all of it in the top band). The scale is per day: the 10th–90th percentile of that day's skiing speeds (by distance skied) spans the
 * [COUNT] bands, and the edges between bands sit at that span's quantiles, so every band gets a fair share of the
 * line on the map (a skier who cruises at one speed isn't drawn all in the top band). Speeds are smoothed over a few seconds so the colour
 * doesn't flicker fix to fix, and very short stretches take their neighbour's band: a run is drawn as a few
 * long coloured lines, never one line per GPS fix.
 */
object SpeedBands {
    const val COUNT = 6

    /**
     * ARGB, slowest first: yellow → amber → orange → vermilion → red-orange → clear red (not maroon), drawn over
     * [CASING].
     */
    val COLORS: List<Long> = listOf(0xFFFFE14DL, 0xFFFFB627L, 0xFFFF8A1FL, 0xFFFA5A1EL, 0xFFEE3020L, 0xFFD9161CL)

    /** The light edge under the speed colours: separates crossing laps without darkening the line. */
    const val CASING = 0xFFFFFFFFL

    /** Below this (m/s, ~7 km/h) you're standing, shuffling in a queue or walking, not skiing: left out of the scale. */
    const val MOVING = 2.0
    /** The scale while the day has no skiing of its own yet: 10–60 km/h. */
    val FALLBACK = Scale(10 / 3.6, 60 / 3.6)
    /** This much skiing (s, moving on descents) and the day's own scale takes over from [FALLBACK] entirely. */
    const val FULL_SCALE_SECONDS = 600.0
    /** Fixes either side averaged when drawing a descent (not for speeds or stats): GPS jitter isn't a zig-zag. */
    const val DRAW_SMOOTHING = 2
    /** Smoothing window either side of a fix (s). */
    const val WINDOW = 8.0
    /** Shorter runs of one band (in segments) take a neighbour's band. */
    private const val MIN_RUN = 8
    /** The scale spans at least this (m/s, ~11 km/h)... */
    const val MIN_WIDTH = 3.0
    /** ...and at most this (m/s, ~72 km/h), so one wild GPS fix can't flatten the day. */
    const val MAX_WIDTH = 20.0

    /**
     * [slow] and [fast] in m/s: at or below [slow] is band 0, at or above [fast] the last band. [edges] are the
     * [COUNT] - 1 speeds where one band gives way to the next (evenly spaced unless given).
     */
    data class Scale(
        val slow: Double,
        val fast: Double,
        val edges: List<Double> = List(COUNT - 1) { slow + (fast - slow) * (it + 1) / COUNT },
    ) {
        fun band(speed: Double): Int {
            if (speed <= slow) return 0
            if (speed >= fast) return COUNT - 1
            var b = 0
            while (b < edges.size && speed >= edges[b]) b++
            return b
        }
        /** The speed (m/s) in the middle of [band], for a legend. */
        fun speedOf(band: Int): Double {
            val lo = if (band <= 0) slow else edges[band - 1]
            val hi = if (band >= COUNT - 1) fast else edges[band]
            return (lo + hi) / 2
        }
    }

    /**
     * The day's scale from its skiing speeds (m/s): the 10th to 90th percentile, [MIN_WIDTH]..[MAX_WIDTH] wide,
     * band edges at the quantiles in between (each at least a little apart).
     */
    fun scale(speeds: DoubleArray): Scale {
        val moving = speeds.filter { it.isFinite() && it >= MOVING }.sorted()
        if (moving.isEmpty()) return Scale(3.0, 12.0)
        // Percentiles of the distance skied, not of the fixes: a fix at 50 km/h draws three times the line of one
        // at 15 km/h, and the map should show each band over a fair share of the line.
        val cumulative = DoubleArray(moving.size).also { c -> var sum = 0.0; moving.forEachIndexed { i, v -> sum += v; c[i] = sum } }
        fun pct(p: Double): Double {
            val target = p * cumulative.last()
            var lo = 0; var hi = moving.lastIndex
            while (lo < hi) { val mid = (lo + hi) / 2; if (cumulative[mid] < target) lo = mid + 1 else hi = mid }
            return moving[lo]
        }
        var slow = pct(0.10); var fast = pct(0.90)
        if (fast - slow < MIN_WIDTH) { val mid = (slow + fast) / 2; slow = max(0.0, mid - MIN_WIDTH / 2); fast = slow + MIN_WIDTH }
        if (fast - slow > MAX_WIDTH) { val mid = pct(0.50).coerceIn(slow + MAX_WIDTH / 2, fast - MAX_WIDTH / 2); slow = mid - MAX_WIDTH / 2; fast = mid + MAX_WIDTH / 2 }
        // Edges at the quantiles between the 10th and 90th percentile, kept inside the span and apart.
        val gap = (fast - slow) / COUNT / 3
        val edges = DoubleArray(COUNT - 1) { pct(0.10 + 0.80 * (it + 1) / COUNT) }
        for (k in edges.indices) {
            val lo = (if (k == 0) slow else edges[k - 1]) + gap
            val hi = fast - gap * (COUNT - 1 - k)
            edges[k] = edges[k].coerceIn(lo, max(lo, hi))
        }
        return Scale(slow, fast, edges.toList())
    }

    /** [FALLBACK] blended into [day] by [weight] (0 = all fallback, 1 = all the day's): band edges stay in order. */
    fun blend(day: Scale, weight: Double): Scale {
        val w = if (weight.isFinite()) weight.coerceIn(0.0, 1.0) else 0.0
        fun mix(a: Double, b: Double) = a + (b - a) * w
        val slow = mix(FALLBACK.slow, day.slow)
        val fast = maxOf(mix(FALLBACK.fast, day.fast), slow + MIN_WIDTH)
        val edges = FALLBACK.edges.zip(day.edges) { a, b -> mix(a, b).coerceIn(slow, fast) }
        return Scale(slow, fast, edges)
    }

    /**
     * The scale for the descents [ranges] of [points]: the day's own ([scale]) blended in by how much of it is
     * skiing ([FULL_SCALE_SECONDS]); fixes marked in [skip] (inside a stop) left out.
     */
    fun scaleFor(points: List<TrackPoint>, ranges: List<IntRange>, cum: DoubleArray = distances(points), skip: BooleanArray? = null): Scale =
        scaleAndWeight(points, ranges, cum, skip).first

    /** [scaleFor] and how far it has blended into the day's own scale (0..1). */
    internal fun scaleAndWeight(points: List<TrackPoint>, ranges: List<IntRange>, cum: DoubleArray, skip: BooleanArray?): Pair<Scale, Double> {
        val speeds = ArrayList<Double>()
        var seconds = 0.0
        for (r in ranges) for (i in r) {
            if (skip != null && skip[i]) continue
            val v = speedAt(points, cum, i)
            if (!v.isFinite()) continue
            speeds += v
            if (v >= MOVING && i < r.last) seconds += (points[i + 1].time - points[i].time).coerceIn(0.0, 5.0)
        }
        val w = (seconds / FULL_SCALE_SECONDS).coerceIn(0.0, 1.0)
        return blend(scale(speeds.toDoubleArray()), w) to w
    }

    /** Cumulative distance along [points] (m). */
    fun distances(points: List<TrackPoint>, into: DoubleArray? = null, from: Int = 0): DoubleArray {
        val out = if (into != null && into.size >= points.size) into else DoubleArray(points.size).also { into?.copyInto(it, 0, 0, min(from, into.size)) }
        for (i in max(from, 0) until points.size) out[i] = if (i == 0) 0.0 else out[i - 1] + points[i - 1].coordinate.distanceTo(points[i].coordinate)
        return out
    }

    /** Smoothed speed at fix [i] (m/s): distance over time across [WINDOW] seconds either side. */
    fun speedAt(points: List<TrackPoint>, cum: DoubleArray, i: Int): Double {
        var lo = i; var hi = i
        while (lo > 0 && points[i].time - points[lo - 1].time <= WINDOW) lo--
        while (hi < points.lastIndex && points[hi + 1].time - points[i].time <= WINDOW) hi++
        if (hi == lo) { if (hi < points.lastIndex) hi++ else if (lo > 0) lo-- else return 0.0 }
        val dt = points[hi].time - points[lo].time
        return if (dt > 0) (cum[hi] - cum[lo]) / dt else 0.0
    }

    /**
     * Lines for the descent [a]..[b] given each fix's [bands]: one line per stretch of one band, neighbours
     * sharing their end point, so the descent stays one connected line. Every [step]th fix is kept (plus every
     * band boundary and [b]); fixes marked in [skip] (the inside of a stop) are left out, the line runs straight
     * across them. Drawn [smoothing] fixes either side averaged (weighted to the middle), [a] and [b] where
     * they are, so the line still joins the lifts on either side.
     */
    fun lines(points: List<TrackPoint>, bands: IntArray, a: Int, b: Int, step: Int = 1, entry: Int = -1, skip: BooleanArray? = null,
              smoothing: Int = DRAW_SMOOTHING): List<SpeedLine> {
        if (b <= a) return emptyList()
        // Band of each segment i..i+1: the band of the fix it starts at.
        val n = b - a
        val seg = IntArray(n) { k -> bands[a + k] }
        // Very short runs take the band of the neighbour closest to theirs (the one before on a tie), so a run
        // isn't drawn as one line per fix and passing through a band doesn't drag the colour to either end.
        var k = 0
        while (k < n) {
            var e = k
            while (e + 1 < n && seg[e + 1] == seg[k]) e++
            if (e - k + 1 < MIN_RUN && (k > 0 || e + 1 < n)) {
                val before = if (k > 0) seg[k - 1] else -1
                val after = if (e + 1 < n) seg[e + 1] else -1
                val take = when {
                    before < 0 -> after
                    after < 0 -> before
                    abs(after - seg[k]) < abs(before - seg[k]) -> after
                    else -> before
                }
                for (j in k..e) seg[j] = take
            }
            k = e + 1
        }
        fun at(i: Int): Coordinate {
            if (smoothing <= 0 || i == a || i == b) return points[i].coordinate
            var lat = 0.0; var lon = 0.0; var weight = 0.0
            for (j in maxOf(a, i - smoothing)..minOf(b, i + smoothing)) {
                if (j != i && skip != null && skip[j]) continue
                val w = (smoothing + 1 - abs(j - i)).toDouble()
                lat += points[j].coordinate.latitude * w; lon += points[j].coordinate.longitude * w; weight += w
            }
            return Coordinate(lat / weight, lon / weight)
        }
        val out = mutableListOf<SpeedLine>()
        var start = 0
        for (j in 1..n) {
            if (j < n && seg[j] == seg[start]) continue
            val from = a + start; val to = a + j
            val coords = ArrayList<Coordinate>((to - from) / step + 2)
            coords += at(from)
            var i = from + step
            while (i < to) { if (skip == null || !skip[i]) coords += at(i); i += step }
            coords += at(to)
            out += SpeedLine(seg[start], coords, entry)
            start = j
        }
        return out
    }

    /** One descent's [lines] (neighbours sharing their end point) as one line: its light edge. */
    fun casing(lines: List<SpeedLine>): List<Coordinate> =
        lines.flatMapIndexed { k, l -> if (k == 0) l.coordinates else l.coordinates.drop(1) }

    /** Bands of every fix of [points] on [scale]. */
    fun bands(points: List<TrackPoint>, scale: Scale): IntArray {
        val cum = distances(points)
        return IntArray(points.size) { scale.band(speedAt(points, cum, it)) }
    }

    /** Speeds of the fixes in [ranges] (descents), for [scale]. */
    fun speeds(points: List<TrackPoint>, ranges: List<IntRange>): DoubleArray {
        val cum = distances(points)
        val out = ArrayList<Double>()
        for (r in ranges) for (i in r) out += speedAt(points, cum, i)
        return out.toDoubleArray()
    }
}

/**
 * One run or lift ride of today's track. Draw [LiveTrackLines.units] one after another, each whole (a run's thin
 * light edge, then its colours; a lift's cable, then its dashes): a later run then covers the edges of the runs it
 * crosses or laps, so ten laps of one piste read as the latest lap, not as a band of stacked dark outlines.
 */
class TrackUnit(
    val lift: Boolean,
    /** Its first fix: the same while the track grows, so a run already drawn can be kept as it is. */
    val start: Int,
    /** A run's edge (the whole run as one line, see [SpeedBands.casing]) or a lift's cable. */
    val line: List<Coordinate>,
    /** A run's speed-coloured stretches, in order; empty for a lift. */
    val bands: List<SpeedLine> = emptyList(),
    /** The day entry it belongs to (Logbook), -1 live. */
    val entry: Int = -1,
)

/** How both apps draw the track (pt on iOS, dp on Android). */
object TrackStyle {
    /** The live track's coloured line: thin, like Ski Tracks, so overlapping laps stay apart. */
    const val WIDTH = 5.0
    /** The light edge each side of it: thin, so the colour (not the edge) is what you see. */
    const val CASING_EDGE = 0.75
    /** A lift's dark cable and its light dashes, as shares of [WIDTH]. */
    const val LIFT_CABLE = 0.6
    const val LIFT_DASH = 0.4
    /** The Logbook's line for one picked run or lift, as a share of [WIDTH]: a touch wider, the rest steps back. */
    const val PICKED = 1.35

    /** The edge's whole width under a line [width] wide. */
    fun casingWidth(width: Double): Double = width + 2 * CASING_EDGE
}

/** Today's track as the live map draws it: descents by speed band over a light edge, lifts dashed. */
class LiveTrackLines(
    /** Descents, one line each: the light edge ([SpeedBands.CASING]) drawn under the coloured lines. */
    val casings: List<List<Coordinate>>,
    /** Per band ([SpeedBands.COUNT]), the lines in that band: draw each band as one layer. */
    val bands: List<List<List<Coordinate>>>,
    val lifts: List<List<Coordinate>>,
    val scale: SpeedBands.Scale,
    /** The same track run by run and lift by lift, in time order: what the apps draw (see [TrackUnit]). */
    val units: List<TrackUnit> = emptyList(),
)

/**
 * Keeps the live map's speed colours up to date as fixes arrive, without redoing the day each time: the
 * distance and band of every fix are computed once, and only the last few seconds are revisited when new
 * fixes come in (their smoothing window has changed). The scale ([SpeedBands.scaleFor]) starts at the fallback
 * and is re-estimated every [RESCALE_FIXES] new descent fixes while it is still blending in the day's own, then
 * only when the descents have grown by a quarter; then every fix is re-banded once.
 *
 * The track is one connected line from the first fix to the last: every descent starts where the lift before
 * it ended and ends where the next lift starts, stops in between included (drawn straight across, not as a
 * scribble of GPS wander), and neighbouring bands share their boundary fix.
 */
class LiveSpeedTrack {
    private companion object {
        /** While blending, the scale is redone every this many new descent fixes (~half a minute of skiing). */
        const val RESCALE_FIXES = 30
    }
    private var cum = DoubleArray(0)
    private var bands = IntArray(0)
    private var count = 0
    private var firstTime = Double.NaN
    private var scale: SpeedBands.Scale? = null
    /** Descent fixes when the scale was last worked out. */
    private var scaledAt = 0
    private var blending = true

    /**
     * Lines for [points], the live analysis [segments] and the live [state] (on a lift, the newest stretch is drawn
     * as the lift, see [LiveTrack.ranges]). Cheap to call on every fix.
     */
    fun update(points: List<TrackPoint>, segments: List<ActivitySegment>, state: ActivityKind? = null, maxPoints: Int = 3000): LiveTrackLines {
        val ranges = LiveTrack.ranges(points, segments, state)
        val descents = ranges.filter { !it.first }.map { it.second }
        val still = LiveTrack.still(points, segments)
        if (points.size < count || points.firstOrNull()?.time != firstTime) reset(points)
        // Distances for the new fixes only.
        if (points.size > cum.size) cum = cum.copyOf(max(points.size, cum.size * 2))
        if (points.size > count) SpeedBands.distances(points, cum, count)
        // The scale: from the start, again every RESCALE_FIXES descent fixes while it still leans on the fallback,
        // then whenever the descents have grown by a quarter.
        val descentFixes = descents.sumOf { it.last - it.first }
        val rescale = scale == null || descentFixes > scaledAt * 5 / 4 ||
            blending && descentFixes >= scaledAt + RESCALE_FIXES
        if (rescale) {
            val (s, w) = SpeedBands.scaleAndWeight(points, descents, cum, still)
            if (s != scale) { scale = s; count = 0 }
            scaledAt = descentFixes
            blending = w < 1.0
        }
        val sc = scale ?: SpeedBands.FALLBACK
        if (points.size > bands.size) bands = bands.copyOf(max(points.size, bands.size * 2))
        // Re-band the fixes whose smoothing window saw new points (the last ~WINDOW seconds) and the new ones.
        var from = count
        while (from > 0 && points.size > 0 && points[points.lastIndex].time - points[from - 1].time <= 2 * SpeedBands.WINDOW) from--
        for (i in from until points.size) bands[i] = sc.band(SpeedBands.speedAt(points, cum, i))
        count = points.size

        val step = max(1, points.size / maxPoints)
        val byBand = List(SpeedBands.COUNT) { mutableListOf<List<Coordinate>>() }
        val casings = mutableListOf<List<Coordinate>>()
        val lifts = mutableListOf<List<Coordinate>>()
        val units = ArrayList<TrackUnit>(ranges.size)
        for ((lift, r) in ranges) {
            if (lift) {
                val cable = LiveTrack.simplify(points.subList(r.first, r.last + 1).map { p -> p.coordinate }, 8.0)
                lifts += cable
                units += TrackUnit(true, r.first, cable)
                continue
            }
            val lines = SpeedBands.lines(points, bands, r.first, r.last, step, skip = still)
            if (lines.isEmpty()) continue
            val casing = SpeedBands.casing(lines)
            casings += casing
            for (l in lines) byBand[l.band] += l.coordinates
            units += TrackUnit(false, r.first, casing, lines)
        }
        return LiveTrackLines(casings, byBand, lifts, sc, units)
    }

    private fun reset(points: List<TrackPoint>) {
        cum = DoubleArray(points.size); bands = IntArray(points.size); count = 0; scale = null; scaledAt = 0; blending = true
        firstTime = points.firstOrNull()?.time ?: Double.NaN
    }
}
