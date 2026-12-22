package app.pistio.core

import app.pistio.core.activity.ActivitySegmenter
import app.pistio.core.activity.DayEntryKind
import app.pistio.core.activity.DayInsights
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.StatsCalculator
import app.pistio.core.activity.TrackSource
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.map.PisteMapStyle
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DayInsightsTest {
    private fun assertNear(expected: Double, actual: Double, tolerance: Double) =
        assertTrue(abs(expected - actual) <= tolerance, "expected $expected ± $tolerance but was $actual")

    private val metre = 1 / 111_195.0

    /** A straight 1 Hz stretch heading north (positive speed) or south, with a steady vertical rate. */
    private fun stretch(start: TrackPoint, seconds: Int, speed: Double, climb: Double, north: Boolean = true): List<TrackPoint> =
        (1..seconds).map { s ->
            val d = speed * s * metre * if (north) 1 else -1
            TrackPoint(start.time + s, Coordinate(start.coordinate.latitude + d, start.coordinate.longitude),
                (start.altitude ?: 0.0) + climb * s, speed = speed)
        }

    private fun stop(start: TrackPoint, seconds: Int): List<TrackPoint> =
        (1..seconds).map { s -> TrackPoint(start.time + s, start.coordinate, start.altitude, speed = 0.0) }

    private val origin = TrackPoint(1_700_000_000.0, Coordinate(45.0, 25.0), 1500.0, speed = 0.0)

    /** 10 min up a lift (+300 m), then whatever [after] adds from the top. */
    private fun day(after: (TrackPoint) -> List<TrackPoint>): List<TrackPoint> {
        val lift = listOf(origin) + stretch(origin, 600, 3.0, 0.5)
        return lift + after(lift.last())
    }

    @Test
    fun topSpeedIgnoresOneGpsSpike() {
        val run = stretch(origin, 60, 15.0, -3.0, north = false).toMutableList()
        // A fix that jumps 70 m ahead and back (a teleport) and one Doppler reading of 104 km/h.
        val p = run[30]
        run[30] = p.copy(coordinate = Coordinate(p.coordinate.latitude - 70 * metre, p.coordinate.longitude))
        run[40] = run[40].copy(speed = 104 / 3.6)
        // And a smaller jump: 12 m ahead of where it should be (27 m/s for one second).
        val q = run[50]
        run[50] = q.copy(coordinate = Coordinate(q.coordinate.latitude - 12 * metre, q.coordinate.longitude))
        val points = listOf(origin) + run
        val top = StatsCalculator.topSpeed(points, 0, points.lastIndex)
        assertNear(15.0, top, 0.8)

        // The same through the whole stats pipeline.
        val day = SkiDay.create(null, TrackSource.RECORDED, null, points)
        assertTrue(day.stats.topSpeed * 3.6 < 60, "top speed ${day.stats.topSpeed * 3.6} km/h")
    }

    @Test
    fun topSpeedMustHoldForThreeSeconds() {
        // Two seconds at 25 m/s inside a 12 m/s run don't make a 90 km/h top speed.
        val a = stretch(origin, 30, 12.0, -2.0, north = false)
        val burst = stretch(a.last(), 2, 25.0, -4.0, north = false)
        val b = stretch(burst.last(), 30, 12.0, -2.0, north = false)
        val points = listOf(origin) + a + burst + b
        assertTrue(StatsCalculator.topSpeed(points, 0, points.lastIndex) < 18.0)
        // A real 20 m/s held for 10 s counts.
        val fast = stretch(a.last(), 10, 20.0, -4.0, north = false)
        val held = listOf(origin) + a + fast + stretch(fast.last(), 20, 12.0, -2.0, north = false)
        assertNear(20.0, StatsCalculator.topSpeed(held, 0, held.lastIndex), 0.5)
    }

    @Test
    fun aStopMidSlopeIsStillOneRun() {
        val points = day { top ->
            val down1 = stretch(top, 120, 10.0, -1.25, north = false)
            val wait = stop(down1.last(), 90)
            val down2 = stretch(wait.last(), 120, 10.0, -1.25, north = false)
            down1 + wait + down2
        }
        val d = SkiDay.create(null, TrackSource.RECORDED, null, points)
        assertEquals(1, d.stats.runs)
        val runs = StatsCalculator.runs(points, d.segments)
        assertEquals(1, runs.size)
        assertTrue(runs[0].pause >= 60, "pause ${runs[0].pause}")
        assertNear(240.0, runs[0].duration, 30.0) // moving time only
        assertTrue(d.stats.breakTime >= 60) // the stop is still a pause

        val insights = DayInsights.of(d, null)
        assertEquals(1, insights.runs.size)
        assertEquals(listOf(DayEntryKind.LIFT, DayEntryKind.RUN), insights.entries.map { it.kind })
    }

    @Test
    fun aLongHutStopEndsTheRun() {
        val points = day { top ->
            val down1 = stretch(top, 120, 10.0, -1.25, north = false)
            val lunch = stop(down1.last(), 25 * 60)
            val down2 = stretch(lunch.last(), 120, 10.0, -1.25, north = false)
            down1 + lunch + down2
        }
        val d = SkiDay.create(null, TrackSource.RECORDED, null, points)
        assertEquals(2, d.stats.runs)
        val insights = DayInsights.of(d, null)
        assertEquals(listOf(DayEntryKind.LIFT, DayEntryKind.RUN, DayEntryKind.BREAK, DayEntryKind.RUN), insights.entries.map { it.kind })
        assertEquals(listOf(1, 2), insights.runs.map { it.number })
    }

    @Test
    fun sixMinutesAtAHutEndsTheRunOnlyAtTheHut() {
        val points = day { top ->
            val down1 = stretch(top, 120, 10.0, -1.25, north = false)
            val coffee = stop(down1.last(), 6 * 60)
            val down2 = stretch(coffee.last(), 120, 10.0, -1.25, north = false)
            down1 + coffee + down2
        }
        val segs = ActivitySegmenter().segment(points)
        assertEquals(1, StatsCalculator.runs(points, segs).size)
        val hut = points[600 + 120 + 100].coordinate
        assertEquals(2, StatsCalculator.runs(points, segs, huts = listOf(hut)).size)
    }

    @Test
    fun timelineIsNamedAndColouredBySlope() {
        val map = SampleResort.map()
        val lift = map.ways.values.first { it.name == "Fortini" }
        val black = map.ways.values.first { it.ref == "7" }
        val ride = along(lift.geometry, origin.time, 3.0) { f -> 1500 + 300 * f }
        val run = along(black.geometry, ride.last().time + 1, 10.0) { f -> 1800 - 300 * f }
        val d = SkiDay.create(null, TrackSource.RECORDED, null, ride + run)
        val insights = DayInsights.of(d, map)
        val sp = Speech(Lang.EN, null)

        val rows = insights.entries
        assertEquals(listOf(DayEntryKind.LIFT, DayEntryKind.RUN), rows.map { it.kind })
        assertEquals("Chairlift Fortini", DayInsights.title(rows[0], sp))
        assertEquals("Black 7", DayInsights.title(rows[1], sp))
        assertTrue(DayInsights.subtitle(rows[1], sp).contains("top 36 km/h"), DayInsights.subtitle(rows[1], sp))
        assertTrue(DayInsights.label(rows[1], sp).startsWith("Black 7 · "))

        val runPieces = insights.pieces.filter { it.entry == 1 }
        assertTrue(runPieces.isNotEmpty())
        assertTrue(runPieces.any { it.color == PisteMapStyle.pisteColor(black.difficulty) })
        assertTrue(insights.pieces.filter { it.entry == 0 }.all { it.dashed && it.color == DayInsights.LIFT })

        assertEquals("Fortini", assertNotNull(insights.favouriteLift).way.name)
        assertEquals("7", assertNotNull(insights.mostSkiedSlope).way.ref)
        assertEquals(rows[1], insights.longestRun)
        val split = insights.timeSplit
        assertNear(rows[0].movingTime, split.lifts, 1.0)
        assertNear(rows[1].movingTime, split.skiing, 1.0)
        assertTrue(insights.altitudeProfile().size in 2..240)
        val profile = insights.profile(rows[1])
        assertTrue(profile.isNotEmpty() && profile.size <= 120)
        assertNear(10.0, profile.maxOf { it.speed }, 1.0)
    }

    @Test
    fun romanianLabels() {
        val points = day { top -> stretch(top, 120, 10.0, -1.25, north = false) }
        val insights = DayInsights.of(SkiDay.create(null, TrackSource.RECORDED, null, points), null)
        val sp = Speech(Lang.RO, null)
        val run = insights.runs.single()
        assertEquals("Coborârea 1", DayInsights.title(run, sp))
        assertTrue(Regex("^1,\\d km · 2 min · max 36 km/h$").matches(DayInsights.subtitle(run, sp)), DayInsights.subtitle(run, sp))
    }

    @Test
    fun aFirstLiftWithASparseCabinAndAQueueIsALiftNotBreaks() {
        // The recording starts in the queue at the bottom (standing still: two fixes, then none), and the cabin
        // gives a good fix only every 75 s (poor ones are dropped): what the Spinale gondola looked like on a
        // recorded day, which used to read "Break, Break, Red 73".
        val map = SampleResort.map()
        val lift = map.ways.values.first { it.name == "Fortini" }
        val black = map.ways.values.first { it.ref == "7" }
        val bottom = lift.geometry.first()
        val queue = listOf(TrackPoint(origin.time, bottom, 1500.0, speed = 0.0), TrackPoint(origin.time + 20, bottom, 1500.5, speed = 0.0))
        val cabin = along(lift.geometry, origin.time + 240, 3.0) { f -> 1500 + 300 * f }
        val sparse = cabin.filterIndexed { i, _ -> i % 75 == 0 } + cabin.last()
        val run = along(black.geometry, cabin.last().time + 1, 10.0) { f -> 1800 - 300 * f }
        val day = SkiDay.create(null, TrackSource.RECORDED, null, queue + sparse + run)
        assertTrue(sparse.zipWithNext().all { (a, b) -> b.time - a.time > 60 || b === sparse.last() }, "gaps over a minute")

        for (m in listOf(map, null)) {
            val insights = DayInsights.of(day, m)
            val rows = insights.entries
            assertEquals(listOf(DayEntryKind.LIFT, DayEntryKind.RUN), rows.map { it.kind }, "map: ${m != null}")
            assertEquals(1, insights.stats.liftRides)
            assertEquals(1, insights.stats.runs)
            // The ride spans the cabin, from boarding to the top.
            assertTrue(rows[0].start <= sparse.first().time && rows[0].end >= cabin.last().time - 1, "${rows[0]}")
            assertNear(300.0, rows[0].vertical, 30.0)
        }
        assertEquals("Chairlift Fortini", DayInsights.title(DayInsights.of(day, map).entries[0], Speech(Lang.EN, null)))
    }

    @Test
    fun adjacentBreaksMergeAndTheDayDoesNotEndOnOne() {
        // At the top: 5 min stood, a short shuffle over to a hut (no row of its own), 13 min there, then the run;
        // and 10 minutes stood about at the bottom before the recording was stopped.
        val points = day { top ->
            val a = stop(top, 300)
            val walk = stretch(a.last(), 40, 1.0, 0.0)
            val b = stop(walk.last(), 780)
            val run = stretch(b.last(), 120, 10.0, -1.25, north = false)
            a + walk + b + run + stop(run.last(), 600)
        }
        val insights = DayInsights.of(SkiDay.create(null, TrackSource.RECORDED, null, points), null)
        val rows = insights.entries
        assertEquals(listOf(DayEntryKind.LIFT, DayEntryKind.BREAK, DayEntryKind.RUN), rows.map { it.kind })
        assertNear(300.0 + 40 + 780, rows[1].pause, 5.0)
        assertNear(rows[1].pause, rows[1].duration, 1.0)
        assertEquals("19 min", DayInsights.subtitle(rows[1], Speech(Lang.EN, null)))
    }

    /** Points along [path] at [speed] m/s, 1 Hz, with altitude from [alt] (0..1 progress → metres). */
    private fun along(path: List<Coordinate>, t0: Double, speed: Double, alt: (Double) -> Double): List<TrackPoint> {
        val legs = path.zipWithNext()
        val total = legs.sumOf { (a, b) -> a.distanceTo(b) }
        val out = mutableListOf<TrackPoint>()
        var s = 0.0
        var t = t0
        while (s <= total) {
            var rest = s
            var c = path.last()
            for ((a, b) in legs) {
                val d = a.distanceTo(b)
                if (rest <= d) {
                    val f = rest / d
                    c = Coordinate(a.latitude + (b.latitude - a.latitude) * f, a.longitude + (b.longitude - a.longitude) * f)
                    break
                }
                rest -= d
            }
            out += TrackPoint(t, c, altitude = alt(s / total), speed = speed)
            s += speed
            t += 1.0
        }
        return out
    }
}
