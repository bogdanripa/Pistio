package app.pistio.core

import app.pistio.core.activity.DayEntryKind
import app.pistio.core.activity.DayInsights
import app.pistio.core.activity.DayTimeline
import app.pistio.core.activity.DemoDay
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.TrackSource
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.map.LiftKind
import app.pistio.core.map.LiftType
import app.pistio.core.map.OsmImporter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The live drawer's "Today" list on the real Campiglio map (resources/campiglio-osm.json, © OpenStreetMap contributors, ODbL). */
class DayTimelineCampiglioTest {
    private val json = DayTimelineCampiglioTest::class.java.getResource("/campiglio-osm.json")!!.readText()
    private val map = OsmImporter.build("madonna-di-campiglio", "Campiglio", json)

    @Test
    fun aDemoMorningListsEveryLiftWithItsKind() {
        // The demo morning the apps load for screenshots, from the bottom of the Spinale gondola.
        val spinale = map.ways.values.first { it.isLift && it.name?.contains("Spinale", ignoreCase = true) == true && it.liftType == LiftType.GONDOLA }
        val points = DemoDay.track(map, spinale.geometry.first(), 1_797_600_000.0)
        assertTrue(points.size > 100, "demo track: ${points.size} points")
        val live = PistioCore.analyseLive(points, map, null, points.last().time)
        val items = live.timeline
        val sp = Speech(Lang.EN, null)
        println("Today: " + items.joinToString(" | ") {
            if (it.isRun) "run ${it.run!!.number}" else "${DayTimeline.title(it.lift!!, sp)} (${it.lift!!.kind}, ${it.lift!!.vertical.toInt()} m, ${it.lift!!.duration.toInt()} s)"
        })
        assertEquals(items.sortedBy { it.start }, items)
        assertEquals(live.runs, items.mapNotNull { it.run })
        val lifts = items.mapNotNull { it.lift }
        // The demo skier never stops at a middle station, so Grostè 1 straight into Grostè 2 counts as one ride.
        val straightOn = items.zipWithNext().count { (a, b) -> a.lift != null && b.lift != null && b.start - a.lift!!.end < 60 }
        assertEquals(live.stats.liftRides, lifts.size - straightOn)
        assertTrue(lifts.isNotEmpty())
        // Every ride is placed on a mapped lift, so it has its name and its icon.
        for (l in lifts) {
            assertTrue(l.way != null, "lift at ${l.start} not on the map")
            assertTrue(l.kind != LiftKind.GENERIC, "${l.way?.displayName}: ${l.kind}")
            assertTrue(l.vertical > 40, "${l.way?.displayName} climbed ${l.vertical}")
        }
        // Lifts and runs take turns: nothing ridden twice at once, no run inside a ride.
        for ((a, b) in items.zipWithNext()) {
            val aEnd = a.run?.end ?: a.lift!!.end
            assertTrue(b.start >= aEnd - 31, "${a.id} overlaps ${b.id}")
        }
    }

    @Test
    fun aGondolaRecordedFromMidRideIsTheRideWithItsQueueNotOneLongRide() {
        // Synthetic: 1 min at the bottom of the Spinale gondola, then nothing for 12 minutes (the recording paused
        // in the queue, or no good fix in the cabin), then the second half of the ride at 1 Hz and a run down.
        val spinale = map.ways.values.first { it.isLift && it.name?.contains("Spinale", ignoreCase = true) == true && it.liftType == LiftType.GONDOLA }
        val g = spinale.geometry
        val t0 = 1_797_600_000.0
        val bottom = (0..60).map { TrackPoint(t0 + it, g.first(), 1520.0, 5.0, 0.0) }
        val n = 200
        val ride = (n / 2..n).map { k ->
            val f = k / n.toDouble()
            TrackPoint(t0 + 780 + (k - n / 2) * 2.0, pointAlong(g, f), 1520 + 580 * f, 5.0, 4.5)
        }
        val down = (1..300).map { s ->
            val c = ride.last().coordinate
            TrackPoint(ride.last().time + s, Coordinate(c.latitude - s * 9 / 111_195.0, c.longitude), 2100 - 1.6 * s, 5.0, 9.0)
        }
        val day = SkiDay.create(null, TrackSource.RECORDED, null, bottom + ride + down)
        val ins = DayInsights.of(day, map)
        val rows = ins.entries
        assertEquals(DayEntryKind.LIFT, rows.first().kind, rows.joinToString { it.kind.name })
        assertTrue(rows.none { it.isBreak }, rows.joinToString { it.kind.name })
        val lift = rows.first()
        assertEquals(spinale.id, lift.way?.id)
        // One ride time (not the 15 minutes since the last fix at the bottom), the rest waited.
        val rideTime = spinale.rideTime ?: (spinale.length / LiftType.GONDOLA.lineSpeed)
        assertTrue(lift.duration in rideTime * 0.8..rideTime * 1.3, "ride ${lift.duration} s vs $rideTime s")
        assertTrue(lift.wait >= 5 * 60, "waited ${lift.wait} s")
        assertEquals(1, ins.stats.liftRides)
    }

    @Test
    fun theSyntheticLoggedDayStartsWithItsGondola() {
        // DemoDay.loggedDay seeds debug builds' Logbook for day-view screenshots: queue + a cabin with a fix every 75 s.
        val spinale = map.ways.values.first { it.isLift && it.name?.contains("Spinale", ignoreCase = true) == true && it.liftType == LiftType.GONDOLA }
        val points = DemoDay.loggedDay(map, spinale, 1_797_600_000.0)
        val rows = DayInsights.of(SkiDay.create(null, TrackSource.RECORDED, null, points), map).entries
        assertEquals(spinale.id, rows.first().way?.id, rows.joinToString { it.kind.name })
        assertTrue(rows.none { it.isBreak })
    }

    /** The point [f] (0..1) of the way along [path]. */
    private fun pointAlong(path: List<Coordinate>, f: Double): Coordinate {
        val legs = path.zipWithNext()
        var rest = f * legs.sumOf { (a, b) -> a.distanceTo(b) }
        for ((a, b) in legs) {
            val d = a.distanceTo(b)
            if (rest <= d && d > 0) return Coordinate(a.latitude + (b.latitude - a.latitude) * rest / d, a.longitude + (b.longitude - a.longitude) * rest / d)
            rest -= d
        }
        return path.last()
    }
}
