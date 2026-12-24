package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.TrackSource
import app.pistio.core.community.*
import app.pistio.core.net.UploadQueue
import kotlinx.datetime.TimeZone
import kotlin.test.*

class NewSlopesTest {
    private val map = SampleResort.map()
    private val top = SampleResort.top
    private val bottom = SampleResort.bottom
    /** West of everything the map has, from the top of the chair to its bottom. */
    private val west = listOf(top, Coordinate(45.008, 24.995), Coordinate(45.003, 24.994), Coordinate(45.0, 25.0), Coordinate(45.0, 25.0003))
    private val noon = 1_767_265_200.0 // 2026-01-01 11:00 UTC

    /** A fix every 10 m along [line], 5 m/s, dropping [drop] m in all. */
    private fun track(line: List<Coordinate>, drop: Double = 300.0, accuracy: Double = 5.0): List<TrackPoint> {
        val points = line.zipWithNext().flatMap { (a, b) ->
            val n = (a.distanceTo(b) / 10).toInt()
            (0 until n).map { Coordinate(a.latitude + (b.latitude - a.latitude) * it / n, a.longitude + (b.longitude - a.longitude) * it / n) }
        } + line.last()
        return points.mapIndexed { i, c -> TrackPoint(noon + i * 2.0, c, 2000 - drop * i / points.size, accuracy) }
    }
    private fun day(t: List<TrackPoint>) = SkiDay.create(null, TrackSource.RECORDED, null, t)
    private fun find(line: List<Coordinate>, drop: Double = 300.0, accuracy: Double = 5.0) = NewSlopes.find(day(track(line, drop, accuracy)), map)

    @Test fun aRunOffTheMapBetweenTwoKnownPlacesIsFound() {
        val r = find(west).single()
        assertTrue(Geo.pathLength(r.line) in 1300.0..1600.0, "${Geo.pathLength(r.line)}")
        assertTrue(r.line.size < 12, "${r.line.size}")
        assertTrue(r.drop!! > 200)
        assertTrue(r.line.first().distanceTo(top) < 80 && r.line.last().distanceTo(bottom) < 80)
    }

    @Test fun nothingElseIsSent() {
        assertEquals(emptyList(), find(listOf(top, Coordinate(45.005, 25.002), bottom)), "red 53")
        assertEquals(emptyList(), find(west.take(3)), "it never came back: that could be the way home")
        assertEquals(emptyList(), find(west.drop(2)), "it didn't start from anything known")
        assertEquals(emptyList(), find(west.reversed(), drop = -300.0), "uphill")
        assertEquals(emptyList(), find(west, drop = 10.0), "flat")
        assertEquals(emptyList(), find(west, accuracy = 80.0), "poor GPS")
        assertEquals(emptyList(), NewSlopes.find(day(track(west.map { Coordinate(it.latitude + 1, it.longitude) })), map), "another resort")
        // Beside a known slope: its edge.
        val red = map.search("53").first().geometry
        assertEquals(emptyList(), find(listOf(red.first()) + red.map { Coordinate(it.latitude, it.longitude + 0.0005) } + red.last()), "40 m beside it")
    }

    @Test fun aGapInTheTrackSaysNothing() {
        val t = track(west)
        assertEquals(emptyList(), NewSlopes.find(day(t.take(40) + t.drop(90)), map))
    }

    @Test fun aStopOnTheWayIsStillOneRunAndALiftEndsIt() {
        val t = track(west)
        val whole = day(t)
        fun seg(kind: ActivityKind, a: Int, b: Int) = whole.segments.first().copy(kind = kind, startIndex = a, endIndex = b, start = t[a].time, end = t[b].time)
        val third = t.size / 3
        val stopped = whole.copy(segments = listOf(seg(ActivityKind.SKIING, 0, third), seg(ActivityKind.STOPPED, third, third + 5), seg(ActivityKind.SKIING, third + 5, t.lastIndex)))
        assertEquals(1, NewSlopes.find(stopped, map).size)
        val lift = whole.copy(segments = listOf(seg(ActivityKind.SKIING, 0, third), seg(ActivityKind.LIFT, third, third * 2), seg(ActivityKind.SKIING, third * 2, t.lastIndex)))
        assertEquals(emptyList(), NewSlopes.find(lift, map))
    }

    @Test fun whatIAddedMyselfStillCounts() {
        val book = ContributionBook()
        val c = MapFixes.missing(MissingWay(label = "77"), top, map.id, "me", noon).also { book.submit(it, noon) }
        MapFixes.drawn(book.all, track(west), map.applying(book.forResort(map.id), noon)).forEach { book.replace(it, noon) }
        val mine = map.applying(book.forResort(map.id), noon)
        assertNotNull(mine.ways[MapFixes.wayId(c)])
        assertEquals(1, NewSlopes.find(day(track(west)), mine).size)
    }

    @Test fun theBodyHasTheDateAndNoTimeOfDay() {
        val body = NewSlopes.body(day(track(west)), map, TimeZone.UTC)!!
        assertTrue(body.startsWith("""{"area":"${map.id}","day":"2026-01-01","runs":[{"line":[[45."""), body)
        assertFalse("time" in body || "1767" in body, body)
        assertNull(NewSlopes.body(day(track(listOf(top, Coordinate(45.005, 25.002), bottom))), map))
    }

    @Test fun itWaitsLongerThanALiftWait() {
        val q = UploadQueue()
        q.add(UploadQueue.KIND_QUEUES, "{}", 0.0); q.add(UploadQueue.KIND_FOUND_RUNS, "{}", 0.0)
        assertEquals(listOf(UploadQueue.KIND_FOUND_RUNS), q.begin(5 * 86400.0).map { it.kind })
        q.end(5 * 86400.0)
        assertTrue(q.begin(31 * 86400.0).isEmpty())
    }
}
