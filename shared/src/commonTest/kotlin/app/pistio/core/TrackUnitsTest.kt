package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.ActivitySegment
import app.pistio.core.activity.LiveSpeedTrack
import app.pistio.core.activity.SpeedBands
import app.pistio.core.activity.TrackStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The live track drawn run by run (TrackUnit): each run whole, in time order, so later laps cover earlier edges. */
class TrackUnitsTest {
    private val north = 46.23
    private val east = 10.83
    private val mLat = 1 / 110_540.0
    private val mLon = 1 / (111_320.0 * kotlin.math.cos(north * kotlin.math.PI / 180))

    /**
     * [laps] laps: a lift up a cable 300 m east of the piste (2 m/s up, 200 s), then down the piste at [speed] m/s
     * (by lap) for 120 s, [offset] metres east of the piste's centre line (by lap).
     */
    private fun day(laps: Int, speed: (Int) -> Double = { 10.0 }, offset: (Int) -> Double = { (it % 3) * 4.0 }):
        Pair<List<TrackPoint>, List<ActivitySegment>> {
        val p = mutableListOf<TrackPoint>()
        val segs = mutableListOf<ActivitySegment>()
        var t = 0.0
        val top = 2100.0
        for (lap in 0 until laps) {
            val liftStart = p.size
            for (s in 0..200) {
                p += TrackPoint(t, Coordinate(north + s * 6.0 * mLat, east + 300 * mLon), altitude = top - 400 + s * 2.0); t += 1
            }
            segs += ActivitySegment(ActivityKind.LIFT, liftStart, p.lastIndex, p[liftStart].time, p.last().time)
            val v = speed(lap); val x = offset(lap)
            for (s in 0..120) {
                p += TrackPoint(t, Coordinate(north + (1200 - s * v) * mLat, east + x * mLon), altitude = top - s * 400.0 / 120); t += 1
            }
        }
        return p to segs
    }

    @Test
    fun runsAndLiftsComeOneByOneInTimeOrder() {
        val (p, segs) = day(5)
        val t = LiveSpeedTrack().update(p, segs, ActivityKind.SKIING)
        assertEquals(10, t.units.size)
        assertEquals(List(5) { listOf(true, false) }.flatten(), t.units.map { it.lift })
        assertEquals(t.units.map { it.start }.sorted(), t.units.map { it.start })
        // Each run is one edge under its own colours, which join end to end along it.
        for (u in t.units.filter { !it.lift }) {
            assertTrue(u.bands.isNotEmpty())
            assertEquals(u.bands.first().coordinates.first(), u.line.first())
            assertEquals(u.bands.last().coordinates.last(), u.line.last())
            u.bands.zipWithNext().forEach { (a, b) -> assertEquals(a.coordinates.last(), b.coordinates.first()) }
        }
        // Lifts carry no colours, just their cable.
        assertTrue(t.units.filter { it.lift }.all { it.bands.isEmpty() && it.line.size >= 2 })
        // The same lines as the layered form the watch and older code read.
        assertEquals(t.casings, t.units.filter { !it.lift }.map { it.line })
        assertEquals(t.lifts, t.units.filter { it.lift }.map { it.line })
    }

    @Test
    fun finishedRunsStayTheSameAsTheDayGoesOn() {
        // A unit already drawn keeps its start and lines while new fixes come in (the scale is settled): the apps
        // keep it as it is and only add or redraw the newest one.
        val (p, segs) = day(6)
        val live = LiveSpeedTrack()
        val before = live.update(p.subList(0, p.size - 60), segs)
        val after = live.update(p, segs)
        assertEquals(before.scale, after.scale)
        val done = before.units.dropLast(1)
        assertEquals(done.map { it.start }, after.units.take(done.size).map { it.start })
        assertEquals(done.map { it.line }, after.units.take(done.size).map { it.line })
        assertEquals(done.map { it.bands }, after.units.take(done.size).map { it.bands })
    }

    @Test
    fun theWholeDayIsColouredOnTheDaysScaleLikeAFreshDrawing() {
        // Slow laps in the morning, fast ones later, drawn live as fixes come in, and all at once on a relaunch (the
        // day restored from storage): either way every earlier lap is re-banded on the day's scale, the slow morning
        // laps in the yellows and the fast ones in the reds, and both drawings have the same runs and lifts.
        val (p, segs) = day(8, speed = { if (it < 4) 6.0 else 14.0 }, offset = { if (it % 2 == 0) 0.0 else 200.0 })
        val live = LiveSpeedTrack()
        var n = 300
        while (n < p.size) { live.update(p.subList(0, n), segs.filter { it.endIndex < n }); n += 97 }
        val incremental = live.update(p, segs)
        val restored = LiveSpeedTrack().update(p, segs)
        assertEquals(restored.units.map { it.lift to it.start }, incremental.units.map { it.lift to it.start })
        for (t in listOf(incremental, restored)) {
            val runs = t.units.filter { !it.lift }
            fun mean(u: app.pistio.core.activity.TrackUnit) = u.bands.sumOf { it.band * it.coordinates.size }.toDouble() / u.bands.sumOf { it.coordinates.size }
            val means = runs.map(::mean)
            assertTrue(means.take(4).all { it <= 1.0 }, "morning laps yellow: $means")
            assertTrue(means.drop(4).min() >= means.take(4).max() + 0.4, "afternoon laps clearly redder: $means")
        }
    }

    @Test
    fun theEdgeIsThinUnderAThickColour() {
        val w = TrackStyle.WIDTH
        // Each side of the colour, the edge is a fraction of it: the colour is what you see.
        assertTrue(TrackStyle.CASING_EDGE * 2 <= w / 3)
        // Thin like Ski Tracks, over a light edge (never a dark outline).
        assertTrue(w <= 6.0)
        val edge = app.pistio.core.activity.SpeedBands.CASING
        assertTrue(listOf(16, 8, 0).all { (edge shr it and 0xFF) >= 0xE0 }, "edge ${edge.toString(16)} isn't light")
        assertEquals(w + 2 * TrackStyle.CASING_EDGE, TrackStyle.casingWidth(w))
        assertTrue(TrackStyle.LIFT_DASH < TrackStyle.LIFT_CABLE && TrackStyle.LIFT_CABLE < 1.0)
        // The Logbook's picked run stays thin too: a touch wider than the day's line, never the old 7.5.
        assertTrue(TrackStyle.PICKED > 1.0 && w * TrackStyle.PICKED <= 7.0)
    }
}
