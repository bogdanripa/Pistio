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
        assertEquals(4.5, s.slow, 0.3)
        assertEquals(24.25, s.fast, 0.3)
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
    fun slowThenFastIsYellowThenRedInFewLines() {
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
