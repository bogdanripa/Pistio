package app.pistio.core

import app.pistio.core.activity.DayTimeline
import app.pistio.core.activity.DemoDay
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
        assertEquals(live.stats.liftRides, lifts.size)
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
}
