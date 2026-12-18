package app.pistio.core

import app.pistio.core.activity.LiftQueueDetector
import app.pistio.core.activity.LiveQueueWatcher
import app.pistio.core.activity.QueueLevel
import app.pistio.core.activity.QueueTotals
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.TrackSource
import app.pistio.core.community.Contribution
import app.pistio.core.community.ContributionBook
import app.pistio.core.community.ContributionKind
import app.pistio.core.community.LiveReports
import app.pistio.core.community.QueueTimes
import app.pistio.core.community.ReportSource
import app.pistio.core.community.applying
import app.pistio.core.routing.RoutingConditions
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiftQueueTest {
    private val map = SampleResort.map()
    private val fortini = map.ways.values.first { it.name == "Fortini" }
    private val black7 = map.ways.values.first { it.ref == "7" }

    /** Points along [path] at [speed] m/s, 1 Hz, altitude from progress 0..1. */
    private fun along(path: List<Coordinate>, t0: Double, speed: Double, alt: (Double) -> Double): List<TrackPoint> {
        val legs = path.zipWithNext()
        val total = legs.sumOf { (a, b) -> a.distanceTo(b) }
        val out = mutableListOf<TrackPoint>()
        var s = 0.0
        var t = t0
        while (s <= total) {
            out += TrackPoint(t, at(path, s), altitude = alt(s / total), speed = speed)
            s += speed
            t += 1.0
        }
        return out
    }

    private fun at(path: List<Coordinate>, distance: Double): Coordinate {
        var rest = distance
        for ((a, b) in path.zipWithNext()) {
            val d = a.distanceTo(b)
            if (rest <= d) {
                val f = rest / d
                return Coordinate(a.latitude + (b.latitude - a.latitude) * f, a.longitude + (b.longitude - a.longitude) * f)
            }
            rest -= d
        }
        return path.last()
    }

    /** Standing in a line: creeping from [from] to [to] over [seconds], with a few metres of GPS jitter. */
    private fun queue(from: Coordinate, to: Coordinate, t0: Double, seconds: Int, altitude: Double = 1500.0): List<TrackPoint> =
        (0 until seconds).map { i ->
            val f = i.toDouble() / seconds
            val jitter = 0.00002 // ≈ 2 m
            TrackPoint(t0 + i,
                Coordinate(from.latitude + (to.latitude - from.latitude) * f + jitter * sin(i * 1.7),
                    from.longitude + (to.longitude - from.longitude) * f + jitter * cos(i * 2.3)),
                altitude = altitude, speed = 0.2)
        }

    private fun ride(t0: Double) = along(fortini.geometry, t0, 2.5) { f -> 1500 + 400 * f }
    private fun skiDown(t0: Double) = along(black7.geometry, t0, 10.0) { f -> 1900 - 400 * f }

    /** Ski the black run down to the Fortini bottom station, queue there for [wait] s, ride up. */
    private fun lap(t0: Double, wait: Int, rest: Int = 0): List<TrackPoint> {
        val run = skiDown(t0)
        val backOfLine = Coordinate(45.0004, 25.0002) // ≈ 50 m from the bottom station
        val sitting = (0 until rest).map { i -> TrackPoint(run.last().time + 1 + i, backOfLine, 1500.0, speed = 0.0) }
        val line = queue(backOfLine, fortini.geometry.first(), (sitting.lastOrNull() ?: run.last()).time + 1, wait)
        return run + sitting + line + ride((line.lastOrNull() ?: sitting.lastOrNull() ?: run.last()).time + 1)
    }

    private fun day(points: List<TrackPoint>) = SkiDay.create(null, TrackSource.RECORDED, null, points)

    @Test
    fun measuresAnEightMinuteQueue() {
        val start = ride(0.0) // up first, then a lap with a queue
        val d = day(start + lap(start.last().time + 1, wait = 480))
        val queues = LiftQueueDetector(map).detect(d.points, d.segments)
        val q = queues.last()
        assertEquals(fortini.id, q.liftId)
        assertTrue(abs(q.wait - 480) < 60, "wait ${q.wait}")
        assertEquals(QueueLevel.MEDIUM, q.level)
        assertTrue(q.rideEnd > q.boardedAt)
    }

    @Test
    fun skiingStraightOntoTheLiftIsAWalkOn() {
        val first = ride(0.0)
        val d = day(first + lap(first.last().time + 1, wait = 15))
        val q = LiftQueueDetector(map).detect(d.points, d.segments).last()
        assertEquals(QueueLevel.NONE, q.level, "wait ${q.wait}")
    }

    @Test
    fun aLongRestNearTheLiftIsNotQueueing() {
        val first = ride(0.0)
        val d = day(first + lap(first.last().time + 1, wait = 180, rest = 25 * 60))
        val q = LiftQueueDetector(map).detect(d.points, d.segments).last()
        assertTrue(q.wait < 6 * 60, "wait ${q.wait}") // the 3 min line, not the 25 min sit
    }

    @Test
    fun dayKeepsItsQueuesAndSummaryTotals() {
        val first = ride(0.0)
        val points = first + lap(first.last().time + 1, wait = 300).let { it + lap(it.last().time + 1, wait = 600) }
        val d = day(points).withLiftQueues(map)
        assertEquals("sample", d.resortId)
        val totals = QueueTotals.of(d.liftQueues)
        assertEquals(2, totals.queued)
        assertTrue(abs(totals.total - 900) < 120, "total ${totals.total}")
        val summary = app.pistio.core.activity.DaySummary.of(d)
        assertEquals(totals.total, summary.queueTime)
        // Stored and read back; recomputing statistics keeps the queues.
        val back = PistioJson.decodeDay(PistioJson.encodeDay(d))
        assertEquals(d.liftQueues, back.liftQueues)
        assertEquals(d.liftQueues, back.recomputed().liftQueues)
    }

    @Test
    fun daysElsewhereAreLeftAlone() {
        val far = ride(0.0).map { it.copy(coordinate = Coordinate(it.coordinate.latitude + 1, it.coordinate.longitude)) }
        val d = day(far)
        assertEquals(d, d.withLiftQueues(map))
    }

    @Test
    fun liveWatcherReportsEachWaitOnceWhileRecording() {
        val first = ride(0.0)
        val all = first + lap(first.last().time + 1, wait = 420)
        val watcher = LiveQueueWatcher()
        val found = mutableListOf<app.pistio.core.activity.LiftQueue>()
        var reportedAt: Double? = null
        for (n in 20..all.size step 10) {
            val fresh = watcher.update(all.subList(0, n), map)
            if (fresh.isNotEmpty() && reportedAt == null) reportedAt = all[n - 1].time
            found += fresh
        }
        found += watcher.update(all, map)
        // The first ride starts the recording (no wait seen), so only the queued one counts.
        assertEquals(1, found.size, found.toString())
        assertTrue(abs(found.single().wait - 420) < 60)
        // Shared during the ride, not at the end of the day.
        assertTrue(reportedAt!! < all.last().time)
    }

    @Test
    fun measuredQueuesBecomeLiveCommunityData() {
        val now = 1_700_000_000.0
        val first = ride(now - 3000)
        val q = LiftQueueDetector(map).detect(lap(first.last().time + 1, wait = 540).let { first + it }).last()
        val c = Contribution.queueTime(q, map.id, "u1", 8.0)
        assertEquals(ContributionKind.QUEUE_TIME, c.kind)
        assertEquals(ReportSource.AUTO, c.source)
        assertEquals(q.boardedAt, c.createdAt)
        assertEquals(fortini.id, c.wayId)
        assertNull(c.syncedAt)

        fun measured(user: String, minutes: Int, ago: Double) =
            Contribution.queueTime(q.copy(joinedAt = now - ago - minutes * 60, boardedAt = now - ago), map.id, user)
        val reports = listOf(measured("a", 4, 60.0), measured("b", 6, 120.0), measured("c", 20, 300.0), measured("old", 30, 3600.0))
        val estimate = assertNotNull(QueueTimes.estimate(reports, fortini.id, now))
        assertEquals(6, estimate.minutes) // median of 4, 6, 20; the hour-old one has expired
        assertEquals(3, estimate.samples)
        assertEquals(6 * 60.0, RoutingConditions(now).applying(reports).queueDelay[fortini.id])
        assertNull(QueueTimes.estimate(reports, fortini.id, now + 3 * 3600))

        val book = ContributionBook(reports)
        assertEquals(4, book.outbox().size)
        book.markSynced(listOf(reports[0].id), now)
        assertEquals(3, book.outbox().size)
        assertEquals(reports, PistioJson.decodeContributions(PistioJson.encodeContributions(reports)))
    }

    @Test
    fun oneTapReportsArePinnedToTheWayYouAreOn() {
        val now = 1_700_000_000.0
        val onFortini = fortini.geometry.first().let { Coordinate(it.latitude + 0.002, it.longitude) }
        assertEquals(fortini.id, LiveReports.pin(map, onFortini)?.id)
        assertNull(LiveReports.pin(map, Coordinate(45.02, 25.05)))

        val crowded = Contribution.create(ContributionKind.CROWDING, map.id, fortini.id, onFortini, "", "u1", now - 60)
        val accident = Contribution.create(ContributionKind.ACCIDENT, map.id, null, SampleResort.ursulBottom, "", "u2", now - 120)
        val stale = Contribution.create(ContributionKind.FOG, map.id, null, onFortini, "", "u3", now - 5 * 3600)
        val name = Contribution.create(ContributionKind.NAME, map.id, fortini.id, onFortini, "X", "u4", now)
        val near = LiveReports.nearby(listOf(accident, crowded, stale, name), map.id, onFortini, now)
        assertEquals(listOf(crowded.id, accident.id), near.map { it.id })
        assertTrue(ContributionKind.liveReports.all { it.isTemporary && it.isLiveReport })
        assertTrue(ContributionKind.QUEUE_TIME !in ContributionKind.liveReports)
    }
}

/** The live drawer's queue line: past tense, and only for a while after that ride. */
class QueueDrawerLineTest {
    private val utc = kotlinx.datetime.TimeZone.UTC
    // Joined 11:00:30, boarded 11:01:10 (walk-on), at the top at 11:08.
    private val q = app.pistio.core.activity.LiftQueue("l40", "Chairlift 40 Nube d'Oro",
        joinedAt = 1_700_046_030.0, boardedAt = 1_700_046_070.0, rideEnd = 1_700_046_480.0, bottom = Coordinate(46.0, 10.0))

    @Test
    fun saysItIsThePastAndWhen() {
        assertEquals("Last queue: Chairlift 40 Nube d'Oro, walk-on, 11:01", q.drawerLine(q.rideEnd + 60, app.pistio.core.i18n.Speech.EN, utc))
        assertEquals("Ultima coadă: Chairlift 40 Nube d'Oro, fără coadă, 11:01", q.drawerLine(q.rideEnd + 60, app.pistio.core.i18n.Speech.RO, utc))
    }

    @Test
    fun goneTenMinutesAfterTheRide() {
        assertNotNull(q.drawerLine(q.rideEnd + 9 * 60, app.pistio.core.i18n.Speech.EN, utc))
        kotlin.test.assertNull(q.drawerLine(q.rideEnd + 11 * 60, app.pistio.core.i18n.Speech.EN, utc))
        // An hour later in the hut: nothing.
        kotlin.test.assertNull(q.drawerLine(q.rideEnd + 3600, app.pistio.core.i18n.Speech.EN, utc))
    }
}
