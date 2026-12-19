package app.pistio.core

import app.pistio.core.activity.LiveReplay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LiveReplayTest {
    private val day = (0 until 100).map { TrackPoint(1_000.0 + it * 2, Coordinate(46.2 + it * 1e-4, 10.8)) }

    @Test fun feedStartsAtTheLatestFixAndFollowsTheClock() {
        val r = LiveReplay(day, from = 1_100.0, wallStart = 5_000.0)
        val first = r.due(5_000.0)
        assertEquals(listOf(5_000.0), first.map { it.time }) // the fix at 1100, not the whole morning
        assertEquals(listOf(5_002.0, 5_004.0), r.due(5_004.5).map { it.time })
        assertTrue(r.due(5_004.9).isEmpty())
    }

    @Test fun morningSoFarKeepsItsSpacingAndEndsNow() {
        val r = LiveReplay(day, from = 1_100.0, wallStart = 5_000.0)
        val so = r.soFar(5_010.0)
        assertEquals(56, so.size) // fixes 1000..1110
        assertEquals(4_900.0, so.first().time)
        assertEquals(5_010.0, so.last().time)
    }

    @Test fun fasterReplaySkipsAhead() {
        val r = LiveReplay(day, from = 1_000.0, wallStart = 0.0, speed = 4.0)
        r.due(0.0)
        assertEquals(listOf(0.5, 1.0), r.due(1.0).map { it.time }) // fixtures 1002, 1004 in the first wall second
    }

    @Test fun csvFixtureParses() {
        val csv = "1797494380.5,46.227136,10.833967,1684.79,113.2,4.83,5.12,11.37\n1797494382.0,46.227115,10.834052,1686.79,111.7,4.31,4.30,11.05\n"
        val pts = LiveReplay.parse("day.csv", csv.encodeToByteArray())
        assertEquals(2, pts.size)
        assertEquals(1686.79, pts[1].altitude)
    }
}
