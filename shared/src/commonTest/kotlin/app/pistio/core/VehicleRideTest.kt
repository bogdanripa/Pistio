package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.ActivitySegmenter
import app.pistio.core.activity.LiveActivityDetector
import app.pistio.core.activity.StatsCalculator
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The bus back to the hotel isn't skiing (Campiglio, 18 Dec 2026: the last run ended at the bottom of Spinale, then
 * ten minutes on the town bus with the recording left on, on purpose). Synthetic 1 Hz tracks on a made-up spot.
 */
class VehicleRideTest {
    private fun assertNear(expected: Double, actual: Double, tolerance: Double) =
        assertTrue(abs(expected - actual) <= tolerance, "expected $expected ± $tolerance but was $actual")

    private val metre = 1 / 111_195.0
    private val origin = TrackPoint(1_800_000_000.0, Coordinate(45.0, 25.0), 1500.0, speed = 0.0)

    /** [seconds] of straight travel at [speed] (m/s) and [climb] (m/s); [east] for a road across the valley. */
    private fun go(from: TrackPoint, seconds: Int, speed: Double, climb: Double, east: Boolean = false): List<TrackPoint> =
        (1..seconds).map { s ->
            val d = speed * s * metre
            val c = if (east) Coordinate(from.coordinate.latitude, from.coordinate.longitude + d * 1.414)
            else Coordinate(from.coordinate.latitude + d, from.coordinate.longitude)
            TrackPoint(from.time + s, c, (from.altitude ?: 0.0) + climb * s, horizontalAccuracy = 5.0, speed = speed)
        }

    private fun stand(from: TrackPoint, seconds: Int): List<TrackPoint> =
        (1..seconds).map { s -> TrackPoint(from.time + s, from.coordinate, from.altitude, horizontalAccuracy = 5.0, speed = 0.0) }

    private fun List<TrackPoint>.then(f: (TrackPoint) -> List<TrackPoint>): List<TrackPoint> = this + f(last())

    /** 10 min up a lift (+300 m), one 5 min run down (−300 m at 12 m/s, 43 km/h), 3.5 min waiting at the bottom. */
    private val skiing: List<TrackPoint> = listOf(origin)
        .then { go(it, 600, 3.0, 0.5) }
        .then { go(it, 300, 12.0, -1.0) }
        .then { stand(it, 210) }

    /**
     * The bus: through town at 40 km/h, a stop, up a 6 % road at 36 km/h (a climb like a chair's, 90 m in 2.5 min),
     * a longer stop, then 3 min at 50 km/h gently downhill (−2 %, 54 m: a "run" if it were skiing), and off.
     */
    private val bus: List<TrackPoint> = skiing
        .then { go(it, 120, 11.0, 0.0, east = true) }
        .then { stand(it, 40) }
        .then { go(it, 150, 10.0, 0.6, east = true) }
        .then { stand(it, 70) }
        .then { go(it, 180, 14.0, -0.3, east = true) }
        .then { stand(it, 60) }

    @Test
    fun aBusRideAfterTheLastRunAddsNothing() {
        val seg = ActivitySegmenter()
        val before = StatsCalculator.compute(skiing, seg.segment(skiing), seg)
        val segments = seg.segment(bus)
        val after = StatsCalculator.compute(bus, segments, seg)
        val runs = StatsCalculator.runs(bus, segments, seg)

        assertEquals(1, before.runs)
        assertEquals(1, after.runs, "runs: $runs")
        assertEquals(1, after.liftRides, "the climb up the road isn't a lift: $segments")
        assertNear(before.downhillDistance, after.downhillDistance, 1.0)
        assertNear(before.verticalDescent, after.verticalDescent, 1.0)
        assertNear(12.0, after.topSpeed, 0.3)
        // The one run ends where the skiing did, not at the hotel.
        assertNear(skiing[900].time, runs.single().end, 5.0)
        // From the bus stop on, nothing is skiing or a lift.
        val busStart = skiing.last().time
        assertTrue(segments.filter { it.start >= busStart }.all { it.kind == ActivityKind.STOPPED }, "$segments")
    }

    @Test
    fun theLiveStateOnTheBusIsNotSkiing() {
        val seg = ActivitySegmenter()
        // Late in the climbing leg (a lift, by its climb) and late in the fast downhill leg (skiing, by its drop).
        for (k in listOf(skiing.size + 120 + 40 + 140, bus.size - 70)) {
            val pts = bus.subList(0, k)
            val state = LiveActivityDetector.classify(pts, seg.segment(pts), null, ActivityKind.STOPPED, pts.last().time)
            assertEquals(ActivityKind.STOPPED, state, "at ${pts.last().time - busStart()} s into the ride")
        }
    }

    private fun busStart() = skiing.last().time

    @Test
    fun aLongCatTrackAtSpeedIsStillSkiing() {
        // After the run, 4 min along a −6 % cat track at 32 km/h into the village: real skiing, same run.
        val pts = listOf(origin)
            .then { go(it, 600, 3.0, 0.5) }
            .then { go(it, 300, 12.0, -1.0) }
            .then { go(it, 240, 9.0, -0.55, east = true) }
        val seg = ActivitySegmenter()
        val segments = seg.segment(pts)
        val stats = StatsCalculator.compute(pts, segments, seg)
        assertEquals(1, stats.runs)
        assertNear(300 * 12.0 + 240 * 9.0, stats.downhillDistance, 150.0)
        assertNear(300 + 240 * 0.55, stats.verticalDescent, 20.0)
        assertNotEquals(ActivityKind.STOPPED, LiveActivityDetector.classify(pts, segments, null, ActivityKind.SKIING, pts.last().time))
    }

    @Test
    fun topSpeedTrustsThePhonesSpeedOverAGpsSnap() {
        // A run at 11-12 m/s (≈ 42 km/h). Mid-way, 20 s of poor fixes lagging 40 m behind, then the GPS snaps back:
        // 60 m "covered" in 2 s and a few seconds of positions that work out to 70-100 km/h. The phone's own
        // (Doppler) speed never moves.
        val run = go(origin, 120, 11.5, -1.5).toMutableList()
        for (i in 40 until 60) {
            val lag = 40.0 * (i - 40) / 20.0
            val p = run[i]
            run[i] = p.copy(coordinate = Coordinate(p.coordinate.latitude - lag * metre, p.coordinate.longitude), horizontalAccuracy = 40.0)
        }
        run.removeAt(60) // a second with no fix, as when the GPS re-locks
        val points = listOf(origin) + run
        assertNear(11.5, StatsCalculator.topSpeed(points, 0, points.lastIndex), 0.3)
    }
}
