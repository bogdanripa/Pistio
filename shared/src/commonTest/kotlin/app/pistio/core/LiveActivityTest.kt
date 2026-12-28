package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.ActivitySegmenter
import app.pistio.core.activity.LiveActivityDetector
import app.pistio.core.activity.LiveMode
import app.pistio.core.activity.LiveStateHold
import app.pistio.core.activity.LiveStatus
import app.pistio.core.activity.PauseReason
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
    fun aFriendOnALiftShowsThatLiftsKind() {
        val map = SampleResort.map()
        val lift = map.ways.values.first { it.name == "Fortini" }
        val (a, b) = lift.geometry[0] to lift.geometry[1]
        val mid = Coordinate((a.latitude + b.latitude) / 2, (a.longitude + b.longitude) / 2)
        assertEquals(app.pistio.core.map.LiftKind.of(lift.liftType), LiveStatus.friendLiftKind(ActivityKind.LIFT, map, mid))
        assertEquals(app.pistio.core.map.LiftKind.GENERIC, LiveStatus.friendLiftKind(ActivityKind.LIFT, null, mid))
        assertNull(LiveStatus.friendLiftKind(ActivityKind.SKIING, map, mid))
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
        assertNull(PistioCore.analyseLive(start, null, null, start.last().time).state)
        assertEquals(ActivityKind.STOPPED, PistioCore.analyseLive(start, null, null, start.last().time).activity)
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

    @Test
    fun standingStillAfterALiftBecomesAStopNotALiftForever() {
        // Off the chair at the top: a few seconds' shuffle, then standing there (the hut terrace, a map check).
        val ride = leg(null, 240, 2.5, 1.2, t0 = 1000.0)
        val off = leg(ride.last(), 10, 1.0, 0.0)
        var prev: ActivityKind? = ActivityKind.LIFT
        val states = mutableListOf<Pair<Int, ActivityKind?>>()
        var points = ride + off
        for (s in 1..300) {
            points = points + leg(points.last(), 1, 0.1, 0.0)
            prev = analyse(points, prev)
            states += s to prev
        }
        // The first minute is still the lift (chairs stop now and then)...
        assertTrue(states.filter { it.first <= 45 }.all { it.second == ActivityKind.LIFT }, states.take(60).toString())
        // ...but after ~60–90 s of standing it's a stop, and it stays one.
        val firstStop = states.first { it.second == ActivityKind.STOPPED }.first
        assertTrue(firstStop in 60..90, "stopped after $firstStop s")
        assertTrue(states.filter { it.first >= firstStop }.all { it.second == ActivityKind.STOPPED })
    }

    @Test
    fun noFixesWhileStandingStillIsAStopJudgedAtNow() {
        // Phones send a fix only every few metres: standing still, nothing comes in. Judged at the clock, not the last fix.
        val ski = leg(null, 120, 10.0, -3.0, t0 = 1000.0)
        val end = ski.last().time
        val detector = LiveActivityDetector
        assertEquals(ActivityKind.SKIING, detector.classify(ski, emptyList(), null, ActivityKind.SKIING, end + 5))
        assertEquals(ActivityKind.STOPPED, detector.classify(ski, emptyList(), null, ActivityKind.SKIING, end + 40))
        assertEquals(ActivityKind.STOPPED, PistioCore.liveState(ski, null, ActivityKind.SKIING, end + 25 * 60))
        // Off a lift, silent: the lift for a minute, then a stop.
        val ride = leg(null, 240, 2.5, 1.2, t0 = 1000.0)
        val top = ride.last().time
        assertEquals(ActivityKind.LIFT, detector.classify(ride, emptyList(), null, ActivityKind.LIFT, top + 40))
        assertEquals(ActivityKind.STOPPED, detector.classify(ride, emptyList(), null, ActivityKind.LIFT, top + 90))
        // A restored day with no fresh fixes: never "Starting…" for a day with fixes, an assumed stop instead.
        val restored = detector.verdict(ski, emptyList(), null, null, end + 600)
        assertEquals(ActivityKind.STOPPED, restored.state)
        assertTrue(restored.assumed)
    }

    @Test
    fun aChairHeldMidLineStaysALift() {
        val map = SampleResort.map()
        val lift = map.ways.values.first { it.name == "Fortini" }
        val a = lift.geometry.first()
        val b = lift.geometry.last()
        fun at(f: Double) = Coordinate(a.latitude + (b.latitude - a.latitude) * f, a.longitude + (b.longitude - a.longitude) * f)
        // Riding to half-way, then held there for three minutes.
        val ride = (0..60).map { i -> TrackPoint(i.toDouble(), at(i / 120.0), 1500.0 + 1.0 * i, 5.0, 2.5) }
        val held = (1..180).map { i -> TrackPoint(60.0 + i, at(0.5), 1560.0, 5.0, 0.0) }
        assertEquals(ActivityKind.LIFT, LiveActivityDetector.classify(ride + held, emptyList(), map, ActivityKind.LIFT))
        assertEquals(ActivityKind.LIFT, LiveActivityDetector.classify(ride, emptyList(), map, ActivityKind.LIFT, 60.0 + 300))
        // At its top station, it's a stop.
        val atTop = (1..120).map { i -> TrackPoint(60.0 + i, b, 1700.0, 5.0, 0.0) }
        assertEquals(ActivityKind.STOPPED, LiveActivityDetector.classify(ride + atTop, emptyList(), map, ActivityKind.LIFT))
    }

    @Test
    fun everySurfaceShowsTheSameState() {
        val sp = Speech(app.pistio.core.i18n.Lang.EN, null)
        // A pause wins over whatever the detector last said: the drawer can't say "Skiing" while the Lock Screen says "Paused".
        for (a in listOf(null, ActivityKind.SKIING, ActivityKind.LIFT, ActivityKind.STOPPED)) {
            assertEquals(LiveMode.PAUSED, LiveStatus.mode(a, PauseReason.AUTO))
            assertEquals("Paused · resumes when you move", LiveStatus.line(a, PauseReason.AUTO, null, null, sp))
            assertEquals("Paused", LiveStatus.line(a, PauseReason.MANUAL, null, null, sp))
            assertEquals("Paused", LiveStatus.peek(a, PauseReason.AUTO, null, null, sp), "the closed drawer has one line")
            assertEquals("Paused", LiveStatus.label(a, PauseReason.AUTO, sp))
            assertEquals(ActivityKind.STOPPED, LiveStatus.mode(a, PauseReason.MANUAL).activity)
        }
        val cases = mapOf(
            null to Triple(LiveMode.STARTING, "Recording · Starting…", "Starting…"),
            ActivityKind.SKIING to Triple(LiveMode.SKIING, "Recording · Skiing", "Skiing"),
            ActivityKind.LIFT to Triple(LiveMode.LIFT, "Recording · On a lift", "On a lift"),
            ActivityKind.STOPPED to Triple(LiveMode.STOPPED, "Recording · Stopped", "Stopped"),
        )
        for ((a, expected) in cases) {
            val (mode, line, label) = expected
            assertEquals(mode, LiveStatus.mode(a, null))
            assertEquals(line, LiveStatus.line(a, null, null, null, sp))
            assertEquals(label, LiveStatus.label(a, null, sp))
        }
        assertEquals("stopped", LiveMode.STOPPED.key)
        assertEquals("paused", LiveMode.PAUSED.key)
    }
}

class LiveAltitudeTextTest {
    @kotlin.test.Test
    fun noBogusZeroAltitude() {
        kotlin.test.assertNull(app.pistio.core.activity.LiveStatus.altitude(0.0, app.pistio.core.i18n.Speech.EN))
        kotlin.test.assertNull(app.pistio.core.activity.LiveStatus.altitude(null, app.pistio.core.i18n.Speech.EN))
        kotlin.test.assertEquals("▲ 2,097 m", app.pistio.core.activity.LiveStatus.altitude(2097.2, app.pistio.core.i18n.Speech.EN))
        kotlin.test.assertEquals("▲ 850 m", app.pistio.core.activity.LiveStatus.altitude(850.0, app.pistio.core.i18n.Speech.EN))
        kotlin.test.assertEquals("▲ 2.042 m", app.pistio.core.activity.LiveStatus.altitude(2042.0, app.pistio.core.i18n.Speech(app.pistio.core.i18n.Lang.RO, null)))
    }
}

class LiveStateHoldTest {
    private val base = Coordinate(46.2, 10.8)
    private fun v(s: ActivityKind?, decisive: Boolean = false) = LiveActivityDetector.Verdict(s, decisive)

    @Test
    fun aNewStateHoldsBeforeItIsShown() {
        val hold = LiveStateHold()
        // The first state after "Starting…" shows at once.
        assertEquals(ActivityKind.SKIING, hold.offer(v(ActivityKind.SKIING), 0.0))
        // A 30 s stop on the slope never shows; the detector still remembers it (raw, its next `previous`).
        assertEquals(ActivityKind.SKIING, hold.offer(v(ActivityKind.STOPPED), 10.0))
        assertEquals(ActivityKind.STOPPED, hold.raw)
        assertEquals(ActivityKind.SKIING, hold.offer(v(ActivityKind.STOPPED), 40.0))
        assertEquals(ActivityKind.SKIING, hold.offer(v(ActivityKind.SKIING), 45.0))
        // A stop that lasts shows after the hold.
        assertEquals(ActivityKind.SKIING, hold.offer(v(ActivityKind.STOPPED), 100.0))
        assertEquals(ActivityKind.SKIING, hold.offer(v(ActivityKind.STOPPED), 140.0))
        assertEquals(ActivityKind.STOPPED, hold.offer(v(ActivityKind.STOPPED), 150.0))
        // Boarding a lift on a clear climb shows at once, and so does getting off at the top.
        assertEquals(ActivityKind.LIFT, hold.offer(v(ActivityKind.LIFT, decisive = true), 160.0))
        assertEquals(ActivityKind.STOPPED, hold.offer(v(ActivityKind.STOPPED, decisive = true), 500.0))
        // Never back to "Starting…" once something is known.
        assertEquals(ActivityKind.STOPPED, hold.offer(v(null), 510.0))
        hold.reset()
        assertNull(hold.shown)
    }

    @Test
    fun anAssumedStopGivesWayAtOnce() {
        val hold = LiveStateHold()
        // A restored day, its last fix minutes old: a stop instead of "Starting…", not the detector's previous.
        assertEquals(ActivityKind.STOPPED, hold.offer(LiveActivityDetector.Verdict(ActivityKind.STOPPED, assumed = true), 0.0))
        assertNull(hold.raw)
        assertEquals(ActivityKind.STOPPED, hold.offer(v(null), 10.0))
        // The first real state shows at once, not after the hold; then the hold applies again.
        assertEquals(ActivityKind.SKIING, hold.offer(v(ActivityKind.SKIING), 20.0))
        assertEquals(ActivityKind.SKIING, hold.offer(v(ActivityKind.STOPPED), 30.0))
        // An assumed stop never replaces a real state.
        assertEquals(ActivityKind.SKIING, hold.offer(LiveActivityDetector.Verdict(ActivityKind.STOPPED, assumed = true), 40.0))
    }

    /** A queue: shuffling forward at about 1 m/s, with ±2 m of GPS altitude noise and a slow drift up, on a lift's line. */
    @Test
    fun aLiftQueueIsAStopNotSkiingNorALift() {
        val map = SampleResort.map()
        val lift = map.ways.values.first { it.name == "Fortini" }
        val a = lift.geometry.first()
        val b = lift.geometry.last()
        val metres = a.distanceTo(b)
        val points = (0..90).map { i ->
            val f = (i * 1.0) / metres
            TrackPoint(1000.0 + i, Coordinate(a.latitude + (b.latitude - a.latitude) * f, a.longitude + (b.longitude - a.longitude) * f),
                1500.0 + 2 * sin(i * 1.7) + i * 0.08, 5.0, 1.0 + 0.5 * sin(i / 3.0))
        }
        for (previous in listOf(null, ActivityKind.SKIING, ActivityKind.STOPPED)) {
            for (k in 30..points.size) {
                val s = LiveActivityDetector.classify(points.subList(0, k), emptyList(), map, previous)
                assertEquals(ActivityKind.STOPPED, s, "previous $previous, after ${k}s")
            }
        }
    }

    /** A cabin with one fix every 75 s (the phone in a pocket): a lift from the second fix on, not "Starting…" nor a stop. */
    @Test
    fun sparseFixesOnAGondolaAreALift() {
        val fixes = (0..6).map { i -> TrackPoint(1000.0 + 75 * i, Coordinate(base.latitude + i * 375 / 111_000.0, base.longitude), 1500.0 + 150.0 * i, 10.0, null) }
        val hold = LiveStateHold()
        for (k in 2..fixes.size) {
            val pts = fixes.subList(0, k)
            for (dt in listOf(0.0, 30.0, 60.0, 100.0)) {
                val now = pts.last().time + dt
                val verdict = LiveActivityDetector.verdict(pts, emptyList(), null, hold.raw, now)
                assertEquals(ActivityKind.LIFT, hold.offer(verdict, now), "after $k fixes, ${dt}s after the last")
            }
        }
        // A long silence after it is still a stop.
        assertEquals(ActivityKind.STOPPED, LiveActivityDetector.classify(fixes, emptyList(), null, ActivityKind.LIFT, fixes.last().time + 400))
    }

    /** START while standing in a queue: the morning ends in a few slow fixes, and that's a stop, not "Starting…". */
    @Test
    fun startingInAQueueIsAStop() {
        val morning = (0..120).map { i -> TrackPoint(1000.0 + i, Coordinate(base.latitude - i * 10 / 111_000.0, base.longitude), 1800.0 - 3.0 * i, 5.0, 10.0) }
        val queue = listOf(15.0, 35.0, 50.0).map { dt -> TrackPoint(1120.0 + dt, Coordinate(morning.last().coordinate.latitude - dt / 20 / 111_000.0, base.longitude), 1440.0, 5.0, 0.4) }
        val pts = morning + queue
        assertEquals(ActivityKind.STOPPED, PistioCore.analyseLive(pts, null, null, pts.last().time).state)
        assertEquals(ActivityKind.STOPPED, PistioCore.liveState(pts, null, null, pts.last().time + 40))
    }
}
