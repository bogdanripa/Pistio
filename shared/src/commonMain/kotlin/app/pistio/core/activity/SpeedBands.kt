package app.pistio.core.activity

import app.pistio.core.Coordinate
import app.pistio.core.TrackPoint
import kotlin.math.max
import kotlin.math.min

/** A stretch of descent in one speed band ([SpeedBands.COLORS]); [entry] is the day entry it belongs to (-1 live). */
data class SpeedLine(val band: Int, val coordinates: List<Coordinate>, val entry: Int = -1)

/**
 * Descents coloured by speed: yellow where you went slowly, through orange, to red where you were fastest.
 *
 * The scale is per day: the 10th–90th percentile of that day's skiing speeds spans the [COUNT] bands, so
 * a cautious day and a racing day both use the whole gradient. Speeds are smoothed over a few seconds so
 * the colour doesn't flicker fix to fix, and very short stretches take their neighbour's band: a run is
 * drawn as a few long coloured lines, never one line per GPS fix.
 */
object SpeedBands {
    const val COUNT = 6

    /** ARGB, slowest first: yellow → orange → red. */
    val COLORS: List<Long> = listOf(0xFFFFD43BL, 0xFFFFB020L, 0xFFFF8C1AL, 0xFFF76518L, 0xFFE63B17L, 0xFFC4101DL)

    /** Below this (m/s) you're standing, not skiing: left out of the scale. */
    const val MOVING = 1.5
    /** Smoothing window either side of a fix (s). */
    const val WINDOW = 8.0
    /** Shorter runs of one band (in segments) take the band before them. */
    private const val MIN_RUN = 8

    /** [slow] and [fast] in m/s: at or below [slow] is band 0, at or above [fast] the last band. */
    data class Scale(val slow: Double, val fast: Double) {
        fun band(speed: Double): Int {
            if (speed <= slow) return 0
            if (speed >= fast) return COUNT - 1
            return ((speed - slow) / (fast - slow) * COUNT).toInt().coerceIn(0, COUNT - 1)
        }
        /** The speed (m/s) at the middle of [band], for a legend. */
        fun speedOf(band: Int): Double = slow + (fast - slow) * (band + 0.5) / COUNT
    }

    /** The day's scale from its skiing speeds (m/s): 10th to 90th percentile, at least 3 m/s (~11 km/h) wide. */
    fun scale(speeds: DoubleArray): Scale {
        val moving = speeds.filter { it >= MOVING }.sorted()
        if (moving.isEmpty()) return Scale(3.0, 12.0)
        fun pct(p: Double) = moving[((moving.size - 1) * p).toInt()]
        var slow = pct(0.10); var fast = pct(0.90)
        if (fast - slow < 3.0) { val mid = (slow + fast) / 2; slow = max(0.0, mid - 1.5); fast = slow + 3.0 }
        return Scale(slow, fast)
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
     * sharing their end point. At most about [maxPoints] / ([b]-[a]) of the fixes are kept ([step]).
     */
    fun lines(points: List<TrackPoint>, bands: IntArray, a: Int, b: Int, step: Int = 1, entry: Int = -1): List<SpeedLine> {
        if (b <= a) return emptyList()
        // Band of each segment i..i+1: the faster end, so short bursts still show.
        val n = b - a
        val seg = IntArray(n) { k -> max(bands[a + k], bands[a + k + 1]) }
        // Very short runs take the band before them.
        var k = 0
        while (k < n) {
            var e = k
            while (e + 1 < n && seg[e + 1] == seg[k]) e++
            if (e - k + 1 < MIN_RUN && k > 0) for (j in k..e) seg[j] = seg[k - 1]
            k = e + 1
        }
        val out = mutableListOf<SpeedLine>()
        var start = 0
        for (j in 1..n) {
            if (j < n && seg[j] == seg[start]) continue
            val from = a + start; val to = a + j
            val coords = ArrayList<Coordinate>((to - from) / step + 2)
            var i = from
            while (i < to) { coords += points[i].coordinate; i += step }
            coords += points[to].coordinate
            out += SpeedLine(seg[start], coords, entry)
            start = j
        }
        return out
    }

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

/** Today's track as the live map draws it: descents by speed band over a white edge, lifts dashed. */
class LiveTrackLines(
    /** Descents, one line each: the white edge drawn under the coloured lines. */
    val casings: List<List<Coordinate>>,
    /** Per band ([SpeedBands.COUNT]), the lines in that band: draw each band as one layer. */
    val bands: List<List<List<Coordinate>>>,
    val lifts: List<List<Coordinate>>,
    val scale: SpeedBands.Scale,
)

/**
 * Keeps the live map's speed colours up to date as fixes arrive, without redoing the day each time: the
 * distance and band of every fix are computed once, and only the last few seconds are revisited when new
 * fixes come in (their smoothing window has changed). The scale is fixed once there is enough skiing and
 * only re-estimated when the day has grown by a quarter; then every fix is re-banded once.
 */
class LiveSpeedTrack {
    private var cum = DoubleArray(0)
    private var bands = IntArray(0)
    private var count = 0
    private var firstTime = Double.NaN
    private var scale: SpeedBands.Scale? = null
    private var scaledAt = 0

    /** Lines for [points] and the live analysis [segments]. Cheap to call on every fix. */
    fun update(points: List<TrackPoint>, segments: List<ActivitySegment>, maxPoints: Int = 3000): LiveTrackLines {
        val ranges = LiveTrack.ranges(points, segments)
        val descents = ranges.filter { !it.first }.map { it.second }
        if (points.size < count || points.firstOrNull()?.time != firstTime) reset(points)
        // Distances for the new fixes only.
        if (points.size > cum.size) cum = cum.copyOf(max(points.size, cum.size * 2))
        if (points.size > count) SpeedBands.distances(points, cum, count)
        // The scale: once there are ~2 minutes of fixes, then again whenever the day has grown by a quarter.
        val rescale = scale == null && points.size >= 120 || scale != null && points.size > scaledAt * 5 / 4
        if (rescale) {
            val s = SpeedBands.scale(descents.flatMap { r -> r.map { SpeedBands.speedAt(points, cum, it) } }.toDoubleArray())
            if (s != scale) { scale = s; count = 0 }
            scaledAt = points.size
        }
        val sc = scale ?: SpeedBands.Scale(3.0, 12.0)
        if (points.size > bands.size) bands = bands.copyOf(max(points.size, bands.size * 2))
        // Re-band the fixes whose smoothing window saw new points (the last ~WINDOW seconds) and the new ones.
        var from = count
        while (from > 0 && points.size > 0 && points[points.lastIndex].time - points[from - 1].time <= 2 * SpeedBands.WINDOW) from--
        for (i in from until points.size) bands[i] = sc.band(SpeedBands.speedAt(points, cum, i))
        count = points.size

        val step = max(1, points.size / maxPoints)
        val byBand = List(SpeedBands.COUNT) { mutableListOf<List<Coordinate>>() }
        val casings = mutableListOf<List<Coordinate>>()
        for (r in descents) {
            val lines = SpeedBands.lines(points, bands, r.first, r.last, step)
            if (lines.isEmpty()) continue
            casings += thin(points, r.first, r.last, step)
            for (l in lines) byBand[l.band] += l.coordinates
        }
        val lifts = ranges.filter { it.first }.map { LiveTrack.simplify(points.subList(it.second.first, it.second.last + 1).map { p -> p.coordinate }, 8.0) }
        return LiveTrackLines(casings, byBand, lifts, sc)
    }

    private fun reset(points: List<TrackPoint>) {
        cum = DoubleArray(points.size); bands = IntArray(points.size); count = 0; scale = null; scaledAt = 0
        firstTime = points.firstOrNull()?.time ?: Double.NaN
    }

    private fun thin(p: List<TrackPoint>, a: Int, b: Int, step: Int): List<Coordinate> {
        val out = ArrayList<Coordinate>((b - a) / step + 2)
        var i = a
        while (i < b) { out += p[i].coordinate; i += step }
        out += p[b].coordinate
        return out
    }
}
