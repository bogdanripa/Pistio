package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.ActivitySegment
import app.pistio.core.activity.LiveSpeedTrack
import app.pistio.core.activity.SpeedBands
import app.pistio.core.map.LayerKind
import app.pistio.core.map.MapWay
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.PisteLayers
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpeedBandsTest {
    /** 1 Hz fixes going north at [speed] m/s for each second, descending. */
    private fun track(seconds: Int, speed: (Int) -> Double): List<TrackPoint> {
        var lat = 46.2
        return (0..seconds).map { t ->
            if (t > 0) lat += speed(t) / 110_540.0
            TrackPoint(t.toDouble(), Coordinate(lat, 10.8), altitude = 2000.0 - t * 0.5)
        }
    }

    @Test
    fun scaleSpansTheDaysTenthToNinetiethPercentile() {
        val speeds = DoubleArray(100) { it.toDouble() / 4 + 2 } // 2 … 26.75 m/s
        val s = SpeedBands.scale(speeds)
        // By distance skied: a fast fix covers more ground than a slow one, so the percentiles sit higher.
        assertEquals(8.75, s.slow, 0.3)
        assertEquals(25.5, s.fast, 0.3)
        assertEquals(0, s.band(s.slow))
        assertEquals(SpeedBands.COUNT - 1, s.band(s.fast))
        assertEquals(0, s.band(0.0))
        assertEquals(SpeedBands.COUNT - 1, s.band(40.0))
        // Bands grow with speed.
        val bands = (0..30).map { s.band(it.toDouble()) }
        assertEquals(bands.sorted(), bands)
    }

    @Test
    fun aFlatDayStillGetsAReadableScale() {
        val s = SpeedBands.scale(DoubleArray(50) { 8.0 })
        assertTrue(s.fast - s.slow >= 3.0)
        assertEquals(SpeedBands.scale(DoubleArray(0)), SpeedBands.Scale(3.0, 12.0))
    }

    @Test
    fun slowThenFastIsYellowThenMagentaInFewLines() {
        // A minute at 4 m/s, then a minute at 18 m/s.
        val p = track(120) { t -> if (t <= 60) 4.0 else 18.0 }
        val scale = SpeedBands.Scale(4.0, 18.0)
        val lines = SpeedBands.lines(p, SpeedBands.bands(p, scale), 0, p.lastIndex)
        assertEquals(0, lines.first().band)
        assertEquals(SpeedBands.COUNT - 1, lines.last().band)
        // A handful of lines (the change-over), not one per fix; neighbours join up.
        assertTrue(lines.size <= 6, "lines: ${lines.size}")
        lines.zipWithNext().forEach { (a, b) -> assertEquals(a.coordinates.last(), b.coordinates.first()) }
        assertEquals(p.size, lines.sumOf { it.coordinates.size } - (lines.size - 1))
    }

    @Test
    fun liveTrackBandsIncrementallyLikeTheWholeDay() {
        val p = track(400) { t -> 4.0 + (t % 100) * 0.15 }
        val segs = listOf(ActivitySegment(ActivityKind.SKIING, 0, 400, 0.0, 400.0))
        val live = LiveSpeedTrack()
        // Fed fix by fix, like the recorder does.
        var last = live.update(p.subList(0, 150), segs.map { it.copy(endIndex = 149, end = 149.0) })
        for (n in 151..p.size) last = live.update(p.subList(0, n), segs)
        val whole = SpeedBands.lines(p, SpeedBands.bands(p, last.scale), 0, p.lastIndex)
        val incremental = last.bands.flatMapIndexed { band, lines -> lines.map { band to it } }
        assertEquals(whole.map { it.band to it.coordinates }.sortedBy { it.second.first().latitude },
            incremental.sortedBy { it.second.first().latitude })
        assertEquals(1, last.casings.size)
        assertTrue(last.lifts.isEmpty())
    }

    /**
     * The track as drawn is one line: every piece (speed bands and lifts) starts where another ends, except the
     * very first fix, and ends where another starts, except the newest one.
     */
    private fun assertOneLine(lines: app.pistio.core.activity.LiveTrackLines, p: List<TrackPoint>, tag: String = "") {
        val all = lines.bands.flatten() + lines.lifts
        assertTrue(all.all { it.size >= 2 }, "$tag: a piece with one point")
        val starts = (all.map { it.first() } + p.last().coordinate).groupingBy { it }.eachCount()
        val ends = (all.map { it.last() } + p.first().coordinate).groupingBy { it }.eachCount()
        assertEquals(starts, ends, "$tag: loose ends")
        assertTrue(all.any { it.first() == p.first().coordinate }, "$tag: doesn't start at the first fix")
        assertTrue(all.any { it.last() == p.last().coordinate }, "$tag: doesn't end at the newest fix")
        assertEquals(lines.casings.sumOf { it.size }, lines.bands.flatten().sumOf { it.size } -
            (lines.bands.flatten().size - lines.casings.size), "$tag: casings and bands differ")
    }

    /** Down [down] s with speeds from [speed], a 2-min stop with GPS wander, on with the rest, up a 3-min lift, down again. */
    private fun dayWithStopAndLift(): Pair<List<TrackPoint>, List<ActivitySegment>> {
        val p = mutableListOf<TrackPoint>()
        var lat = 46.2; var alt = 2000.0; var t = 0.0
        fun add(n: Int, north: (Int) -> Double, up: Double) = repeat(n) { k ->
            lat += north(k) / 110_540.0; alt += up; t += 1.0
            p += TrackPoint(t, Coordinate(lat, 10.8 + 0.000001 * (p.size % 7)), altitude = alt)
        }
        p += TrackPoint(0.0, Coordinate(lat, 10.8), altitude = alt)
        add(200, { k -> 4.0 + (k % 50) * 0.3 }, -1.0)          // skiing 0..200
        add(120, { k -> if (k % 2 == 0) 0.4 else -0.37 }, 0.0) // stopped 201..320, wandering
        add(150, { k -> 6.0 + (k % 30) * 0.4 }, -1.5)          // skiing 321..470
        add(180, { 3.0 }, 2.0)                                  // lift 471..650
        add(100, { k -> 8.0 + (k % 20) * 0.5 }, -1.2)          // skiing 651..750, the live tail
        val segs = listOf(
            ActivitySegment(ActivityKind.SKIING, 0, 200, 0.0, 201.0),
            ActivitySegment(ActivityKind.STOPPED, 201, 320, 201.0, 321.0),
            ActivitySegment(ActivityKind.SKIING, 321, 470, 321.0, 471.0),
            ActivitySegment(ActivityKind.LIFT, 471, 650, 471.0, 651.0),
            ActivitySegment(ActivityKind.SKIING, 651, 700, 651.0, 701.0), // the analysis lags the newest fixes
        )
        return p to segs
    }

    @Test
    fun theLiveTrackIsOneConnectedLineAcrossStopsAndLifts() {
        val (p, segs) = dayWithStopAndLift()
        val lines = LiveSpeedTrack().update(p, segs)
        assertOneLine(lines, p)
        assertEquals(1, lines.lifts.size)
        // The stop is drawn straight across: none of its wander is in the line.
        val drawn = lines.bands.flatten().flatten().toSet()
        assertTrue((202..319).none { p[it].coordinate in drawn })
        // Every other fix is (nothing thinned at this size); the lift is simplified to its line.
        val skiing = (0..471) + (650..p.lastIndex)
        val missing = skiing.filter { it !in 202..319 && p[it].coordinate !in drawn }
        assertTrue(missing.isEmpty(), "not drawn: $missing")
        assertEquals(1 + 1, lines.casings.size)
    }

    @Test
    fun theLiveTrackStaysConnectedFixByFixThrottledAndThinned() {
        val (p, segs) = dayWithStopAndLift()
        val live = LiveSpeedTrack()
        // Like the phone: fixes arrive one by one, the map redraws every few of them, the analysis lags.
        for (n in 2..p.size) {
            if (n % 3 != 0 && n != p.size) continue
            val known = segs.filter { it.startIndex < n - 30 }.map { it.copy(endIndex = minOf(it.endIndex, n - 31)) }.filter { it.endIndex >= it.startIndex }
            assertOneLine(live.update(p.subList(0, n), known), p.subList(0, n), "fix $n")
        }
        // A long day thinned to a few hundred drawn points still joins up.
        assertOneLine(LiveSpeedTrack().update(p, segs, maxPoints = 200), p, "thinned")
    }

    @Test
    fun linesKeepEveryFixAndShareEveryBoundary() {
        val p = track(900) { t -> 3.0 + 12.0 * (0.5 + 0.5 * kotlin.math.sin(t / 40.0)) }
        val scale = SpeedBands.scale(SpeedBands.speeds(p, listOf(0..p.lastIndex)))
        val lines = SpeedBands.lines(p, SpeedBands.bands(p, scale), 0, p.lastIndex)
        assertTrue(lines.map { it.band }.toSet().size >= 5, "bands: ${lines.map { it.band }}")
        lines.zipWithNext().forEach { (a, b) -> assertEquals(a.coordinates.last(), b.coordinates.first()) }
        assertEquals(p.map { it.coordinate }, lines.flatMapIndexed { k, l -> if (k == 0) l.coordinates else l.coordinates.drop(1) })
    }

    @Test
    fun aCruisersDayIsSpreadOverTheBandsNotAllInTheTop() {
        // Most of the day cruising at 40-50 km/h, a fifth of it slow (turns, traverses, the run-out).
        val speeds = DoubleArray(1000) { i -> if (i % 5 == 0) 3.0 + (i % 50) * 0.1 else 11.0 + (i % 37) * 0.08 }
        val s = SpeedBands.scale(speeds)
        val counts = IntArray(SpeedBands.COUNT).also { c -> speeds.forEach { c[s.band(it)]++ } }
        assertTrue(counts.all { it in 50..400 }, "counts ${counts.toList()} on $s")
        assertTrue(counts.last() <= 250, "top band ${counts.last()}")
        assertEquals(s.edges.sorted(), s.edges)
        assertTrue(s.edges.first() > s.slow && s.edges.last() < s.fast)
        // A wild day (GPS spikes) is capped in width.
        val wild = SpeedBands.scale(DoubleArray(100) { if (it % 2 == 0) 2.5 else 60.0 })
        assertTrue(wild.fast - wild.slow <= SpeedBands.MAX_WIDTH + 1e-9, "$wild")
    }

    @Test
    fun speedColoursAreNoPisteColour() {
        val pistes = app.pistio.core.map.PisteDifficulty.entries.map { app.pistio.core.map.PisteMapStyle.pisteColor(it) }
        fun rgb(c: Long) = Triple((c shr 16 and 0xFF).toInt(), (c shr 8 and 0xFF).toInt(), (c and 0xFF).toInt())
        for (c in SpeedBands.COLORS) for (q in pistes) {
            val (r1, g1, b1) = rgb(c); val (r2, g2, b2) = rgb(q)
            val d = kotlin.math.sqrt(((r1 - r2) * (r1 - r2) + (g1 - g2) * (g1 - g2) + (b1 - b2) * (b1 - b2)).toDouble())
            assertTrue(d > 90, "${c.toString(16)} is close to piste ${q.toString(16)}: $d")
        }
    }

    @Test
    fun pisteLayersChainSameColourSlopesAndSimplifyZoomedOut() {
        // Three red ways end to end (one drawn backwards), a blue one off the same junction, and a lift.
        fun line(lat0: Double, lat1: Double, n: Int = 50) = (0..n).map { Coordinate(lat0 + (lat1 - lat0) * it / n, 10.8 + 0.0001 * (it % 2)) }
        val ways = listOf(
            MapWay("a", WayType.PISTE, PisteDifficulty.INTERMEDIATE, geometry = line(46.20, 46.21)),
            MapWay("b", WayType.PISTE, PisteDifficulty.INTERMEDIATE, geometry = line(46.22, 46.21)),
            MapWay("c", WayType.PISTE, PisteDifficulty.INTERMEDIATE, geometry = line(46.22, 46.23)),
            MapWay("d", WayType.PISTE, PisteDifficulty.EASY, geometry = line(46.21, 46.215)),
            MapWay("l", WayType.LIFT, geometry = line(46.20, 46.23, 2)),
        ).associateBy { it.id }
        val map = ResortMap("t", "T", emptyList(), emptyList(), ways, attribution = "")
        val layers = PisteLayers.build(map)
        assertEquals(2, layers.pistes.size)
        assertEquals(1, layers.lifts.size)
        val red = layers.pistes.single { it.difficulty == PisteDifficulty.INTERMEDIATE }
        assertEquals(setOf("a", "b", "c"), red.wayIds.toSet())
        assertEquals(151, red.coordinates(PisteLayers.level(17.0)).size)
        assertTrue(red.coordinates(PisteLayers.level(11.0)).size < 20)
        // Easy under intermediate.
        assertEquals(LayerKind.PISTE, layers.pistes.first().kind)
        assertEquals(PisteDifficulty.EASY, layers.pistes.first().difficulty)
        assertEquals(listOf(0, 1, 2), (layers.pistes + layers.lifts).map { it.index })
    }
}
