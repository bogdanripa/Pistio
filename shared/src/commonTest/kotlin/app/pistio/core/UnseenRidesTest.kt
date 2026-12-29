package app.pistio.core

import app.pistio.core.activity.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Runs counted by the pressure sensor while the GPS is off (Battery Saver on some phones), over a made-up ski day. */
class UnseenRidesTest {
    /** A second of the day: when, how high, how far along the mountain (m), and what is going on. */
    private class Sec(val t: Double, val h: Double, val x: Double, val y: Double, val kind: ActivityKind, val v: Double)

    private class Day(val secs: List<Sec>, val runs: Int, val lifts: Int, val vertical: Double)

    /** 9:00 to about 15:30: gondolas with a level part, a dip and a stop, slow chairs, runs with falls and traverses, a long lunch on top. */
    private fun day(seed: Int): Day {
        val r = Random(seed)
        val out = ArrayList<Sec>()
        var t = 1_798_527_600.0
        var h = 1020.0
        var x = 0.0
        var runs = 0
        var lifts = 0
        var vertical = 0.0
        fun go(seconds: Int, rate: Double, speed: Double, kind: ActivityKind, wiggle: Double = 0.0) = repeat(seconds) {
            t += 1; h += rate; x += speed
            out += Sec(t, h, x, wiggle * sin(t / 9 * PI), kind, abs(speed))
        }
        go(600, 0.0, 0.0, ActivityKind.STOPPED)
        while (runs < 14) {
            val base = h
            val from = x
            go(60 + r.nextInt(420), 0.0, 0.0, ActivityKind.STOPPED) // the queue
            if (runs % 2 == 0) { // a gondola
                go(150, 1.5, 5.0, ActivityKind.LIFT); go(70, 0.05, 5.0, ActivityKind.LIFT); go(12, -0.7, 5.0, ActivityKind.LIFT)
                go(60, 1.5, 5.0, ActivityKind.LIFT); go(45, 0.0, 0.0, ActivityKind.LIFT); go(130, 1.5, 5.0, ActivityKind.LIFT)
            } else go(420, 0.65, 2.4, ActivityKind.LIFT) // a slow chair
            lifts++
            go(60 + r.nextInt(120), 0.0, 0.0, ActivityKind.STOPPED)
            if (runs == 6) go(3000, 0.0, 0.0, ActivityKind.STOPPED) // lunch
            val drop = h - base
            val back = x - from
            // Down in four goes: steep, a stop, a traverse, the rest.
            val s1 = (drop * 0.4 / 2.5).toInt(); go(s1, -2.5, -back * 0.4 / s1, ActivityKind.SKIING, 8.0)
            go(30 + r.nextInt(90), 0.0, 0.0, ActivityKind.STOPPED)
            go(40, -0.1, -back * 0.1 / 40, ActivityKind.SKIING, 4.0)
            val left = h - base
            val s2 = (left / 1.8).toInt(); go(s2, -left / s2, -back * 0.5 / s2, ActivityKind.SKIING, 8.0)
            runs++; vertical += drop
        }
        go(300, 0.0, 0.0, ActivityKind.STOPPED)
        return Day(out, runs, lifts, vertical)
    }

    /** What the sensor says: a front passing (65 m of pressure in three hours), gusts, a door slammed, the pocket. */
    private fun pressure(s: Sec, start: Double, r: Random): Double {
        val hours = (s.t - start) / 3600
        val front = 65.0 * (hours / 3).coerceIn(0.0, 1.0) - 40.0 * ((hours - 4) / 2).coerceIn(0.0, 1.0)
        val gust = if (r.nextInt(40) == 0) r.nextDouble(-6.0, 6.0) else 0.0
        return s.h + 12 + front + gust + r.nextDouble(-0.6, 0.6)
    }

    private fun fix(s: Sec, r: Random) = TrackPoint(s.t, Coordinate(45.59 + (s.y + r.nextDouble(-2.0, 2.0)) / 111_000, 25.55 + s.x / 78_000),
        s.h + r.nextDouble(-2.0, 2.0), 6.0, s.v)

    /** The day as the phone records it: fixes only where [gps] says so, the pressure all along ([sensor]). */
    private fun recorded(d: Day, seed: Int, sensor: (Sec) -> Boolean = { true }, gps: (Sec) -> Boolean): List<TrackPoint> {
        val r = Random(seed)
        val meter = UnseenRides()
        val points = ArrayList<TrackPoint>()
        for (s in d.secs) {
            if (sensor(s)) meter.reading(s.t, pressure(s, d.secs.first().t, r))
            if (!gps(s)) continue
            var p = fix(s, r)
            points.lastOrNull()?.let { l -> p = p.copy(unseen = meter.between(l, p, null)) }
            points += p
        }
        points.lastOrNull()?.let { l -> meter.closing(l, d.secs.last().t, null)?.let { points += it } }
        return points
    }

    private fun check(d: Day, points: List<TrackPoint>, what: String) {
        val day = SkiDay.create(null, TrackSource.RECORDED, null, points)
        val ins = DayInsights.of(day, null)
        val live = PistioCore.analyseLive(points, null, null, points.last().time)
        val got = "$what: runs ${day.stats.runs}/${d.runs}, lifts ${day.stats.liftRides}/${d.lifts}, vertical ${day.stats.verticalDescent.toInt()}/${d.vertical.toInt()}"
        assertEquals(d.runs, day.stats.runs, got)
        assertEquals(d.lifts, day.stats.liftRides, got)
        // Never more than was skied; a few metres get lost where a look at the phone cuts a run.
        assertTrue(day.stats.verticalDescent / d.vertical in 0.88..1.04, got)
        assertEquals(d.runs, ins.runs.size, "$got, logbook")
        assertEquals(d.lifts, ins.lifts.size, "$got, logbook lifts")
        assertEquals(d.runs, live.runs.size, "$got, live")
        assertEquals(d.lifts, live.timeline.count { it.isLift }, "$got, live lifts")
    }

    @Test
    fun aWholeDayWithoutGpsCountsEveryRunOnce() {
        for (seed in 1..20) {
            val d = day(seed)
            val t0 = d.secs.first().t
            val points = recorded(d, seed) { it.t - t0 < 30 }
            check(d, points, "all day in the pocket, $seed")
            val day = SkiDay.create(null, TrackSource.RECORDED, null, points)
            assertEquals(0.0, day.stats.downhillDistance, "no distance is made up")
            assertEquals(0.0, day.stats.topSpeed, "no speed is made up")
            assertTrue(DayInsights.of(day, null).runs.all { it.way == null && it.distance == 0.0 && it.vertical > 200 })
        }
    }

    @Test
    fun looksAtThePhoneInTheMiddleOfAnythingCountNothingTwice() {
        for (seed in 1..60) {
            val d = day(seed)
            val r = Random(seed * 31)
            val t0 = d.secs.first().t
            // The screen comes on every 2 to 40 minutes, for 5 seconds to 4 minutes.
            val looks = ArrayList<ClosedFloatingPointRange<Double>>()
            var t = t0
            while (t < d.secs.last().t) { val on = r.nextDouble(5.0, 240.0); looks += t..(t + on); t += on + r.nextDouble(120.0, 2400.0) }
            check(d, recorded(d, seed) { s -> looks.any { s.t in it } }, "looks, $seed")
        }
    }

    @Test
    fun withGpsAllDayThePressureAddsNothing() {
        val d = day(5)
        val points = recorded(d, 5) { true }
        assertTrue(points.none { it.unseen != null })
        check(d, points, "GPS all day")
    }

    @Test
    fun aSilentSensorCountsNothing() {
        val d = day(3)
        val t0 = d.secs.first().t
        // It stops with the screen, 20 s after the GPS.
        val points = recorded(d, 3, sensor = { it.t - t0 < 50 || it.t > d.secs.last().t - 60 }) { it.t - t0 < 30 || it.t > d.secs.last().t - 60 }
        assertTrue(points.none { it.unseen != null })
        assertEquals(0, SkiDay.create(null, TrackSource.RECORDED, null, points).stats.runs)
        // Awake now and then only: fewer rides than there were, never more.
        for (seed in 1..20) {
            val day = day(seed)
            val r = Random(seed)
            var until = 0.0
            var awake = true
            val p = recorded(day, seed, sensor = { s -> if (s.t > until) { awake = !awake; until = s.t + r.nextDouble(60.0, 1500.0) }; awake }) { it.t - day.secs.first().t < 30 }
            val st = SkiDay.create(null, TrackSource.RECORDED, null, p).stats
            assertTrue(st.runs <= day.runs && st.liftRides <= day.lifts && st.verticalDescent <= day.vertical * 1.05, "${st.runs} runs, ${st.liftRides} lifts")
        }
    }

    @Test
    fun weatherAloneIsNoRide() {
        val r = Random(9)
        val meter = UnseenRides()
        val a = TrackPoint(0.0, Coordinate(45.59, 25.55), 1700.0, 5.0)
        // A storm: 20 hPa in four hours, gusts of 6 m, eight hours in a hut.
        for (t in 0..8 * 3600) meter.reading(t.toDouble(), 1700 + 170 * sin(t / 14_400.0 * PI / 2) + 3 * sin(t / 7.0) + if (r.nextInt(30) == 0) r.nextDouble(-6.0, 6.0) else 0.0)
        assertNull(meter.closing(a, 8 * 3600.0, null))
    }

    @Test
    fun aForgottenDayRestsButALunchDoesNot() {
        val meter = UnseenRides()
        var h = 1700.0
        var rested: Int? = null
        for (t in 0..5 * 3600) {
            if (t in 4000..4300) h -= 1.5 // down after an hour's lunch, then home
            meter.reading(t.toDouble(), h)
            if (t % 15 == 0 && meter.resting(t.toDouble()) && rested == null) rested = t
        }
        assertTrue(rested!! in 4300 + 90 * 60..4700 + 90 * 60, "$rested")
        meter.clear()
        assertTrue(!meter.resting(6 * 3600.0), "a new day starts afresh")
    }

    @Test
    fun theWayHomeIsNoRun() {
        val meter = UnseenRides()
        val a = TrackPoint(0.0, Coordinate(45.59, 25.55), 1030.0, 5.0)
        var h = 1030.0
        for (t in 0..3000) {
            if (t in 600..1800) h -= 0.35 // the bus down to the town
            if (t in 2000..2400) h += 0.6 // and over a hill
            meter.reading(t.toDouble(), h)
        }
        assertNull(meter.closing(a, 3000.0, null))
        // Opened again 20 km away: nothing either.
        val far = TrackPoint(3000.0, Coordinate(45.77, 25.55), 1100.0, 5.0)
        assertNull(meter.between(a, far, null))
    }

    @Test
    fun ridesSurviveBeingSavedAndOldDaysReadAsBefore() {
        val p = TrackPoint(1.0, Coordinate(45.0, 25.0), 1000.0, 5.0, 1.0, listOf(UnseenRide(true, 0.0, 1.0, 300.0)))
        assertEquals(listOf(p), PistioJson.decodePoints(PistioJson.encodePoints(listOf(p))))
        assertTrue("unseen" !in PistioJson.encodePoints(listOf(p.copy(unseen = null))))
    }
}
