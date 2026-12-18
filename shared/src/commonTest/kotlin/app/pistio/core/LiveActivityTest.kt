package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.ActivitySegmenter
import app.pistio.core.activity.LiveActivityDetector
import app.pistio.core.activity.LiveStatus
import app.pistio.core.i18n.Speech
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveActivityTest {
    private val base = Coordinate(46.2, 10.8)

    /** [seconds] fixes at 1 Hz heading north at [speed] m/s, altitude changing [vertical] m/s, with ±2 m GPS noise. */
    private fun leg(from: TrackPoint?, seconds: Int, speed: Double, vertical: Double, t0: Double = 0.0): List<TrackPoint> {
        val start = from ?: TrackPoint(t0, base, 1500.0, 5.0, speed)
        val out = mutableListOf<TrackPoint>()
        var lat = start.coordinate.latitude
        var alt = start.altitude ?: 1500.0
        var t = start.time
        repeat(seconds) { i ->
            t += 1.0
            lat += speed / 111_000.0
            alt += vertical
            out += TrackPoint(t, Coordinate(lat, base.longitude), alt + 2 * sin(i * 1.7), 5.0, speed)
        }
        return out
    }

    private fun analyse(points: List<TrackPoint>, previous: ActivityKind? = null) =
        LiveActivityDetector.classify(points, ActivitySegmenter().segment(points), null, previous)

    @Test
    fun aClimbIsALiftWithinHalfAMinuteNotSkiing() {
        // Two minutes of skiing down, then boarding a gondola: 5 m/s, climbing 2.5 m/s.
        val ski = leg(null, 120, 10.0, -3.0, t0 = 1000.0)
        val ride = leg(ski.last(), 30, 5.0, 2.5)
        val points = ski + ride
        // The whole-day segmenter still calls the start of the ride skiing (it needs 40 m and 90 s)...
        assertEquals(ActivityKind.SKIING, ActivitySegmenter().segment(points).last().kind)
        // ...the live state knows it's a lift.
        assertEquals(ActivityKind.LIFT, analyse(points, previous = ActivityKind.SKIING))
        assertEquals(ActivityKind.SKIING, analyse(ski, previous = null))
        // A cabin running level mid-way is still the same ride.
        val level = leg(points.last(), 40, 6.0, 0.0)
        assertEquals(ActivityKind.LIFT, analyse(points + level, previous = ActivityKind.LIFT))
        // And skiing down again ends it.
        val down = leg(level.last(), 40, 12.0, -3.0)
        assertEquals(ActivityKind.SKIING, analyse(points + level + down, previous = ActivityKind.LIFT))
    }

    @Test
    fun aClimbAlongALiftLineIsALiftEvenWhenGentle() {
        val map = SampleResort.map()
        val lift = map.ways.values.first { it.name == "Fortini" }
        val a = lift.geometry.first()
        val b = lift.geometry.last()
        // 25 s along the line at a chairlift's pace, climbing only 0.2 m/s.
        val points = (0..25).map { i ->
            val f = i / 100.0
            TrackPoint(i.toDouble(), Coordinate(a.latitude + (b.latitude - a.latitude) * f, a.longitude + (b.longitude - a.longitude) * f),
                1500.0 + 0.2 * i, 5.0, 2.5)
        }
        assertEquals(ActivityKind.LIFT, LiveActivityDetector.classify(points, ActivitySegmenter().segment(points), map, null))
        assertEquals(ActivityKind.SKIING, LiveActivityDetector.classify(points, ActivitySegmenter().segment(points), null, null))
    }

    @Test
    fun tooLittleDataSaysStartingNotSkiing() {
        // Eight seconds of fixes after pressing Start: nothing to tell yet.
        val start = leg(null, 8, 10.0, -3.0, t0 = 1000.0)
        assertNull(analyse(start))
        assertNull(PistioCore.analyseLive(start, null, null).state)
        assertEquals(ActivityKind.STOPPED, PistioCore.analyseLive(start, null, null).activity)
        val sp = Speech(app.pistio.core.i18n.Lang.EN, null)
        assertEquals("Recording · Starting…", LiveStatus.line(null, null, null, sp))
        // Relaunched mid-ride: the checkpoint said lift, and a few fresh fixes after the gap don't change that.
        val before = leg(null, 60, 5.0, 2.5, t0 = 1000.0)
        val after = leg(before.last().copy(time = before.last().time + 90), 6, 5.0, 2.5)
        assertEquals(ActivityKind.LIFT, analyse(before + after, previous = ActivityKind.LIFT))
        // Without a previous state the restored track itself says so, once fresh fixes span enough time.
        assertNull(analyse(before + after, previous = null))
        assertEquals(ActivityKind.LIFT, analyse(before, previous = null))
    }

    @Test
    fun standingStillIsPausedButALiftThatStopsIsStillALift() {
        val ski = leg(null, 90, 10.0, -3.0, t0 = 1000.0)
        val still = leg(ski.last(), 30, 0.1, 0.0)
        assertEquals(ActivityKind.STOPPED, analyse(ski + still, previous = ActivityKind.SKIING))
        val ride = leg(null, 90, 5.0, 2.5, t0 = 1000.0)
        assertEquals(ActivityKind.LIFT, analyse(ride + leg(ride.last(), 30, 0.1, 0.0), previous = ActivityKind.LIFT))
        assertTrue(LiveActivityDetector.label(null) == "starting" && LiveActivityDetector.label(ActivityKind.LIFT) == "lift")
    }
}
