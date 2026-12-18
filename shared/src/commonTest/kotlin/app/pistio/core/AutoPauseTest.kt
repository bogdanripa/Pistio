package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.AutoPause
import app.pistio.core.activity.LiftStation
import app.pistio.core.activity.PauseReason
import app.pistio.core.activity.RecordingMode
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoPauseTest {
    private val spot = Coordinate(46.2, 10.8)
    private val mPerDegLat = 111_000.0

    private fun north(c: Coordinate, metres: Double) = Coordinate(c.latitude + metres / mPerDegLat, c.longitude)

    /** [seconds] of standing around [at], one fix every [every] s, wandering up to [jitter] m (GPS noise). */
    private fun stand(at: Coordinate, t0: Double, seconds: Int, every: Int = 1, jitter: Double = 8.0, alt: Double = 2000.0, acc: Double = 8.0) =
        (every..seconds step every).map { i ->
            val dx = jitter * sin(i * 0.37)
            val dy = jitter * cos(i * 0.53)
            TrackPoint(t0 + i, Coordinate(at.latitude + dy / mPerDegLat, at.longitude + dx / (mPerDegLat * cos(at.latitude * kotlin.math.PI / 180))),
                alt + 3 * sin(i * 0.9), acc, 0.2)
        }

    /** Feeds [fixes] with [activity]; every change that came out. */
    private fun AutoPause.feed(fixes: List<TrackPoint>, activity: ActivityKind? = ActivityKind.STOPPED) =
        fixes.mapNotNull { onFix(it, activity) }

    @Test
    fun fiveStillMinutesPause() {
        val a = AutoPause()
        val before = a.feed(stand(spot, 0.0, 290))
        assertTrue(before.isEmpty(), "not before five minutes")
        val changes = a.feed(stand(spot, 290.0, 30))
        assertEquals(1, changes.size)
        assertEquals(RecordingMode.PAUSED, changes[0].mode)
        assertEquals(PauseReason.AUTO, changes[0].reason)
        assertTrue(a.isPaused)
    }

    @Test
    fun aLiftQueueOrALiftNeverPausesSoon() {
        // Ten minutes standing in the queue at a bottom station.
        val queue = AutoPause().apply { stations = listOf(LiftStation(north(spot, 40.0), bottom = true)) }
        assertTrue(queue.feed(stand(spot, 0.0, 600)).isEmpty())
        assertFalse(queue.isPaused)

        // A chairlift stopped mid-ride for ten minutes, with or without a map.
        val ride = AutoPause()
        assertTrue(ride.feed(stand(spot, 0.0, 600), ActivityKind.LIFT).isEmpty())
        assertFalse(ride.isPaused)
        val mapped = AutoPause().apply { stations = listOf(LiftStation(north(spot, 900.0), bottom = true), LiftStation(north(spot, -900.0), bottom = false)) }
        assertTrue(mapped.feed(stand(spot, 0.0, 600), ActivityKind.LIFT).isEmpty())

        // ...but standing there for half an hour is a break.
        assertTrue(queue.feed(stand(spot, 600.0, 1200)).isNotEmpty())
    }

    @Test
    fun theHutAtTheTopOfTheLiftPausesAndSkiingAwayResumes() {
        // Up the chairlift, then 45 minutes at the restaurant right by the top station. The live state may still
        // say LIFT there (it holds LIFT through a standstill on the lift line): the top station is no queue.
        val top = north(spot, 30.0)
        val a = AutoPause().apply { stations = listOf(LiftStation(north(spot, -1500.0), bottom = true), LiftStation(top, bottom = false)) }
        val ride = (1..300).map { i -> TrackPoint(-300.0 + i, north(spot, -5.0 * (300 - i)), 1700.0 + i, 6.0, 5.0) }
        assertTrue(a.feed(ride, ActivityKind.LIFT).isEmpty())

        val lunch = stand(spot, 0.0, 45 * 60, every = 2, jitter = 15.0, acc = 20.0)
        val changes = lunch.mapNotNull { p -> a.onFix(p, if (p.time < 120) ActivityKind.LIFT else ActivityKind.STOPPED) }
        assertEquals(1, changes.size, "one auto-pause, then still paused through lunch")
        assertEquals(PauseReason.AUTO, changes[0].reason)
        assertTrue(a.isPaused && (a.pausedAt ?: 0.0) in 250.0..330.0, "paused after about five minutes")

        // Skiing away: low-power fixes every 30 s, the first already 100 m down the slope.
        val t = 45 * 60.0
        val away = (1..4).map { i -> TrackPoint(t + 30 * i, north(spot, 100.0 * i), 2000.0 - 30 * i, 30.0, 8.0) }
        val resumed = a.feed(away, ActivityKind.SKIING)
        assertEquals(1, resumed.size)
        assertEquals(RecordingMode.RECORDING, resumed[0].mode)
        assertEquals(PauseReason.AUTO, resumed[0].reason)
        assertTrue(resumed[0].pausedFor > 40 * 60)
        assertFalse(a.isPaused)
    }

    @Test
    fun walkingAwayResumesAndJitterDoesNot() {
        val a = AutoPause()
        a.feed(stand(spot, 0.0, 320))
        assertTrue(a.isPaused)
        // Low-power fixes: coarse and jumpy, never far off, no speed.
        val jitter = stand(spot, 320.0, 1800, every = 45, jitter = 35.0, acc = 65.0).map { it.copy(speed = null) }
        assertTrue(a.feed(jitter).isEmpty())
        assertTrue(a.isPaused)
        // 90 m away with a good fix: moving again.
        val change = a.onFix(TrackPoint(2200.0, north(spot, 90.0), 2000.0, 10.0, 1.0), ActivityKind.STOPPED)
        assertNotNull(change)
        assertEquals("distance", change.trigger)
    }

    @Test
    fun aPoorFixMustBeFurtherAwayToResume() {
        val a = AutoPause()
        a.feed(stand(spot, 0.0, 320))
        // 90 m, but only good to 80 m: not trusted.
        assertNull(a.onFix(TrackPoint(400.0, north(spot, 90.0), 2000.0, 80.0, null), null))
        assertTrue(a.isPaused)
        // Far worse than that is ignored altogether.
        assertNull(a.onFix(TrackPoint(450.0, north(spot, 500.0), 2000.0, 300.0, null), null))
        assertTrue(a.isPaused)
    }

    @Test
    fun speedOrAltitudeResume() {
        val bySpeed = AutoPause()
        bySpeed.feed(stand(spot, 0.0, 320))
        assertNull(bySpeed.onFix(TrackPoint(400.0, north(spot, 20.0), 2000.0, 10.0, 3.0), null), "one fast fix is not enough")
        assertEquals("speed", bySpeed.onFix(TrackPoint(401.0, north(spot, 23.0), 2000.0, 10.0, 3.0), null)?.trigger)

        val byAltitude = AutoPause()
        byAltitude.feed(stand(spot, 0.0, 320))
        assertNull(byAltitude.onFix(TrackPoint(400.0, spot, 2040.0, 10.0, 0.0), null))
        assertEquals("altitude", byAltitude.onFix(TrackPoint(430.0, spot, 2045.0, 10.0, 0.0), null)?.trigger)
    }

    @Test
    fun aManualPauseWaitsForTheSkier() {
        val a = AutoPause()
        a.feed(stand(spot, 0.0, 60))
        val paused = a.pause(60.0)
        assertEquals(PauseReason.MANUAL, paused?.reason)
        assertNull(a.pause(61.0), "already paused")
        // Driving off at speed, far away: still paused.
        val drive = (1..20).map { i -> TrackPoint(60.0 + 30 * i, north(spot, 400.0 * i), 2000.0 - 20 * i, 10.0, 13.0) }
        assertTrue(a.feed(drive).isEmpty())
        assertTrue(a.isPaused)
        val resumed = a.resume(700.0)
        assertEquals(RecordingMode.RECORDING, resumed?.mode)
        assertEquals(PauseReason.MANUAL, resumed?.reason)
        assertEquals(640.0, resumed?.pausedFor)
        assertNull(a.resume(701.0), "not paused")
        // Recording again, still for five minutes from here: auto-pauses as usual.
        assertEquals(PauseReason.AUTO, a.feed(stand(north(spot, 8000.0), 700.0, 320)).singleOrNull()?.reason)
    }

    @Test
    fun movingAroundNeverPauses() {
        // Skiing slowly for ten minutes, 3 m/s down a slope.
        val a = AutoPause()
        val ski = (1..600).map { i -> TrackPoint(i.toDouble(), north(spot, 3.0 * i), 2000.0 - i, 5.0, 3.0) }
        assertTrue(a.feed(ski, ActivityKind.SKIING).isEmpty())
        // Indoors, no fixes: time alone pauses only after the still time.
        val b = AutoPause()
        b.feed(stand(spot, 0.0, 60))
        assertNull(b.tick(200.0, ActivityKind.STOPPED))
        assertEquals(PauseReason.AUTO, b.tick(400.0, ActivityKind.STOPPED)?.reason)
    }

    @Test
    fun aPauseInsideADescentStaysOneRunAndIsNotMovingTime() {
        // Two minutes down, paused for ten (nothing recorded), two more minutes down the same slope.
        fun ski(t0: Double, from: Double, alt0: Double) = (1..120).map { i ->
            TrackPoint(t0 + i, north(spot, from + 10.0 * i), alt0 - 3.0 * i, 5.0, 10.0)
        }
        val before = ski(0.0, 0.0, 2400.0)
        val after = ski(720.0, 1250.0, 2400.0 - 380.0)
        val points = before + after
        val segments = app.pistio.core.activity.ActivitySegmenter().segment(points)
        val runs = app.pistio.core.activity.StatsCalculator.runs(points, segments)
        assertEquals(1, runs.size)
        assertTrue(runs[0].duration < 300, "moving time leaves the pause out: ${runs[0].duration}")
        assertTrue(runs[0].pause >= 590, "the pause is a stop inside the run: ${runs[0].pause}")
    }
}
