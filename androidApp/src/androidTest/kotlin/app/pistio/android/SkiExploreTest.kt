package app.pistio.android

import android.content.Intent
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.assertIsNotEnabled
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

    /** Build 35: the map servers busy for Poiana: a calm "we'll keep trying" chip, then the area loads by itself. */
    @Test fun explorePoiana_serversBusy_calmChipThenLoadsByItself() {
        away()
        app.pistio.android.data.ResortRepository.busyRetryMs = 5_000
        app.pistio.android.data.ResortRepository.forceBusyLoads = 1
        try {
            rule.tapText("EXPLORE RESORTS")
            rule.waitText("Search any ski area")
            rule.onNode(hasSetTextAction()).performTextInput("Poiana")
            val row = hasText("Poiana", substring = true) and androidx.compose.ui.test.hasClickAction() and !hasSetTextAction()
            rule.waitUntil(20_000) { rule.onAllNodes(row).fetchSemanticsNodes().isNotEmpty() }
            rule.waitForIdle()
            for (i in 1..3) {
                rule.onAllNodes(row)[0].performClick()
                if (runCatching { rule.waitText("Open slope map", 5_000) }.isSuccess) break
            }
            rule.tapText("Open slope map")
            rule.waitFor(hasTestTag("area_busy"), 30_000)
            rule.waitText("Map servers are busy", 5_000)
            T.shot("area-busy")
            assertFalse(rule.has("Couldn't load"))
            // Retries by itself (5 s here, 60 s in the app): the map opens, the chip goes.
            rule.waitUntil(120_000) { T.c.mapState.value?.first?.name?.contains("Poiana") == true }
            rule.waitGone(hasTestTag("area_busy"), 10_000)
            rule.waitFor(exploringBar, 20_000)
        } finally {
            app.pistio.android.data.ResortRepository.busyRetryMs = 60_000
            app.pistio.android.data.ResortRepository.forceBusyLoads = 0
        }
    }

    /** Opens a slope's sheet (the first piste of the open map), as a tap on it would. */
    private fun openFirstSlope(s: ActivityScenario<MainActivity>) {
        val map = T.c.mapState.value?.first ?: error("no map open")
        val way = map.ways.values.first { it.type == app.pistio.core.map.WayType.PISTE }
        s.onActivity { a -> androidx.lifecycle.ViewModelProvider(a)[AppViewModel::class.java].selectedWay.value = way }
        rule.waitText("Nickname it", 10_000)
    }

    /** Exploring from afar: no Report / Toilets chips, and Take me to previews a route instead of guiding (issue 227). */
    @Test fun exploring_noReport_takeMeToPreviews() {
        val s = away()
        exploreSinaia()
        assertFalse("no Report chip while exploring", rule.exists(hasText("Report", substring = false)))
        assertFalse("no Toilets chip while exploring", rule.has("Toilets"))
        openFirstSlope(s)
        T.shot("exploring-slope-sheet")
        rule.waitFor(hasTestTag("take_me_top"), 10_000)
        rule.onAllNodes(hasTestTag("take_me_top"), useUnmergedTree = true)[0].performClickSafe()
        rule.waitFor(hasTestTag("preview_ask"), 10_000)
        assertTrue("nothing guides them", T.c.navigator.active.value == null)
        s.close()
    }

    @Test fun atResort_slopeSheetHasTakeMeTo_andReportChip() {
        T.ready(at = T.POIANA)
        val s = T.launch()
        T.at(T.POIANA)
        rule.waitFor(startPanel, 120_000)
        rule.waitFor(hasText("Report", substring = false), 10_000)
        assertTrue(rule.has("Toilets"))
        openFirstSlope(s)
        rule.waitFor(hasTestTag("take_me_to"), 10_000)
        T.shot("at-resort-slope-sheet")
        s.close()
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

    /** Away, with nothing of an area left: the pill searches ski areas; no conditions line, no chips, no area open. */
    private fun assertAreaUnloaded() {
        rule.waitUntil(15_000) { T.c.mapState.value == null }
        rule.waitFor(hasTestTag("top_search") and androidx.compose.ui.test.hasAnyDescendant(hasText("Search ski areas")), 10_000)
        assertFalse("no conditions line", rule.exists(hasTestTag("conditions_line")))
        assertFalse("no Toilets chip", rule.has("Toilets"))
        assertFalse("no Report chip", rule.exists(hasText("Report", substring = false)))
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
        rule.onNode(hasContentDescription("Show where I am")).performClick() // back to where I am: leaves Explore
        rule.waitGone(exploringBar)
        rule.waitFor(awayCard)
        assertFalse(T.c.autoResort.browsing.value)
        assertTrue("camera on me after Back", near(s, T.AWAY, 5_000.0))
        T.shot("back-away-card")
        assertAreaUnloaded()
    }

    /** Build 34: away, the top pill searches ski areas: Explore opens with its search field focused. */
    @Test fun away_topSearch_opensExploreSearchFocused() {
        away()
        rule.waitFor(hasTestTag("top_search") and androidx.compose.ui.test.hasAnyDescendant(hasText("Search ski areas")))
        rule.onNode(hasTestTag("top_search")).performClick()
        rule.waitFor(hasTestTag("explore_search"))
        rule.waitUntil(5_000) { rule.onAllNodes(hasTestTag("explore_search") and androidx.compose.ui.test.isFocused()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasTestTag("explore_search")).performTextInput("Sinaia")
        val row = hasText("Sinaia") and androidx.compose.ui.test.hasClickAction() and !hasSetTextAction()
        rule.waitUntil(20_000) { rule.onAllNodes(row).fetchSemanticsNodes().isNotEmpty() }
        T.shot("top-search-explore")
    }

    /**
     * Build 29 bug: with the away card closed (X), the Exploring bar's Back did nothing. Since build 34 leaving Explore
     * for home unloads the explored area entirely: no map left behind the away card, no Exploring bar to come back.
     */
    @Test fun backFromExplore_unloadsArea_nothingLeftBehindAwayCard() {
        val s = away()
        exploreSinaia()
        T.keepMocking(T.AWAY, 20)
        rule.onNode(hasContentDescription("Show where I am")).performClick() // back to where I am: leaves Explore
        rule.waitFor(awayCard)
        assertAreaUnloaded()
        assertFalse(rule.exists(exploringBar))
        assertTrue("camera on me after Back", near(s, T.AWAY, 5_000.0))
        T.shot("back-unloaded")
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

    /** Build 31: the location button (map or Exploring bar) leaves Explore for where I am, at street zoom. */
    @Test fun locationButton_exploring_leavesExploreForMe() {
        val s = away()
        exploreSinaia()
        T.keepMocking(T.AWAY, 25)
        rule.onNode(hasContentDescription("Show where I am")).performClick()
        rule.waitGone(exploringBar, 15_000)
        rule.waitFor(awayCard, 15_000)
        assertFalse(T.c.autoResort.browsing.value)
        // Sinaia is ~100 km away: just me and my town (build 30 showed the whole way there, i.e. Europe for Madonna).
        assertTrue("centred on me", near(s, T.AWAY, 2_000.0))
        assertAreaUnloaded()
        rule.waitForIdle(); Thread.sleep(1_000)
        val span = T.mapSpanKm(s)
        assertNotNull(span)
        assertTrue("the town around me, not the way there ($span km)", span!! in 10.0..25.0)
        T.shot("locate-exploring-leaves")
    }

    /** Build 31: Explore → Sinaia → look around → Back: the camera on Sinaia again, still exploring. */
    /** Build 35: exploring Sinaia, panning well away from it goes home, and the camera stays where I panned. */
    @Test fun exploring_panAway_goesHome_cameraStays() {
        val s = away()
        exploreSinaia()
        assertTrue("camera on Sinaia first", near(s, sinaia.box.center, 8_000.0, 40_000))
        rule.waitForIdle(); Thread.sleep(2_000) // settled there
        val panned = Coordinate(44.9, 25.9) // ~60 km from Sinaia, ~70 km from home
        T.panMap(s, panned, 10.0)
        rule.waitGone(exploringBar, 15_000)
        assertFalse(T.c.autoResort.browsing.value)
        rule.waitFor(awayCard, 10_000)
        assertAreaUnloaded()
        Thread.sleep(3_000)
        assertTrue("camera not moved back", near(s, panned, 10_000.0, 3_000))
        T.shot("explore-pan-away-home")
    }

    /** Build 35: the Exploring card's mountain button flies the camera back over the area; still exploring. */
    @Test fun exploring_slopesButton_recentresOnArea_staysExploring() {
        val s = away()
        exploreSinaia()
        rule.waitForIdle(); Thread.sleep(2_000)
        // Zoomed far out over it (the centre still on the area: not a pan away).
        T.panMap(s, sinaia.box.center, 8.0)
        Thread.sleep(2_500)
        val wide = T.mapSpanKm(s) ?: 0.0
        rule.onNode(hasTestTag("exploring_slopes")).performClick()
        assertTrue("camera on Sinaia", near(s, sinaia.box.center, 4_000.0))
        rule.waitUntil(10_000) { (T.mapSpanKm(s) ?: wide) < wide / 4 }
        assertTrue(T.c.autoResort.browsing.value)
        assertTrue(rule.exists(exploringBar))
        assertTrue(rule.exists(hasTestTag("exploring_info")))
        T.shot("exploring-slopes-button")
    }

    /** Build 35: from home, zooming in close over a ski area = in that area (no START). */
    @Test fun home_zoomInOverResort_exploresIt_noStart() {
        val s = away()
        T.panMap(s, sinaia.box.center, 14.0)
        rule.waitFor(exploringBar, 120_000)
        rule.waitText("SINAIA")
        assertTrue(T.c.autoResort.browsing.value)
        assertFalse(rule.exists(startPanel))
        T.shot("home-zoom-in-explores")
        // The location arrow: home again.
        T.keepMocking(T.AWAY, 25)
        rule.onNode(hasContentDescription("Show where I am")).performClick()
        rule.waitGone(exploringBar, 15_000)
        rule.waitFor(awayCard, 15_000)
        assertAreaUnloaded()
        assertTrue("home at city zoom", near(s, T.AWAY, 3_000.0))
    }

    /** Build 35: recording at Poiana, exploring Sinaia, then the location arrow: back on Poiana, still recording. */
    @Test fun recording_exploreAnother_location_backOnRecordingResort() {
        T.ready(at = T.POIANA)
        val s = T.launch()
        T.at(T.POIANA)
        rule.waitFor(startPanel, 120_000)
        rule.tapText("START")
        rule.waitFor(hasTestTag("recording_panel"))
        T.ctx.startActivity(Intent(T.ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(app.pistio.android.data.FreshSnow.EXTRA_RESORT, true)
            .putExtra(app.pistio.android.data.FreshSnow.EXTRA_LAT, sinaia.box.center.latitude)
            .putExtra(app.pistio.android.data.FreshSnow.EXTRA_LON, sinaia.box.center.longitude)
            .putExtra(app.pistio.android.data.FreshSnow.EXTRA_AREA, "Sinaia"))
        rule.tapText("Open slope map")
        rule.waitUntil(120_000) { T.c.mapState.value?.first?.name == "Sinaia" }
        assertTrue(T.c.tracker.state.value.isRecording)
        T.keepMocking(T.POIANA, 40)
        rule.onNode(hasContentDescription("Show where I am")).performClick()
        rule.waitUntil(120_000) { T.c.mapState.value?.first?.id == "poiana-brasov" }
        rule.waitFor(hasTestTag("recording_panel"), 20_000)
        assertFalse(T.c.autoResort.browsing.value)
        assertTrue("still recording", T.c.tracker.state.value.isRecording)
        assertTrue("camera on me at Poiana", near(s, T.POIANA, 3_000.0))
        T.shot("recording-explore-back")
        T.inst.runOnMainSync { T.c.tracker.discardRecording() }
    }

    @Test fun relaunchWhileExploring_goesHome() {
        val s = away()
        exploreSinaia()
        // A rotation keeps the visit.
        s.recreate()
        rule.waitFor(exploringBar, 30_000)
        // Opened again: home (away card, nothing loaded).
        s.close()
        T.keepMocking(T.AWAY, 20)
        val s2 = T.launch()
        rule.waitFor(awayCard, 30_000)
        assertFalse(rule.exists(exploringBar))
        assertFalse(T.c.autoResort.browsing.value)
        assertAreaUnloaded()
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
        rule.onNode(hasContentDescription("Show where I am")).performClick() // back to where I am: leaves Explore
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
        rule.onNode(hasContentDescription("Show where I am")).performClick() // back to where I am: leaves Explore
        rule.waitFor(startPanel, 150_000)
        rule.waitText("SINAIA")
        assertFalse(T.c.autoResort.browsing.value)
    }

    /**
     * Build 33 (found on iOS): Back to where I am while the explored area is still loading dropped the fix (an area
     * is opening), so the explored map stayed and the card said "not at a ski area" at my own resort.
     */
    @Test fun atSinaia_explorePoiana_backWhileLoading_returnsToSinaiaWithStart() {
        val atSinaia = Coordinate(45.3515, 25.5260)
        T.ready(at = atSinaia)
        T.launch()
        T.at(atSinaia)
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
        rule.waitFor(exploringBar, 120_000)
        val wasLoading = T.c.resorts.isLoading
        T.keepMocking(atSinaia, 60)
        rule.onNode(hasContentDescription("Show where I am")).performClick() // at once, Poiana possibly still loading
        rule.waitFor(startPanel, 90_000)
        rule.waitText("SINAIA")
        assertFalse(rule.exists(awayCard))
        assertFalse(T.c.autoResort.browsing.value)
        android.util.Log.i("PistioTest", "backWhileLoading: poiana was loading=$wasLoading")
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
        // The chip under the search bar: "Weather and webcams", or "1 cam" once a webcam is known.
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
