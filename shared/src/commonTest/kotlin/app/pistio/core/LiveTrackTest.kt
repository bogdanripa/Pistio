package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.ActivitySegment
import app.pistio.core.activity.LiveTrack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LiveTrackTest {
    /** 1 Hz points moving north, altitude from [alt] by second. */
    private fun track(seconds: Int, alt: (Int) -> Double) = (0..seconds).map {
        TrackPoint(it.toDouble(), Coordinate(46.2 + it * 0.00003, 10.8), altitude = alt(it), speed = 3.0)
    }

    @Test
    fun liftSegmentsAreLiftsAndStopsArePartOfTheLine() {
        val p = track(600) { 2000.0 }
        val segs = listOf(
            ActivitySegment(ActivityKind.LIFT, 0, 200, 0.0, 200.0),
            ActivitySegment(ActivityKind.STOPPED, 200, 300, 200.0, 300.0),
            ActivitySegment(ActivityKind.SKIING, 300, 600, 300.0, 600.0),
        )
        assertEquals(listOf(true, false), LiveTrack.pieces(p, segs).map { it.lift })
    }

    @Test
    fun unconfirmedClimbAtTheEndIsDrawnAsALift() {
        // Skied down for 5 minutes, then riding up 1.5 m/s for 2 minutes: the analysis still says skiing.
        val p = track(420) { t -> if (t <= 300) 2000.0 - t else 1700.0 + (t - 300) * 1.5 }
        val segs = listOf(ActivitySegment(ActivityKind.SKIING, 0, 420, 0.0, 420.0))
        val pieces = LiveTrack.pieces(p, segs)
        assertEquals(listOf(false, true), pieces.map { it.lift })
        assertEquals(pieces[0].coordinates.last(), pieces[1].coordinates.first())
    }

    @Test
    fun pointsPastTheLastSegmentAreStillDrawn() {
        val p = track(400) { t -> if (t <= 200) 2000.0 else 2000.0 + (t - 200) * 2.0 }
        val segs = listOf(ActivitySegment(ActivityKind.SKIING, 0, 200, 0.0, 200.0))
        assertEquals(listOf(false, true), LiveTrack.pieces(p, segs).map { it.lift })
    }

    @Test
    fun aShortBumpIsNotALift() {
        val p = track(300) { t -> if (t in 100..130) 2000.0 + (t - 100) else 2000.0 }
        val segs = listOf(ActivitySegment(ActivityKind.SKIING, 0, 300, 0.0, 300.0))
        assertEquals(listOf(false), LiveTrack.pieces(p, segs).map { it.lift })
    }

    @Test
    fun aStraightLiftRideIsDrawnWithItsEndsOnly() {
        val p = track(300) { t -> 2000.0 + t * 2.0 }
        val pieces = LiveTrack.pieces(p, listOf(ActivitySegment(ActivityKind.LIFT, 0, 300, 0.0, 300.0)))
        assertEquals(listOf(p.first().coordinate, p.last().coordinate), pieces.single().coordinates)
    }

    /** Every piece starts on the fix the one before it ended on: no gap between a lift and a run. */
    private fun assertJoined(pieces: List<app.pistio.core.activity.LivePiece>) {
        for (k in 1 until pieces.size) assertEquals(pieces[k - 1].coordinates.last(), pieces[k].coordinates.first(), "gap before piece $k")
    }

    @Test
    fun onALiftTheNewestStretchStaysPartOfTheRide() {
        // A confirmed ride (the analysis ran 40 s ago), then 40 s more of it, the cabin running level: on a lift
        // now, one dashed line up to the dot. The same stretch while skiing is a run, joined to the lift.
        val p = track(340) { t -> if (t <= 300) 1500.0 + t * 2.0 else 2100.0 }
        val segs = listOf(ActivitySegment(ActivityKind.LIFT, 0, 300, 0.0, 300.0))
        val onLift = LiveTrack.pieces(p, segs, ActivityKind.LIFT)
        assertEquals(listOf(true), onLift.map { it.lift })
        assertEquals(p.last().coordinate, onLift.single().coordinates.last())
        val skiing = LiveTrack.pieces(p, segs, ActivityKind.SKIING)
        assertEquals(listOf(true, false), skiing.map { it.lift })
        assertJoined(skiing)
        // Without a state (not known yet), as before: the level stretch is the track line.
        assertEquals(listOf(true, false), LiveTrack.pieces(p, segs).map { it.lift })
    }

    @Test
    fun aRideJustBoardedIsALiftFromTheBottomStation() {
        // Skied down 3 minutes, 20 s in the queue, then 40 s up at 1 m/s: too short for a climb on its own, but the
        // live state says lift. The run ends where the skier boarded, and the lift starts there.
        val p = track(240) { t -> when { t <= 180 -> 2000.0 - t; t <= 200 -> 1820.0; else -> 1820.0 + (t - 200) * 1.0 } }
        val segs = listOf(ActivitySegment(ActivityKind.SKIING, 0, 180, 0.0, 180.0))
        assertEquals(listOf(false), LiveTrack.pieces(p, segs, ActivityKind.SKIING).map { it.lift })
        val pieces = LiveTrack.pieces(p, segs, ActivityKind.LIFT)
        assertEquals(listOf(false, true), pieces.map { it.lift })
        assertJoined(pieces)
        val board = LiveTrack.ranges(p, segs, ActivityKind.LIFT).last().second.first
        assertTrue(board in 190..205, "boarded at $board")
    }

    @Test
    fun aDescentAfterALiftIsNotPulledIntoIt() {
        // Off the lift and 60 m down already, the state still lagging on "lift": the run stays a run, and only a
        // new climb from its bottom would be a lift.
        val p = track(400) { t -> if (t <= 300) 1500.0 + t * 2.0 else 2100.0 - (t - 300) * 0.6 }
        val segs = listOf(ActivitySegment(ActivityKind.LIFT, 0, 300, 0.0, 300.0))
        val pieces = LiveTrack.pieces(p, segs, ActivityKind.LIFT)
        assertEquals(listOf(true, false), pieces.map { it.lift })
        assertJoined(pieces)
    }

    @Test
    fun liftsAndRunsShareTheirEnds() {
        val p = track(900) { t -> when { t <= 300 -> 1500.0 + t * 2.0; t <= 600 -> 2100.0 - (t - 300) * 2.0; else -> 1500.0 + (t - 600) * 2.0 } }
        val segs = listOf(
            ActivitySegment(ActivityKind.LIFT, 0, 300, 0.0, 300.0),
            ActivitySegment(ActivityKind.SKIING, 300, 600, 300.0, 600.0),
            ActivitySegment(ActivityKind.LIFT, 600, 900, 600.0, 900.0),
        )
        for (state in listOf(null, ActivityKind.LIFT, ActivityKind.SKIING)) {
            val pieces = LiveTrack.pieces(p, segs, state)
            assertEquals(listOf(true, false, true), pieces.map { it.lift }, "state $state")
            assertJoined(pieces)
        }
    }
}
