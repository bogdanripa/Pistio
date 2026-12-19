package app.pistio.core

import app.pistio.core.activity.DemoDay
import app.pistio.core.map.OsmImporter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The developer demo on the real Campiglio map: `-demoDay 2` must stop it on a lift, after some skiing. */
class DemoDayCampiglioTest {
    private val map = OsmImporter.build("madonna-di-campiglio", "Campiglio",
        DemoDayCampiglioTest::class.java.getResource("/campiglio-osm.json")!!.readText())

    @Test
    fun midLiftStopsOnALiftAfterARun() {
        val end = 1_700_000_000.0
        val day = DemoDay.track(map, Coordinate(46.2295, 10.8268), end)
        assertTrue(day.size > 100, "demo day has ${day.size} points")
        val cut = DemoDay.midLift(day, end)
        assertTrue(cut.size in 11 until day.size, "cut ${cut.size} of ${day.size}")
        assertEquals(end, cut.last().time)
        assertEquals(5.0, cut.last().speed)
        assertTrue(cut.takeLast(150).any { (it.speed ?: 0.0) > 5.0 }, "a run shortly before the ride")
        val live = PistioCore.analyseLive(cut, map, null, end)
        assertTrue(live.runs.isNotEmpty(), "runs before the ride")
        assertEquals(app.pistio.core.activity.ActivityKind.LIFT, live.state)
    }
}
