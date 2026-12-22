package app.pistio.android

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.pistio.core.PistioCore
import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.DemoDay
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A past day in the Logbook has no "Lift queues" card any more: a lift's queues show when that lift's ride is
 * tapped in the timeline, as every ride on that lift that day with its wait ("10:42 · 3 min wait").
 */
@RunWith(AndroidJUnit4::class)
class LiftQueueLogbookTest {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val failShot = FailShot()

    private val rideLine = SemanticsMatcher("a ride line, \"10:42 · …\"") { n ->
        n.config.getOrNull(SemanticsProperties.Text)?.any { Regex("^\\d\\d:\\d\\d · ").containsMatchIn(it.text) } == true
    }

    @Test fun logbookDay_noQueueCard_liftRideShowsItsWaits() {
        T.ready(at = T.POIANA)
        T.launch()
        T.at(T.POIANA)
        rule.waitFor(hasTestTag("start_panel"), 120_000)
        val map = T.c.mapState.value!!.first
        // A morning on this area's lifts, saved as a finished day with its queues measured on the map.
        val points = DemoDay.track(map, T.POIANA, app.pistio.core.Time.now() - 3600)
        val day = PistioCore.withLiftQueues(PistioCore.recordedDay(points), map)
        assertTrue("the morning rides lifts", day.segments.any { it.kind == ActivityKind.LIFT })
        kotlinx.coroutines.runBlocking { T.c.logbook.add(listOf(day)) }

        rule.tapText("Logbook")
        rule.waitFor(hasTestTag("logbook_day"), 30_000)
        rule.onAllNodes(hasTestTag("logbook_day"), useUnmergedTree = true)[0].performClickSafe()
        rule.waitFor(hasContentDescription("Full-screen map"), 60_000)
        rule.waitFor(hasTestTag("best_run"), 10_000)
        rule.waitFor(hasTestTag("timeline_lift"), 60_000)
        // The day screen has no lift-queue card (its whole column is composed, so nothing hides below the fold).
        assertFalse(rule.has("Lift queues"))
        assertFalse(rule.exists(rideLine))
        T.shot("logbook-day-no-queue-card")

        rule.onAllNodes(hasTestTag("timeline_lift"), useUnmergedTree = true)[0].performClickSafe()
        rule.waitFor(hasTestTag("liftRideWait"), 10_000)
        rule.waitFor(rideLine, 10_000)
        assertTrue(rule.has("Your rides on this lift"))
        runCatching { rule.onAllNodes(hasTestTag("liftWaits"), useUnmergedTree = true)[0].performScrollTo() }
        T.shot("logbook-lift-ride-waits")
    }
}
