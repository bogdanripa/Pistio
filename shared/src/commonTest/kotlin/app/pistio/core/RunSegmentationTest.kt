package app.pistio.core

import app.pistio.core.activity.ActivitySegmenter
import app.pistio.core.activity.DayEntryKind
import app.pistio.core.activity.DayInsights
import app.pistio.core.activity.DaySummary
import app.pistio.core.activity.Logbook
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.StatsCalculator
import app.pistio.core.activity.TrackSource
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.ResortMap
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * One descent from lift to lift is one run, whatever slopes it crosses, however it stops, and however many
 * recordings it was saved in (Madonna di Campiglio: Spinale, blue 72 into red 73, down to the chairlift).
 */
class RunSegmentationTest {
    /**
     *   1 (bottom of the Spinale gondola) ── Spinale ──► 2 (top)
     *   2 ── blue 72 ──► 3 ── red 73 ──► 4 (bottom of the Boch chairlift) ── Boch ──► 2
     */
    private val json = """
    {"elements":[
      {"type":"node","id":1,"lat":45.000,"lon":25.000},
      {"type":"node","id":2,"lat":45.010,"lon":25.000},
      {"type":"node","id":3,"lat":45.006,"lon":25.004},
      {"type":"node","id":4,"lat":45.001,"lon":25.006},
      {"type":"way","id":100,"nodes":[1,2],"tags":{"aerialway":"gondola","name":"Spinale"}},
      {"type":"way","id":101,"nodes":[2,3],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"72"}},
      {"type":"way","id":102,"nodes":[3,4],"tags":{"piste:type":"downhill","piste:difficulty":"intermediate","ref":"73"}},
      {"type":"way","id":103,"nodes":[4,2],"tags":{"aerialway":"chair_lift","name":"Boch"}}
    ]}
    """
    private val map: ResortMap = OsmImporter.build("campiglio", "Campiglio", json)
    private fun way(ref: String) = map.ways.values.first { it.ref == ref || it.name == ref }
    private val sp = Speech(Lang.EN, null)
    private val t0 = 1_797_580_000.0

    private val spinale get() = way("Spinale")
    private val blue get() = way("72")
    private val red get() = way("73")
    private val boch get() = way("Boch")

    /** Up Spinale, blue 72 and red 73 down with a [stop]-second stop at the junction, then up the Boch chairlift. */
    private fun morning(stop: Int = 75): List<TrackPoint> {
        val up = along(spinale.geometry, t0, 4.0) { f -> 1500 + 300 * f }
        val b = along(blue.geometry, up.last().time + 5, 10.0) { f -> 1800 - 150 * f }
        val wait = (1..stop).map { s -> TrackPoint(b.last().time + s, b.last().coordinate, b.last().altitude, speed = 0.0) }
        val r = along(red.geometry, wait.last().time + 1, 9.0) { f -> 1650 - 140 * f }
        val queue = (1..60).map { s -> TrackPoint(r.last().time + s, r.last().coordinate, r.last().altitude, speed = 0.0) }
        val chair = along(boch.geometry, queue.last().time + 1, 2.5) { f -> 1510 + 290 * f }
        return up + b + wait + r + queue + chair
    }

    private fun assertNear(expected: Double, actual: Double, tolerance: Double) =
        assertTrue(abs(expected - actual) <= tolerance, "expected $expected ± $tolerance but was $actual")

    @Test
    fun changingSlopesWithAStopIsOneRun() {
        for (stop in listOf(60, 75, 90)) {
            val points = morning(stop)
            val day = SkiDay.create(null, TrackSource.RECORDED, null, points).withLiftQueues(map)
            assertEquals(2, day.stats.liftRides, "stop $stop")
            assertEquals(1, day.stats.runs, "stop $stop")
            val runs = StatsCalculator.runs(points, day.segments)
            assertEquals(1, runs.size)

            val insights = DayInsights.of(day, map)
            assertEquals(listOf(DayEntryKind.LIFT, DayEntryKind.RUN, DayEntryKind.LIFT), insights.entries.map { it.kind }, "stop $stop")
            val run = insights.runs.single()
            assertEquals(listOf("72", "73"), run.slopes.map { it.ref })
            assertEquals("Blue 72 → Red 73", DayInsights.title(run, sp))

            // The whole descent: 300 m down, both slopes' length, the stop as pause, top speed on the blue.
            val length = listOf(blue, red).sumOf { w -> w.geometry.zipWithNext().sumOf { (a, c) -> a.distanceTo(c) } }
            // (plus a few seconds at either lift station the segmenter can't tell from skiing)
            assertTrue(run.distance in length - 40..length + 100, "distance ${run.distance} of $length")
            assertNear(290.0, run.vertical, 35.0) // smoothed altitude rounds off the ends
            assertNear(10.0, run.topSpeed, 0.6)
            assertNear(stop.toDouble(), run.pause, 15.0)
            val boarded = insights.lifts[1].start
            val left = insights.lifts[0].end
            assertTrue(run.start - left < 15 && boarded - run.end < 75, "run ${run.start}..${run.end} between $left and $boarded")
        }
    }

    @Test
    fun longRunNamesAreCapped() {
        val names = listOf(blue, red, blue.copy(id = "x", ref = "5"), red.copy(id = "y", ref = "9"))
        val insights = DayInsights.of(SkiDay.create(null, TrackSource.RECORDED, null, morning()), map)
        val run = insights.runs.single().copy(slopes = names + blue)
        assertEquals("Blue 72 → Red 73 → Blue 5 …", DayInsights.title(run, sp))
        // One slope (or the same slope twice): just its name.
        assertEquals("Red 73", DayInsights.title(run.copy(slopes = listOf(red, red), way = red), sp))
    }

    @Test
    fun aRestartMidRunIsJoinedIntoTheSameDayAndRun() {
        val points = morning()
        // The app was killed on the blue and recording resumed 100 s later, further down on the red.
        val cut = points.indexOfFirst { it.time > t0 + 320 }
        val first = points.subList(0, cut)
        val resumedAt = first.last().time + 100
        val second = points.filter { it.time >= resumedAt }
        val a = SkiDay.create(null, TrackSource.RECORDED, null, first).withLiftQueues(map)
        val b = SkiDay.create(null, TrackSource.RECORDED, null, second).withLiftQueues(map)
        // Apart, the descent is cut in two.
        assertEquals(1, a.stats.runs)
        assertEquals(1, b.stats.runs)

        val prev = assertNotNull(Logbook.continued(listOf(DaySummary.of(a)), b))
        assertEquals(a.id, prev.id)
        val joined = Logbook.join(a, b)
        assertEquals(a.id, joined.id)
        assertEquals(first.size + second.size, joined.points.size)
        assertEquals(1, joined.stats.runs)
        assertEquals(2, joined.stats.liftRides)
        val insights = DayInsights.of(joined, map)
        assertEquals(listOf(DayEntryKind.LIFT, DayEntryKind.RUN, DayEntryKind.LIFT), insights.entries.map { it.kind })
        assertEquals("Blue 72 → Red 73", DayInsights.title(insights.runs.single(), sp))
        assertTrue(insights.runs.single().vertical > 200)

        // Order doesn't matter, and joining again changes nothing.
        assertEquals(joined.points, Logbook.join(b, a).points)
        assertEquals(joined.points, Logbook.join(joined, b).points)
    }

    @Test
    fun recordingsFarApartOrAcrossALiftStaySeparateRuns() {
        val points = morning()
        val cut = points.indexOfFirst { it.time > t0 + 380 }
        val a = SkiDay.create(null, TrackSource.RECORDED, null, points.subList(0, cut))
        // Resumed 40 minutes later: another day entry.
        val late = points.subList(cut, points.size).map { it.copy(time = it.time + 40 * 60) }
        assertNull(Logbook.continued(listOf(DaySummary.of(a)), SkiDay.create(null, TrackSource.RECORDED, null, late)))
        // Imports are never joined.
        val imported = SkiDay.create(null, TrackSource.GPX, null, points.subList(cut, points.size))
        assertNull(Logbook.continued(listOf(DaySummary.of(a)), imported))

        // Killed at the bottom of the red, resumed at the top 6 minutes later: the chairlift was ridden in the gap.
        val bottom = points.indexOfLast { it.time < t0 + 500 }
        val down = SkiDay.create(null, TrackSource.RECORDED, null, points.subList(0, bottom))
        val top = points.last()
        val again = along(blue.geometry, points[bottom].time + 360, 10.0) { f -> top.altitude!! - 150 * f }
        val next = SkiDay.create(null, TrackSource.RECORDED, null, again)
        assertNotNull(Logbook.continued(listOf(DaySummary.of(down)), next))
        val joined = Logbook.join(down, next)
        assertEquals(2, joined.stats.runs)
        val segs = ActivitySegmenter().segment(joined.points)
        assertEquals(2, StatsCalculator.runs(joined.points, segs).size)
    }
}

/** Points along [path] at [speed] m/s, 1 Hz, with altitude from [alt] (0..1 progress → metres). */
internal fun along(path: List<Coordinate>, t0: Double, speed: Double, alt: (Double) -> Double): List<TrackPoint> {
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

class SkiDistanceTest {
    private val start = Coordinate(45.0, 25.0)
    private fun at(north: Double, east: Double) = Coordinate(start.latitude + north / 111_320.0, start.longitude + east / 78_710.0)

    @Test
    fun standingStillAddsNothing() {
        val rng = kotlin.random.Random(1)
        // Ten minutes at a table: 1-5 m wander a fix, GPS speed under 0.5 m/s.
        val pts = (0 until 600).map { i -> TrackPoint(i.toDouble(), at(rng.nextDouble() * 20 - 10, rng.nextDouble() * 20 - 10), 2000.0, 8.0, 0.3) }
        val alt = DoubleArray(pts.size) { 2000.0 }
        assertEquals(0.0, StatsCalculator.skiDistance(pts, alt, 0, pts.lastIndex))
        // Without a reported speed (an imported track), wander under the minimum step doesn't add up either.
        val small = (0 until 600).map { i -> TrackPoint(i.toDouble(), at(rng.nextDouble() * 2.5, rng.nextDouble() * 2.5), 2000.0) }
        assertEquals(0.0, StatsCalculator.skiDistance(small, alt, 0, small.lastIndex))
    }

    @Test
    fun skiingCountsInFullAlongTheSlope() {
        // 1 km at 15 m/s dropping 300 m, with a few poor fixes 40 m off.
        val n = 67
        val pts = (0..n).map { i ->
            val poor = i % 10 == 5
            TrackPoint(i.toDouble(), at(i * 1000.0 / n + if (poor) 40.0 else 0.0, if (poor) 40.0 else 0.0), 2000.0 - i * 300.0 / n,
                if (poor) 60.0 else 5.0, 15.0)
        }
        val alt = DoubleArray(pts.size) { pts[it].altitude!! }
        val d = StatsCalculator.skiDistance(pts, alt, 0, n)
        val slope = kotlin.math.sqrt(1000.0 * 1000.0 + 300.0 * 300.0)
        assertTrue(kotlin.math.abs(d - slope) < slope * 0.01, "$d vs $slope")
    }
}
