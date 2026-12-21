package app.pistio.android

import android.content.Intent
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.pistio.android.data.SkiAreas
import app.pistio.core.Coordinate
import app.pistio.core.conditions.ResortConditions
import app.pistio.core.conditions.Webcam
import app.pistio.core.map.ResortInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Ski tab away from the slopes and Explore, every way in and out (iPhone parity: PistioUITests/ExploreUITests).
 * Needs the network for the ski area maps (the Pistio server's /api/area, as on a phone).
 */
@RunWith(AndroidJUnit4::class)
class SkiExploreTest {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val failShot = FailShot()

    private val sinaia: ResortInfo by lazy { SkiAreas.catalog(T.ctx).areas.first { it.name == "Sinaia" } }
    private val awayCard = hasTestTag("away_card")
    private val exploringBar = hasTestTag("exploring_bar")
    private val startPanel = hasTestTag("start_panel")

    private fun vm(s: ActivityScenario<MainActivity>): AppViewModel {
        var v: AppViewModel? = null
        s.onActivity { v = ViewModelProvider(it)[AppViewModel::class.java] }
        return v!!
    }

    /** Signed in, at home in Bucharest: the away card. */
    private fun away(): ActivityScenario<MainActivity> {
        T.ready()
        val s = T.launch()
        T.at(T.AWAY)
        rule.waitFor(awayCard)
        rule.waitText("You're not at a ski area")
        return s
    }

    /** Away card > EXPLORE RESORTS > search Sinaia > its row (one tap) > the resort page. */
    private fun openSinaiaPage() {
        rule.tapText("EXPLORE RESORTS")
        rule.waitText("Search any ski area")
        rule.onNode(hasSetTextAction()).performTextInput("Sinaia")
        // The row, not the search field (which has the same text).
        val row = hasText("Sinaia") and androidx.compose.ui.test.hasClickAction() and !hasSetTextAction()
        rule.waitUntil(20_000) { rule.onAllNodes(row).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        // One tap opens the page; a tap while the keyboard is still sliding in can miss, so up to three.
        for (i in 1..3) {
            rule.onAllNodes(row)[0].performClick()
            if (runCatching { rule.waitText("Open slope map", 5_000) }.isSuccess) break
        }
        rule.waitText("Open slope map")
    }

    /** ... > Open slope map: exploring Sinaia (its map loaded). */
    private fun exploreSinaia() {
        openSinaiaPage()
        rule.tapText("Open slope map")
        rule.waitFor(exploringBar, 120_000)
        rule.waitText("SINAIA")
        assertTrue(T.c.autoResort.browsing.value)
        assertFalse(rule.exists(awayCard))
    }

    private fun near(s: ActivityScenario<MainActivity>, c: Coordinate, metres: Double, timeoutMs: Long = 25_000): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            // Let Compose draw (in a test its frames advance only while the test waits on it).
            rule.waitForIdle()
            val m = T.mapCenter(s)
            if (m != null && m.distanceTo(c) < metres) return true
            Thread.sleep(500)
        }
        return false
    }

    @Test fun awayCard_showsAndExploreRowOpensResortPage() {
        away()
        T.shot("away-card")
        openSinaiaPage()
        rule.waitText("km away")
        T.shot("resort-page")
        // Closing the page goes back to Explore (still open underneath), then Back closes Explore.
        // The page's own X (the away card underneath has one too).
        rule.onNode(hasContentDescription("Close") and androidx.compose.ui.test.hasAnyAncestor(
            androidx.compose.ui.test.hasAnyDescendant(hasText("Open slope map")))).performClick()
        rule.waitGone(hasText("Open slope map"))
        rule.waitFor(hasSetTextAction())
        T.shot("explore-before-back")
        rule.onNode(hasContentDescription("Back")).performClick()
        rule.waitFor(awayCard)
    }

    @Test fun openSlopeMap_showsExploringBar_backShowsAwayCardAndCentresOnMe() {
        val s = away()
        exploreSinaia()
        T.shot("exploring-bar")
        T.keepMocking(T.AWAY, 25)
        rule.tapText("Back to where I am")
        rule.waitGone(exploringBar)
        rule.waitFor(awayCard)
        assertFalse(T.c.autoResort.browsing.value)
        assertTrue("camera on me after Back", near(s, T.AWAY, 5_000.0))
        T.shot("back-away-card")
    }

    /** Build 29 bug: with the away card closed (X), the Exploring bar's Back did nothing. */
    @Test fun backAfterClosingAwayCard_leavesAndShowsAwayCard() {
        val s = away()
        exploreSinaia()
        T.keepMocking(T.AWAY, 20)
        rule.tapText("Back to where I am")
        rule.waitFor(awayCard)
        // The map still shows Sinaia, so the away card has an X. Close it: the Exploring bar is back.
        rule.onNode(hasContentDescription("Close")).performClick()
        rule.waitFor(exploringBar)
        // Pan away from me, so "the camera came back" means something.
        T.shot("back-after-x-before")
        T.keepMocking(T.AWAY, 25)
        rule.tapText("Back to where I am")
        rule.waitGone(exploringBar, 10_000)
        rule.waitFor(awayCard, 10_000)
        assertTrue("camera on me after Back", near(s, T.AWAY, 5_000.0))
        T.shot("back-after-x-after")
    }

    @Test fun locationButton_away_centresOnMeWithoutExploring() {
        val s = away()
        T.shot("locate-away-before")
        T.keepMocking(T.AWAY2, 25)
        rule.onNode(hasContentDescription("Show where I am")).performClick()
        // The fix is the one just pushed, or the one a moment before (the app accepts a minute-old fix).
        val onMe = near(s, T.AWAY2, 3_000.0) || near(s, T.AWAY, 3_000.0, 1_000)
        val c = T.mapCenter(s)
        assertTrue("camera on me (centre ${c?.let { "%.3f,%.3f".format(it.latitude, it.longitude) }})", onMe)
        assertFalse("not exploring", T.c.autoResort.browsing.value)
        assertFalse(rule.exists(exploringBar))
        rule.waitFor(awayCard)
        T.shot("locate-away-after")
    }

    @Test fun locationButton_exploring_staysInExplore() {
        val s = away()
        exploreSinaia()
        T.keepMocking(T.AWAY, 25)
        rule.onNode(hasContentDescription("Show where I am")).performClick()
        rule.waitText("km away")
        // Both me and Sinaia in view: the centre is between us, well away from both.
        Thread.sleep(3_000)
        val m = T.mapCenter(s)
        assertNotNull(m)
        assertTrue(T.c.autoResort.browsing.value)
        assertTrue(rule.exists(exploringBar))
        T.shot("locate-exploring")
    }

    @Test fun relaunchWhileExploring_keepsBarAndBackStillWorks() {
        val s = away()
        exploreSinaia()
        // The activity goes and comes back (the process stays): still exploring, and Back still leaves.
        s.recreate()
        rule.waitFor(exploringBar, 30_000)
        s.close()
        val s2 = T.launch()
        rule.waitFor(exploringBar, 30_000)
        T.keepMocking(T.AWAY, 20)
        rule.tapText("Back to where I am")
        rule.waitGone(exploringBar)
        rule.waitFor(awayCard)
        s2.close()
    }

    @Test fun atResort_start_thenExploreAnother_backReturnsWithStart() {
        T.ready(at = T.POIANA)
        val s = T.launch()
        T.at(T.POIANA)
        rule.waitFor(startPanel, 120_000)
        rule.waitText("START")
        T.shot("at-resort-start")
        // At a resort the location button follows me.
        T.keepMocking(T.POIANA, 10)
        rule.onNode(hasContentDescription("Show where I am")).performClick()
        assertTrue("follow me", near(s, T.POIANA, 1_500.0))
        // A fresh-snow notification opens Sinaia's page; Open slope map explores it.
        T.ctx.startActivity(Intent(T.ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(app.pistio.android.data.FreshSnow.EXTRA_RESORT, true)
            .putExtra(app.pistio.android.data.FreshSnow.EXTRA_LAT, sinaia.box.center.latitude)
            .putExtra(app.pistio.android.data.FreshSnow.EXTRA_LON, sinaia.box.center.longitude)
            .putExtra(app.pistio.android.data.FreshSnow.EXTRA_AREA, "Sinaia"))
        rule.waitText("Open slope map")
        rule.tapText("Open slope map")
        rule.waitFor(exploringBar, 120_000)
        assertFalse(rule.exists(startPanel))
        T.at(T.POIANA)
        T.keepMocking(T.POIANA, 25)
        rule.tapText("Back to where I am")
        rule.waitFor(startPanel, 120_000)
        rule.waitText("POIANA")
        assertFalse(T.c.autoResort.browsing.value)
        T.shot("back-to-resort-start")
    }

    /**
     * At a resort, explore another one: fixes keep coming in while the explored area loads (the open area is still
     * mine then). They must not end Explore (bug found by the iOS UI test, same logic on Android).
     */
    @Test fun atSinaia_explorePoiana_fixesWhileLoading_keepExplore_backReturnsWithStart() {
        val atSinaia = Coordinate(45.3515, 25.5260)
        T.ready(at = atSinaia)
        T.launch()
        T.at(atSinaia)
        // Sinaia isn't built in: found online (a failed lookup is retried after 2 minutes, on the next fix).
        T.keepMocking(atSinaia, 200)
        rule.waitFor(startPanel, 200_000)
        rule.waitText("SINAIA")
        val poiana = ResortInfo.preset("poiana-brasov")!!
        T.ctx.startActivity(Intent(T.ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(app.pistio.android.data.FreshSnow.EXTRA_RESORT, true)
            .putExtra(app.pistio.android.data.FreshSnow.EXTRA_LAT, poiana.box.center.latitude)
            .putExtra(app.pistio.android.data.FreshSnow.EXTRA_LON, poiana.box.center.longitude)
            .putExtra(app.pistio.android.data.FreshSnow.EXTRA_AREA, "Poiana Brașov"))
        rule.tapText("Open slope map")
        // My GPS keeps reporting Sinaia while Poiana loads.
        repeat(6) { Thread.sleep(500); T.at(atSinaia) }
        rule.waitFor(exploringBar, 120_000)
        rule.waitText("POIANA")
        repeat(3) { Thread.sleep(1000); T.at(atSinaia) }
        assertTrue("still exploring", T.c.autoResort.browsing.value)
        assertTrue(rule.exists(exploringBar))
        assertFalse(rule.exists(startPanel))
        T.shot("explore-from-resort")
        T.keepMocking(atSinaia, 25)
        rule.tapText("Back to where I am")
        rule.waitFor(startPanel, 150_000)
        rule.waitText("SINAIA")
        assertFalse(T.c.autoResort.browsing.value)
    }

    @Test fun conditionsPanel_opensAndCloses_webcamsOnResortPage() {
        T.ready(at = T.POIANA)
        val s = T.launch()
        T.at(T.POIANA)
        rule.waitFor(startPanel, 120_000)
        val v = vm(s)
        val info = T.c.resorts.info.value!!
        // No server session on the emulator: conditions with one webcam, as if loaded.
        T.inst.runOnMainSync {
            T.c.weather.showForTest(v.conditionsQuery(info), ResortConditions(webcams = listOf(
                Webcam("test-cam", "Test cam", info.box.center.latitude, info.box.center.longitude, pageUrl = "https://example.com/cam"))))
        }
        // The chip under the search bar: "Conditions, forecast and webcams", or "1 cam" once a webcam is known.
        rule.onAllNodes(hasText("Conditions", substring = true) or hasText("1 cam", substring = true)).onFirst().performClick()
        rule.waitText("All conditions, forecast and webcams")
        rule.waitText("Test cam")
        T.shot("conditions-panel")
        T.device.pressBack()
        rule.waitGone(hasText("All conditions, forecast and webcams"))
        // Again, then on to the resort page.
        rule.onAllNodes(hasText("Conditions", substring = true) or hasText("1 cam", substring = true)).onFirst().performClick()
        rule.tapText("All conditions, forecast and webcams")
        rule.waitText("You're here")
        rule.waitText("Test cam")
        // At the area: no "Open slope map" (it's open already).
        assertFalse(rule.has("Open slope map"))
        rule.tapText("Test cam")
        rule.waitText("example.com")
        T.shot("webcam-browser")
        rule.onAllNodes(hasContentDescription("Close")).onLast().performClick()
        rule.waitGone(hasText("example.com", substring = false))
        // Long-press: report it.
        rule.onAllNodes(hasText("Test cam"))[0].performTouchInput { longClick() }
        rule.waitText("What's wrong with this webcam?")
        rule.tapText("Cancel")
        rule.onAllNodes(hasContentDescription("Close")).onLast().performClick()
        rule.waitGone(hasText("You're here"))
    }
}
