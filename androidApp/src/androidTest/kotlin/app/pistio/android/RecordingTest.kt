package app.pistio.android

import android.location.Location
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.pistio.core.Coordinate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** START at a ski area, a replayed morning (a lift, a run, a stop), auto-pause, Finish, and the day in the Logbook. */
@RunWith(AndroidJUnit4::class)
class RecordingTest {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val failShot = FailShot()

    /**
     * About 17 minutes ending now at Poiana Brașov: 8 min up a lift (700 m), a 3 min run down, then standing still
     * 6.5 min (auto-pause needs 5). Fixes every 5 s (10 s while still), 8 m accurate, with altitude and speed.
     */
    private fun morning(spot: Coordinate): List<Location> {
        val bottom = Coordinate(45.5900, 25.5550)
        val top = Coordinate(45.5990, 25.5400)
        val now = System.currentTimeMillis()
        val start = now - (8 * 60 + 3 * 60 + 420) * 1000L
        val out = mutableListOf<Location>()
        fun lerp(a: Coordinate, b: Coordinate, f: Double) = Coordinate(a.latitude + (b.latitude - a.latitude) * f, a.longitude + (b.longitude - a.longitude) * f)
        val d = bottom.distanceTo(top)
        for (i in 0..96) { // lift: 480 s
            val f = i / 96.0
            out += T.location(lerp(bottom, top, f), 6f, 1000.0 + 700 * f, start + i * 5_000L, (d / 480).toFloat())
        }
        val runStart = start + 480_000L
        for (i in 1..36) { // run: 180 s
            val f = i / 36.0
            out += T.location(lerp(top, bottom, f), 6f, 1700.0 - 700 * f, runStart + i * 5_000L, (d / 180).toFloat())
        }
        val stillStart = runStart + 180_000L
        // Still on the slope, away from any lift station (a queue there would wait 25 min before pausing).
        for (i in 1..42) { // still: 420 s, a few metres of jitter
            val j = ((i % 3) - 1) * 0.00002
            out += T.location(Coordinate(spot.latitude + j, spot.longitude - j), 6f, 1000.0, stillStart + i * 10_000L, 0f)
        }
        return out
    }

    /** Near [near], at least 300 m from every lift station of the open map (a queue there waits 25 min to pause). */
    private fun quietSpot(near: Coordinate): Coordinate {
        val ends = T.c.mapState.value?.first?.ways?.values.orEmpty().filter { it.isLift }
            .flatMap { listOfNotNull(it.geometry.firstOrNull(), it.geometry.lastOrNull()) }
        val candidates = (-6..6).flatMap { a -> (-6..6).map { b -> Coordinate(near.latitude + a * 0.001, near.longitude + b * 0.0014) } }
        return candidates.filter { c -> ends.all { it.distanceTo(c) > 300 } }.minByOrNull { it.distanceTo(near) } ?: near
    }

    @Test fun start_record_autoPause_finish_logbookDay() {
        T.ready(at = T.POIANA)
        T.launch()
        T.at(T.POIANA)
        rule.waitFor(hasTestTag("start_panel"), 120_000)
        rule.tapText("START")
        rule.waitFor(hasTestTag("recording_panel"))
        T.shot("recording-peek")
        rule.onNode(hasTestTag("drawer_handle")).performClick() // a day opens at a peek, the map has the room
        rule.waitText("Your stats show up after your first run")
        assertTrue(T.c.tracker.state.value.isRecording)
        T.shot("recording-start")

        // Where the morning ends, standing still: the phone's GPS (the recording service) says the same from now on.
        val spot = quietSpot(Coordinate(45.5900, 25.5550))
        T.keepMocking(spot, 120)
        val fixes = morning(spot)
        T.inst.runOnMainSync { T.c.tracker.ingest(fixes) }
        // Standing still 5 minutes: paused by itself.
        rule.waitText("Paused", 30_000)
        assertTrue(T.c.tracker.state.value.isPaused)
        T.shot("recording-autopaused")
        // A good fix 100 m away wakes it up.
        val moved = Coordinate(spot.latitude + 0.0012, spot.longitude)
        T.keepMocking(moved, 60)
        T.inst.runOnMainSync { T.c.tracker.ingest(listOf(T.location(moved, 6f, 1000.0))) }
        rule.waitUntil(10_000) { !T.c.tracker.state.value.isPaused }

        rule.tapText("Finish ski day")
        rule.waitText("Finish your ski day?")
        rule.onNode(hasText("Finish", substring = false)).performClick()
        // The finished day opens by itself.
        rule.waitFor(hasContentDescription("Full-screen map"), 60_000)
        assertFalse(T.c.tracker.state.value.isRecording)
        T.shot("finished-day")
        rule.onNode(hasContentDescription("Back")).performClick()
        rule.waitFor(hasTestTag("logbook_day"), 30_000)
        assertEquals(1, T.c.logbook.days.value.size)
        T.shot("logbook-list")
        rule.onNode(hasTestTag("logbook_day"), useUnmergedTree = true).performClick()
        rule.waitFor(hasContentDescription("Full-screen map"), 60_000)
        T.shot("logbook-day")
        rule.onNode(hasContentDescription("Back")).performClick()
        rule.waitFor(hasTestTag("logbook_day"))
    }

    @Test fun pauseAndResumeByHand() {
        T.ready(at = T.POIANA)
        T.launch()
        T.at(T.POIANA)
        rule.waitFor(hasTestTag("start_panel"), 120_000)
        rule.tapText("START")
        rule.waitFor(hasTestTag("recording_panel"))
        rule.onNode(hasTestTag("drawer_handle")).performClick()
        rule.tapText("Pause")
        rule.waitText("Resume")
        assertTrue(T.c.tracker.state.value.isPaused)
        rule.tapText("Resume")
        rule.waitText("Pause")
        assertFalse(T.c.tracker.state.value.isPaused)
        // Finish with almost nothing recorded: no day is saved.
        rule.tapText("Finish ski day")
        rule.onNode(hasText("Finish", substring = false)).performClick()
        rule.waitFor(hasTestTag("start_panel"), 30_000)
        assertEquals(0, T.c.logbook.days.value.size)
    }
}
