package app.pistio.android

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import app.pistio.android.data.PresenceManager
import app.pistio.core.Coordinate
import app.pistio.core.conditions.ResortConditions
import app.pistio.core.conditions.Webcam
import app.pistio.core.community.ClosedAnswer
import app.pistio.core.i18n.Texts
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ErrorCollector
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * A picture of every tab, main sheet, dialog and empty state, for the review every build passes before it is uploaded
 * (docs/design-system.md, "Screen tour"; iPhone: PistioUITests/ScreenTourUITests). It also fails on what a machine can
 * see: a text cut off, and two buttons side by side with different heights (one of them wrapped).
 *
 * One language per run, `-Pandroid.testInstrumentationRunnerArguments.tourLang=ro`; tools/screens/android.sh runs it.
 */
@RunWith(AndroidJUnit4::class)
class ScreenTourTest {
    @get:Rule val rule = createEmptyComposeRule()
    /** One run shows every problem, not just the first. */
    @get:Rule val problems = ErrorCollector()

    private val lang = InstrumentationRegistry.getArguments().getString("tourLang") ?: "en"
    private val mayrhofen = Coordinate(47.1640, 11.8420)
    private val texts: Texts get() = T.c.speech().texts
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val used = mutableSetOf<String>()

    @After fun switchesOff() {
        used.forEach { T.shell("setprop debug.pistio.$it 0") }
        T.shell("settings put system font_scale 1.0")
        PresenceManager.forceUndo = false
        PresenceManager.forceAccuracyOff = false
        app.pistio.android.data.Connectivity.pretendOffline(false)
    }

    @Test fun t01_firstOpen() {
        T.inst.runOnMainSync { T.c.settings.update { it.copy(language = lang) } }
        scenario = T.launch()
        Thread.sleep(3_000)
        shot("01-sign-in")
    }

    @Test fun t02_awayAndExplore() {
        start(T.AWAY)
        step("away") { rule.waitFor(hasTestTag("away_card"), 30_000); shot("02-ski-away") }
        step("explore") {
            vm { it.showExplore.value = true }
            exploreList()
            shot("02-explore-resorts")
        }
        step("resort page") {
            val area = app.pistio.android.data.SkiAreas.catalog(T.ctx).areas.first { it.name.contains("Mayrhofen", ignoreCase = true) }
            vm { it.showExplore.value = false; it.resortPage.value = area }
            Thread.sleep(3_000)
            shot("02-resort-page"); down(); shot("02-resort-page-below"); down(); shot("02-resort-page-end")
        }
    }

    /** Location never asked, then refused twice (Android asks no more): "Turn on location" is the big button. */
    private fun locationOff(size: String = "") {
        T.disclosureAnswered()
        T.mapsSaved()
        T.signedIn()
        T.inst.runOnMainSync { T.c.settings.update { it.copy(language = lang) } }
        scenario = T.launch()
        step("never asked") { rule.waitFor(hasTestTag("find_me"), 30_000); Thread.sleep(1_000); shot("02-location-never-asked$size") }
        if (android.os.Build.VERSION.SDK_INT < 30) return // older ones need "Don't ask again" ticked
        step("refused") {
            repeat(2) {
                rule.onNode(hasTestTag("find_me")).performScrollTo()
                tapTag("find_me")
                // At the largest text the phone's own question is taller than a small screen: its last answer is further down.
                val refused = T.tapSystem(*T.DENY, timeoutMs = 5_000) || run {
                    T.device.swipe(T.device.displayWidth / 2, T.device.displayHeight * 3 / 4, T.device.displayWidth / 2, T.device.displayHeight / 4, 20)
                    T.tapSystem(*T.DENY)
                }
                check(refused) { "the phone didn't ask, or its answers can't be reached" }
                Thread.sleep(1_000)
            }
            rule.waitFor(hasText(texts.turnOnLocationInSettings), 10_000)
            shot("02-location-refused$size")
        }
    }

    @Test fun t02c_locationOff() = locationOff()

    @Test fun t02d_locationOffLargestText() { T.shell("settings put system font_scale 2.0"); locationOff("-largest-text") }

    @Test fun t03_skiScreenAndSlope() {
        start(mayrhofen, "friendsskiing")
        step("start") { rule.waitFor(hasTestTag("start_panel"), 120_000); Thread.sleep(4_000); shot("03-ski-start"); microphone() }
        // Three friends in one place: one marker, and a tap says who.
        step("friends together") {
            val at = Coordinate(47.1650, 11.8050)
            T.friendsHere(listOf("Marc", "Rafaela", "Andreea"), at)
            T.panMap(scenario, at, 15.0)
            Thread.sleep(4_000)
            shot("03-friends-together")
            // The marker stands on the middle of the map: its face is a little above.
            T.tapMapAbove(scenario, at, 40)
            rule.waitFor(hasTestTag("together_friend"), 10_000)
            shot("03-friends-together-list")
            T.device.pressBack()
            T.friendsHere(emptyList(), at)
        }
        step("conditions") {
            tapTag("conditions_line")
            shot("03-conditions"); down(); shot("03-conditions-below")
            T.device.pressBack()
        }
        step("search") {
            tapTag("top_search"); shot("03-search")
            val row = { rule.onAllNodes(hasTestTag("way_row"), useUnmergedTree = true)[1] }
            row().performTouchInput { swipeLeft(right * 0.9f, right * 0.5f) }
            shot("03-search-swiped")
            tapTag("not_here")
            rule.waitFor(hasTestTag("fix_undo"))
            shot("03-search-not-here")
            tapTag("fix_undo")
            T.device.pressBack(); T.device.pressBack()
        }
        step("slope") {
            val map = T.c.mapState.value?.first ?: error("no map open")
            val way = map.ways.values.firstOrNull { it.name?.contains("Rastkogel", ignoreCase = true) == true } ?: map.ways.values.first { !it.isLift }
            vm { it.selectedWay.value = way }
            rule.waitFor(hasTestTag("take_me_to"), 15_000)
            shot("03-slope-card"); down(); shot("03-slope-card-below"); down(); shot("03-slope-card-end")
        }
        step("nickname") {
            rule.tapText(texts.nicknameIt)
            shot("03-nickname")
            rule.onNode(hasTestTag("nickname")).performTextInput("N1")
            rule.tapText(texts.save)
            // Saved: now it's listed, to change or remove.
            rule.tapText(texts.nicknameIt)
            shot("03-nickname-saved")
            check(rule.has("“N1”")) { "the saved nickname isn't listed" }
            rule.tapText(texts.cancel)
        }
        vm { it.selectedWay.value = null }
        step("lift") {
            val lift = T.c.mapState.value?.first?.ways?.values?.firstOrNull { it.isLift && it.name == "Ahornbahn" } ?: error("no lift")
            vm { it.selectedWay.value = lift }
            rule.waitFor(hasTestTag("take_me_to"), 15_000)
            rule.waitFor(hasTestTag("lift_hours"))
            shot("03-lift-card"); down(); shot("03-lift-card-below")
            // One that isn't there and one that's missing, both only on this phone.
            rule.onNode(hasTestTag("something_missing")).performScrollTo()
            shot("03-lift-card-at-the-top")
            rule.onAllNodes(hasTestTag("spot_row"), useUnmergedTree = true)[0].performTouchInput { swipeLeft(right * 0.9f, right * 0.5f) }
            shot("03-not-here-swiped")
            eachSlopeOnce()
            tapTag("not_here")
            rule.waitFor(hasTestTag("fix_undo"))
            shot("03-not-here-said")
            eachSlopeOnce()
            tapTag("something_missing")
            rule.waitFor(hasTestTag("missing_send"))
            shot("03-missing")
            tapTag("missing_lift"); shot("03-missing-lift")
            tapTag("missing_slope"); tapTag("missing_colour_INTERMEDIATE")
            rule.onNode(hasTestTag("missing_label")).performTextInput("77 Fortini")
            T.device.pressBack() // the keyboard
            shot("03-missing-filled-in")
            rule.onNode(hasTestTag("missing_send")).performScrollTo()
            tapTag("missing_send")
            Thread.sleep(1_500)
            rule.onNode(hasTestTag("something_missing")).performScrollTo()
            shot("03-missing-added")
            // Said on the phone only: a guest's reports never leave it.
            rule.tapText(texts.reportAProblem)
            rule.waitFor(hasTestTag("closed_for_good_choice"))
            shot("03-report-a-problem")
            tapTag("closed_for_good_choice")
            shot("03-report-a-problem-closed-for-good")
            tapTag("send_report")
            rule.waitFor(hasTestTag("closed_for_good_undo"))
            shot("03-closed-for-good-sent")
            rule.tapText(texts.done)
            Thread.sleep(1_000)
            up(); shot("03-lift-card-closed-for-good")
            vm { it.selectedWay.value = null }
            Thread.sleep(1_500)
            shot("03-map-without-the-closed-lift")
            vm { it.closedForGood(lift, ClosedAnswer.UNDO) }
        }
        step("a route's step isn't there") {
            val map = T.c.mapState.value?.first ?: error("no map open")
            val way = map.ways.values.first { it.name?.contains("Rastkogel", ignoreCase = true) == true }
            vm { it.navigateTo(way, app.pistio.core.routing.WayEnd.TOP) }
            rule.waitFor(hasTestTag("route_step"), 30_000)
            shot("03-route-steps")
            rule.onAllNodes(hasTestTag("route_step"), useUnmergedTree = true)[0].performTouchInput { swipeLeft(right * 0.9f, right * 0.5f) }
            shot("03-route-step-swiped")
            tapTag("not_here")
            Thread.sleep(3_000)
            shot("03-route-without-it")
            rule.onAllNodes(hasTestTag("fix_undo"))[0].performScrollTo() // the lift card's "not here" is listed too
            down()
            shot("03-route-without-it-undo")
            vm { it.navigator.stop() }
        }
        // Both are empty pages away from the slopes (t05 and t09 show those); here they have something in them.
        step("improve the map, at the slopes") {
            reopenMore(); rule.tapText(texts.improveTheMap)
            Thread.sleep(2_000)
            check(!rule.has(texts.noSkiAreaHere)) { "no ski area on the page" }
            shot("03-improve-the-map"); down(); shot("03-improve-the-map-below")
            T.device.pressBack()
        }
        step("meet up, at the slopes") {
            vm { it.tab.value = Tab.FRIENDS }
            rule.tapText(app.pistio.core.social.GroupChat.meetUp(T.c.speech()))
            Thread.sleep(3_000)
            shot("03-meet-up"); down(); shot("03-meet-up-below")
        }
    }

    @Test fun t04_recordingDay() {
        start(mayrhofen)
        step("recording") {
            rule.waitFor(hasTestTag("start_panel"), 120_000)
            rule.tapText(texts.start)
            rule.waitFor(hasTestTag("recording_panel"))
            // A made-up morning, kept in the Logbook like a real one (the demo switch's own day isn't).
            val map = T.c.mapState.value?.first ?: error("no map open")
            T.inst.runOnMainSync {
                T.c.tracker.loadDemo(app.pistio.core.activity.DemoDay.track(map, mayrhofen, app.pistio.core.Time.now()), isDemo = false)
            }
            Thread.sleep(4_000)
            shot("04-recording")
            microphone()
        }
        step("report") {
            rule.tapText(texts.report)
            rule.waitFor(hasTestTag("report_destination"))
            shot("04-live-report"); down(); shot("04-live-report-below")
            T.keepMocking(mayrhofen, 120)
            rule.onNode(hasTestTag("something_missing")).performScrollTo()
            tapTag("something_missing")
            rule.waitFor(hasTestTag("place_RESTAURANT"))
            Thread.sleep(3_000) // where they stand
            shot("04-add-a-place")
            tapTag("place_TOILETS"); shot("04-add-a-place-toilets")
            tapTag("place_RESTAURANT"); tapTag("place_wc_SLOPE_LEVEL")
            rule.onNode(hasTestTag("place_name")).performTextInput("Rifugio Panoramico al Sole")
            T.device.pressBack() // the keyboard
            shot("04-add-a-place-filled-in")
            rule.onNode(hasTestTag("place_send")).performScrollTo()
            tapTag("place_send")
            rule.waitFor(hasTestTag("place_added"))
            rule.onNode(hasTestTag("something_missing")).performScrollTo()
            shot("04-add-a-place-added")
            // Right there again: the map has it now.
            tapTag("something_missing"); tapTag("place_BAR")
            rule.waitFor(hasTestTag("place_known"))
            shot("04-add-a-place-already-there")
            T.device.pressBack()
            Thread.sleep(1_000)
            T.device.pressBack()
            Thread.sleep(1_000)
            // Its own card: Undo is there too.
            val mine = T.c.contributions.all.value.firstNotNullOfOrNull { c -> T.c.mapState.value?.first?.pointsOfInterest?.firstOrNull { it.id.endsWith(c.id) } } ?: error("it isn't on the map")
            vm { it.selectedPoi.value = mine }
            rule.waitFor(hasTestTag("fix_undo"))
            shot("04-a-place-of-mine")
            tapTag("fix_undo")
            Thread.sleep(1_000)
            check(T.c.mapState.value?.first?.pointsOfInterest?.none { it.id == mine.id } == true) { "Undo didn't take it back" }
            vm { it.selectedPoi.value = null }
        }
        step("finish") {
            // The drawer opens at a peek, without Finish. The report sheet must be gone first: it covers the handle.
            if (rule.exists(hasTestTag("report_destination"))) { T.device.pressBack(); Thread.sleep(1_500) }
            if (!rule.has(texts.finishSkiDay)) { tapTag("drawer_handle"); shot("04-recording-half-way") }
            rule.tapText(texts.finishSkiDay)
            rule.waitText(texts.finishYourSkiDay)
            shot("04-finish-question")
            rule.tapText(texts.finish)
        }
        step("finished day") {
            rule.waitFor(hasTestTag("best_run"), 60_000)
            shot("04-logbook-day")
            rule.onNode(hasTestTag("share_day")).performScrollTo()
            tapTag("share_day")
            // Every style has its turn before one comes back.
            for (i in 1..5) {
                rule.waitFor(hasTestTag("share_day_send") and isEnabled(), 30_000)
                shot("04-share-day-picture-$i")
                val share = rule.onNode(hasTestTag("share_day_send")).fetchSemanticsNode()
                assertTrue("Share runs off the screen", share.positionOnScreen.y + share.size.height <= T.device.displayHeight)
                if (i < 5) tapTag("share_day_another")
            }
            tapTag("share_day_send"); shareSheetStays("04-share-day")
            tapTag("share_day_close")
            repeat(3) { down(); shot("04-logbook-day-${it + 1}") }
            T.device.pressBack()
            Thread.sleep(1_500)
            T.device.waitForIdle()
            shot("04-logbook")
        }
    }

    /** A day that started by itself: Undo in the drawer, closed and half way up, and its question. */
    @Test fun t04b_dayStartedByItself() {
        PresenceManager.forceUndo = true
        start(mayrhofen)
        step("started by itself") {
            rule.waitFor(hasTestTag("start_panel"), 120_000)
            rule.tapText(texts.start)
            rule.waitFor(hasTestTag("started_by_itself"))
            shot("04-started-by-itself")
            val map = T.c.mapState.value?.first ?: error("no map open")
            T.inst.runOnMainSync { T.c.tracker.loadDemo(app.pistio.core.activity.DemoDay.track(map, mayrhofen, app.pistio.core.Time.now()), isDemo = false) }
            Thread.sleep(4_000)
            shot("04-started-by-itself-runs"); tapTag("drawer_handle"); shot("04-started-by-itself-next")
        }
        step("undo") {
            tapTag("undo_auto_start")
            rule.waitText(texts.dropThisRecording)
            shot("04-undo-question")
            rule.tapText(texts.dropIt)
            rule.waitFor(hasTestTag("start_panel"), 20_000)
        }
    }

    @Test fun t04c_dayStartedByItselfLargestText() {
        T.shell("settings put system font_scale 2.0")
        PresenceManager.forceUndo = true
        start(mayrhofen)
        step("started by itself, largest text") {
            rule.waitFor(hasTestTag("start_panel"), 120_000)
            T.inst.runOnMainSync { T.c.tracker.startRecording() }
            rule.waitFor(hasTestTag("started_by_itself"))
            shot("04-started-by-itself-largest-text")
            tapTag("undo_auto_start")
            rule.waitText(texts.dropThisRecording)
            shot("04-undo-question-largest-text")
            rule.tapText(texts.dropIt)
        }
    }

    /** The shake screen at the largest text: it scrolls, and its way out stays. */
    @Test fun t05b_shakeLargestText() {
        T.shell("settings put system font_scale 2.0")
        start(T.AWAY, "demogroup")
        step("shake at the largest text") {
            friends()
            rule.tapText(texts.addAFriend, substring = true)
            rule.tapText(texts.yesShakePhones)
            // The friends list behind it may cut a message's preview; the shake screen itself scrolls.
            shot("05-shake-largest-text", rowsMayCut = true); down(); shot("05-shake-largest-text-below", rowsMayCut = true)
            tapTag("shake_close")
            rule.waitGone(hasTestTag("shake_close"))
        }
    }

    /** Opened from "Add your first friend", which leaves the page once there is one: the shake screen stays to say so. */
    @Test fun t05c_firstFriendWhileShaking() {
        start(T.AWAY, "friendnudge")
        step("first friend while shaking") {
            vm { it.tab.value = Tab.FRIENDS }
            rule.tapText(texts.shake)
            rule.waitFor(hasTestTag("shake_close"), 10_000)
            T.shell("setprop debug.pistio.friendnudge 0") // from here the card goes by the friends there are
            vm { it.social.debugGroup(it.userId, "Tester") }
            Thread.sleep(2_000)
            rule.waitForIdle()
            check(rule.exists(hasTestTag("shake_close"))) { "the shake screen went away with the card" }
            tapTag("shake_close")
            rule.waitFor(hasTestTag("group_row"), 10_000) // the friend really was there
        }
    }

    @Test fun t05_friends() {
        start(T.AWAY, "demogroup")
        step("friends") { friends(); shot("05-friends", rowsMayCut = true); down(); shot("05-friends-below", rowsMayCut = true); down(); shot("05-friends-end", rowsMayCut = true); up(); up() }
        step("add a friend") {
            rule.tapText(texts.addAFriend, substring = true)
            rule.waitText(texts.noFindThemOnPistio)
            shot("05-add-a-friend")
            rule.tapText(texts.noFindThemOnPistio)
            shot("05-find-a-friend")
            T.device.pressBack()
        }
        step("send a link") {
            rule.tapText(texts.addAFriend, substring = true)
            rule.tapText(texts.noSendALink)
            shareSheetStays("05-share-friend-link")
        }
        step("shake") {
            rule.tapText(texts.addAFriend, substring = true)
            rule.tapText(texts.yesShakePhones)
            shot("05-shake")
            rule.tapText(texts.tapInsteadOfShaking)
            rule.waitText(texts.shakeAgain) // not signed in to the server: "No connection", laid out like "Nobody found"
            shot("05-shake-again")
            tapTag("shake_close")
            rule.waitGone(hasTestTag("shake_close"))
        }
        step("new group") { rule.tapText(texts.aNewGroup); shot("05-new-group"); T.device.pressBack(); closeKeyboard() }
        step("friend card") {
            tapTag("friend_row")
            shot("05-friend-card"); down(); shot("05-friend-card-below")
            tapTag("remove_friend")
            shot("05-remove-friend-question")
            rule.tapText(app.pistio.core.social.FriendCard.cancel(T.c.speech()))
            tapTag("report_or_block")
            shot("05-report-or-block")
            closeCard()
        }
        step("meet up") {
            friends()
            rule.tapText(app.pistio.core.social.GroupChat.meetUp(T.c.speech()))
            shot("05-meet-up"); down(); shot("05-meet-up-below")
            T.device.pressBack()
        }
        step("group chat") {
            friends()
            tapTag("group_row")
            rule.waitFor(hasTestTag("conversation"))
            shot("05-group-chat")
            tapTag("group_members")
            shot("05-group-members"); down(); shot("05-group-members-below")
        }
    }

    @Test fun t06_friendsWithLongNames() {
        start(T.AWAY, "demogroup", "longnames", name = "Alexandru-Constantin Popescu-Ionescu")
        step("friends, long names") { friends(); shot("06-friends-long-names", rowsMayCut = true) }
        step("chat, long names") { tapTag("group_row"); rule.waitFor(hasTestTag("conversation")); shot("06-group-chat-long-names") }
    }

    @Test fun t07_noFriendsAndRequests() {
        start(T.AWAY, "friendnudge", "fakerequests")
        step("empty friends") { vm { it.tab.value = Tab.FRIENDS }; Thread.sleep(2_000); shot("07-friends-empty"); down(); shot("07-friends-empty-below") }
    }

    @Test fun t08_logbookEmpty() {
        start(T.AWAY)
        step("empty logbook") { vm { it.tab.value = Tab.LOGBOOK }; rule.waitFor(hasTestTag("logbook_empty")); shot("08-logbook-empty") }
    }

    @Test fun t09_moreAndSettings() {
        start(T.AWAY)
        samplePace()
        step("more") {
            vm { it.tab.value = Tab.MORE }
            shot("09-more")
            repeat(5) { down(); shot("09-more-${it + 1}") }
        }
        step("notifications") { reopenMore(); rule.tapText(texts.notifications); shot("09-notifications"); down(); shot("09-notifications-below") }
        step("location accuracy off") {
            PresenceManager.forceAccuracyOff = true
            T.grantLocation(background = true)
            reopenMore(); rule.tapText(texts.notifications)
            rule.waitFor(hasTestTag("accuracy_on"))
            shot("09-notifications-accuracy-off")
        }
        step("improve the map") { reopenMore(); rule.tapText(texts.improveTheMap); shot("09-improve-the-map"); down(); shot("09-improve-the-map-below") }
        step("report a problem") { reopenMore(); rule.tapText(texts.reportAProblem); shot("09-report-a-problem"); T.device.pressBack() }
        step("better voice") { reopenMore(); rule.tapText(texts.getABetterVoice); shot("09-better-voice") }
        step("delete account") { reopenMore(); rule.tapText(texts.deleteAccount); shot("09-delete-question"); rule.tapText(texts.cancel) }
        step("skied off the map") {
            T.inst.runOnMainSync { T.c.newSlopes.demo() }
            rule.waitFor(hasTestTag("new_slopes_ok")); shot("09-skied-off-the-map"); rule.tapText(texts.newSlopesDont)
        }
        step("what the team can see") {
            vm { it.demoStaffAccess.value = true }
            rule.waitFor(hasTestTag("staff_access_ok")); shot("09-what-the-team-can-see"); rule.tapText("OK")
        }
    }

    /** Both share buttons of the Founding Skier card, with an earned badge. */
    @Test fun t09b_foundingSkierShare() {
        start(T.AWAY, "demobadge")
        step("share badge") { reopenMore(); rule.tapText(texts.shareMyBadge); shareSheetStays("09-share-badge") }
        step("invite friends") { reopenMore(); rule.waitText(texts.inviteFriends); rule.onNode(hasText(texts.inviteFriends)).performScrollTo(); shot("09-founding-skier"); rule.tapText(texts.inviteFriends); shareSheetStays("09-share-invite") }
    }

    @Test fun t10_offline() {
        start(mayrhofen, "offline")
        step("offline") {
            rule.waitFor(hasTestTag("start_panel"), 120_000)
            app.pistio.android.data.Connectivity.pretendOffline(true)
            rule.waitFor(hasTestTag("offlineBadge"), 10_000)
            shot("10-ski-offline"); vm { it.tab.value = Tab.FRIENDS }; shot("10-friends-offline")
        }
    }

    @Test fun t11_largestText() {
        T.shell("settings put system font_scale 2.0")
        start(mayrhofen, "demogroup")
        T.inst.runOnMainSync { T.c.events.showForTest("list") }
        step("largest text") {
            rule.waitFor(hasTestTag("start_panel"), 120_000)
            for (tab in Tab.entries) {
                vm { it.tab.value = tab }
                Thread.sleep(2_000)
                shot("11-${tab.name.lowercase()}-largest-text", rowsMayCut = tab == Tab.FRIENDS)
                if (tab == Tab.SKI) { microphone(); rule.waitText(texts.report) }
            }
            vm { it.showEvent("demo-week") }
            Thread.sleep(1_000)
            shot("11-event-largest-text"); down(); shot("11-event-largest-text-below")
        }
        step("lift card at the largest text") {
            val lift = T.c.mapState.value?.first?.ways?.values?.firstOrNull { it.isLift && it.name == "Ahornbahn" } ?: error("no lift")
            vm { it.tab.value = Tab.SKI; it.selectedWay.value = lift }
            rule.waitFor(hasTestTag("lift_hours"), 15_000)
            shot("11-lift-card-largest-text")
            repeat(6) { n -> down(); shot("11-lift-card-largest-text-${n + 1}") }
            rule.tapText(texts.reportAProblem)
            rule.waitFor(hasTestTag("closed_for_good_choice"))
            shot("11-report-a-problem-largest-text")
            tapTag("closed_for_good_choice")
            shot("11-report-a-problem-closed-for-good-largest-text")
            tapTag("send_report")
            rule.waitFor(hasTestTag("closed_for_good_undo"))
            shot("11-closed-for-good-sent-largest-text")
            rule.onAllNodes(hasTestTag("closed_for_good_undo"), useUnmergedTree = true).onLast().performClickSafe() // the card under it has one too
            rule.waitFor(hasTestTag("closed_for_good_choice"))
            T.device.pressBack()
        }
        step("toilets nearby at the largest text") {
            vm { it.selectedWay.value = null; it.tab.value = Tab.SKI; it.findNearby(app.pistio.core.routing.Need.TOILETS) }
            Thread.sleep(1_500)
            shot("11-toilets-nearby-largest-text"); down(); shot("11-toilets-nearby-largest-text-below")
            T.keepMocking(mayrhofen, 60)
            rule.onNode(hasTestTag("something_missing")).performScrollTo()
            shot("11-toilets-nearby-largest-text-end")
            tapTag("something_missing")
            rule.waitFor(hasTestTag("place_spot"))
            Thread.sleep(3_000)
            shot("11-add-a-place-largest-text")
            repeat(3) { down(); shot("11-add-a-place-largest-text-${it + 1}") }
            T.device.pressBack()
            vm { it.navigator.closeNearby() }
        }
        step("resort page at the largest text") {
            val area = app.pistio.android.data.SkiAreas.catalog(T.ctx).areas.first { it.id == "ska-249b71bbd0" }
            vm { it.selectedWay.value = null; it.resortPage.value = area }
            rule.waitFor(hasTestTag("resort_hours"), 15_000)
            shot("11-resort-page-largest-text"); down(); shot("11-resort-page-below-largest-text")
            vm { it.resortPage.value = null }
        }
        step("ski areas, largest text") {
            vm { it.showExplore.value = true }
            exploreList()
            shot("11-explore-resorts-largest-text")
            vm { it.showExplore.value = false }
        }
        step("settings, largest text") {
            samplePace()
            vm { it.tab.value = Tab.MORE }
            repeat(12) { down(); shot("11-settings-largest-text-${it + 1}") }
        }
    }

    @Test fun t14_events() {
        start(T.AWAY, "demogroup")
        T.inst.runOnMainSync { T.c.events.showForTest("list") }
        step("events") {
            friends() // the made-up group comes with the Friends tab
            vm { it.tab.value = Tab.EVENTS }
            rule.waitFor(hasTestTag("next_event"))
            shot("14-events"); down(); shot("14-events-below"); down(); shot("14-events-end"); up(); up(); up()
        }
        step("country") {
            rule.tapText(if (rule.has(texts.anotherCountry)) texts.anotherCountry else texts.chooseCountry)
            rule.waitFor(hasTestTag("country_search"))
            shot("14-country-picker")
            T.device.pressBack()
        }
        step("event") {
            vm { it.showEvent("demo-race") }
            rule.waitFor(hasTestTag("im_going"))
            shot("14-event"); down(); shot("14-event-below"); up(); up()
        }
        step("friends going to an event") {
            tapTag("event_friends")
            rule.waitFor(hasTestTag("friends_going"))
            shot("14-event-friends-going")
            T.device.pressBack()
        }
        step("event I'm going to, with messages") {
            vm { it.showEvent("demo-week") }
            rule.waitFor(hasTestTag("event_messages"))
            shot("14-event-going"); down(); shot("14-event-going-below")
            tapTag("message_more"); rule.waitText(texts.reportMessage); shot("14-event-message-menu"); T.device.pressBack()
            vm { it.showEvent("demo-race") }
        }
        step("event sent to a group") {
            rule.tapText(texts.sendToAGroup)
            shot("14-event-sent")
            friends()
            tapTag("group_row")
            rule.waitFor(hasTestTag("event_message"))
            shot("14-group-chat-with-event")
            tapTag("event_message")
            rule.waitFor(hasTestTag("im_going"))
        }
        step("events, nothing and not loaded") {
            for (scene in listOf("none", "loading", "failed")) {
                T.inst.runOnMainSync { T.c.events.showForTest(scene) }
                vm { it.showEvent(null) }
                shot("14-events-$scene")
            }
        }
    }

    @Test fun t15_firstQuestions() {
        start(T.AWAY)
        step("first questions") {
            T.inst.runOnMainSync { T.c.settings.update { it.copy(askedLevel = false) } }
            rule.waitFor(hasTestTag("where_do_you_live"))
            shot("15-first-questions")
            rule.onNode(hasTestTag("sport_snowboard")).performClickSafe(); rule.waitForIdle(); shot("15-first-questions-snowboard")
            rule.onNode(hasTestTag("sport_ski")).performClickSafe(); rule.waitForIdle(); shot("15-first-questions-skis"); down(); shot("15-first-questions-below")
            rule.onNode(hasTestTag("slope_colours")).performClickSafe()
            // Drawn first: a swipe on the page as it was before it grew goes nowhere.
            rule.waitForIdle(); down(); down(); rule.waitForIdle()
            rule.onNode(hasText(texts.skip)).assertIsDisplayed() // a finger gets to the end
            shot("15-first-questions-colours")
        }
    }

    /** Dotted: the slopes and lifts that are closed today, and nothing else. A route's lifts and walks are whole lines. */
    @Test fun t16_closedToday() {
        start(mayrhofen, "closed")
        step("closed today") { rule.waitFor(hasTestTag("start_panel"), 120_000)
            Thread.sleep(4_000)
            // Penken, with slopes of every colour, below the search bar and above the Start panel.
            T.panMap(scenario, Coordinate(47.1650, 11.8050), 14.5)
            Thread.sleep(6_000)
            shot("16-ski-closed-today")
        }
        step("route") {
            val map = T.c.mapState.value?.first ?: error("no map open")
            val way = map.ways.values.firstOrNull { it.name?.contains("Rastkogel", ignoreCase = true) == true } ?: map.ways.values.first { !it.isLift }
            vm { it.navigateTo(way, app.pistio.core.routing.WayEnd.TOP) }
            Thread.sleep(5_000)
            shot("16-ski-route")
            T.device.pressBack() // the steps' sheet, off the route
            Thread.sleep(3_000)
            shot("16-ski-route-map")
        }
    }

    /** Every colour ruled out, so no way there complies: the question, and the steps after a yes. */
    @Test fun t17_goThereAnyway() {
        start(mayrhofen)
        val no = app.pistio.core.routing.SlopeChoice.AVOID
        val before = T.c.settings.current.routePrefs
        try {
            T.inst.runOnMainSync { T.c.settings.update { it.copy(routePrefs = app.pistio.core.routing.RoutePreferences(no, no, no, no)) } }
            step("go there anyway") {
                rule.waitFor(hasTestTag("start_panel"), 120_000)
                Thread.sleep(4_000)
                val map = T.c.mapState.value?.first ?: error("no map open")
                val way = map.ways.values.first { it.name?.contains("Rastkogel", ignoreCase = true) == true }
                vm { it.navigateTo(way, app.pistio.core.routing.WayEnd.TOP) }
                rule.waitFor(hasTestTag("go_anyway"), 15_000)
                shot("17-go-there-anyway")
                tapTag("go_anyway")
                Thread.sleep(3_000)
                shot("17-go-there-anyway-route")
            }
        } finally { T.inst.runOnMainSync { T.c.settings.update { it.copy(routePrefs = before) } } }
    }

    /** A friend's meet-up (the card, guided there, who's coming) and mine, from the plan to everyone on their way. */
    @Test fun t20_meetUp() {
        // It's always late morning here: after the lifts close the group has nowhere to meet, and the stop failed every evening.
        val zone = java.util.TimeZone.getDefault()
        val ahead = 11 - java.time.LocalTime.now(java.time.ZoneOffset.UTC).hour
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(java.time.ZoneOffset.ofHours(ahead)))
        try { meetUpStop() } finally { java.util.TimeZone.setDefault(zone) }
    }

    private fun meetUpStop() {
        // On red 49, a few hundred metres from each friend: everyone has a few slopes and lifts to the meeting point, not a walk through the woods.
        val slope = Coordinate(47.1653765, 11.8045527)
        start(slope, "demogroup")
        step("a friend's meet-up") {
            rule.waitFor(hasTestTag("start_panel"), 120_000)
            // Friends meet up during a ski day: theirs is running, with a morning behind it.
            rule.tapText(texts.start)
            rule.waitFor(hasTestTag("recording_panel"))
            val map = T.c.mapState.value?.first ?: error("no map open")
            T.inst.runOnMainSync { T.c.tracker.loadDemo(app.pistio.core.activity.DemoDay.track(map, slope, app.pistio.core.Time.now()), isDemo = false) }
            friends() // fills the demo group's chat
            vm { it.tab.value = Tab.SKI }
            Thread.sleep(4_000)
            T.inst.runOnMainSync { T.c.meetUps.demoOffer() }
            rule.waitFor(hasTestTag("meet_up_offer"), 10_000)
            shot("20-meet-up-offer")
            // The same in the group's chat, one tap from being guided there.
            friends()
            tapTag("group_row")
            rule.waitFor(hasTestTag("meet_up_in_chat"), 5_000)
            shot("20-meet-up-chat")
            vm { it.groupChat.value = null; it.tab.value = Tab.SKI }
            rule.waitFor(hasTestTag("meet_up_offer"), 10_000)
            rule.tapText(texts.takeMeThere)
            rule.waitFor(hasTestTag("meet_up_menu"), 15_000)
            check(!rule.exists(hasTestTag("meet_up_offer"))) { "the card stayed after the answer" }
            Thread.sleep(3_000)
            shot("20-meet-up-guided")
            vm { it.navigator.stop() }
            Thread.sleep(2_000)
            shot("20-meet-up-not-guided")
            tapTag("meet_up_menu")
            rule.tapText(texts.cantMakeIt)
            rule.waitUntil(5_000) { T.c.meetUps.view.value.active == null }
        }
        step("my meet-up") {
            vm { it.tab.value = Tab.FRIENDS }
            rule.tapText(app.pistio.core.social.GroupChat.meetUp(T.c.speech()))
            Thread.sleep(2_000)
            rule.tapText(texts.planMeetUp)
            rule.waitFor(hasTestTag("meet_up_option"), 15_000)
            rule.onAllNodes(hasTestTag("meet_up_option"), useUnmergedTree = true)[0].performScrollTo()
            tapTag("meet_up_option")
            Thread.sleep(3_000)
            shot("20-meet-up-plan")
            rule.tapText(texts.guideEveryoneThere)
            rule.waitFor(hasTestTag("meet_up_menu"), 15_000)
            Thread.sleep(3_000)
            shot("20-meet-up-mine")
            vm { it.tab.value = Tab.FRIENDS }
            Thread.sleep(1_000)
            if (!rule.has(texts.suggestADifferentMeetingPoint)) rule.tapText(app.pistio.core.social.GroupChat.meetUp(T.c.speech()))
            Thread.sleep(3_000)
            shot("20-meet-up-who"); down(); shot("20-meet-up-who-below")
            rule.tapText(texts.endMeetUp)
            Thread.sleep(1_000)
            shot("20-meet-up-end")
            T.device.pressBack()
        }
    }

    /** Settings > Your pace with a season behind it. */
    private fun samplePace() = T.inst.runOnMainSync { T.c.setPace(app.pistio.core.routing.PaceBook.sample()) }

    @Test fun t12_myMessages() {
        start(T.AWAY, "demogroup", "demomine")
        myMessages("")
    }

    @Test fun t13_myMessagesLargestText() {
        T.shell("settings put system font_scale 2.0")
        start(T.AWAY, "demogroup", "demomine")
        myMessages("-largest-text")
    }

    /** The checkmarks: a friend's chat and a group's, both ending with messages of mine (sent, delivered, read, waiting). */
    private fun myMessages(suffix: String) {
        val n = if (suffix.isEmpty()) "12" else "13"
        step("my messages, friend$suffix") {
            friends()
            tapTag("friend_row") // Ana, the first by name
            rule.waitFor(hasTestTag("conversation"))
            shot("$n-my-messages-friend$suffix"); down(); shot("$n-my-messages-friend-below$suffix")
            closeCard()
        }
        step("my messages, group$suffix") {
            friends()
            tapTag("group_row")
            rule.waitFor(hasTestTag("conversation"))
            shot("$n-my-messages-group$suffix"); up(); shot("$n-my-messages-group-above$suffix")
        }
    }

    /** The webcams on a resort's page, a camera's page, and a page that doesn't open. */
    @Test fun t14_webcams() {
        start(T.AWAY)
        val area = app.pistio.android.data.SkiAreas.catalog(T.ctx).areas.first { it.name.contains("Mayrhofen", ignoreCase = true) }
        val pages = listOf("Clăbucet, Predeal" to "https://webcamromania.ro/webcam-partii-de-schi/webcam-partia-clabucet/",
            "Carosello 3000" to "https://webcam.invalid/")
        val cams = pages.map { (name, url) -> Webcam(name, name, area.box.center.latitude, area.box.center.longitude, pageUrl = url) }
        vm { T.c.weather.showForTest(it.conditionsQuery(area), ResortConditions(webcams = cams)); it.resortPage.value = area }
        step("webcams") { rule.waitText(cams[0].name); down(); shot("14-webcams") }
        step("webcam page") {
            rule.tapText(cams[0].name)
            // A real page that never stops drawing: looking for texts with the rule would wait for it to stop, and fail.
            letRun(1_000)
            T.shot("14-webcam-loading")
            letRun(12_000)
            T.shot("14-webcam-page")
            check(T.device.hasObject(By.text("webcamromania.ro"))) { "the page didn't open" }
            T.device.pressBack()
            letRun(1_500)
            rule.waitGone(hasText("webcamromania.ro")) // a tap while the page closes is lost
        }
        step("webcam offline") { rule.tapText(cams[1].name); rule.waitText(texts.checkYourInternetAndTry); shot("14-webcam-offline"); T.device.pressBack() }
    }

    /** What the resort says is open: the map, a lift's and a slope's card, and the resort's page with its list. */
    @Test fun t18_liveStatus() = liveStatus("")
    @Test fun t18b_liveStatusLargestText() { T.shell("settings put system font_scale 2.0"); liveStatus("-largest-text") }

    private fun liveStatus(name: String) {
        start(mayrhofen)
        step("live status$name") {
            rule.waitFor(hasTestTag("start_panel"), 120_000)
            val map = T.c.mapState.value?.first ?: error("no map open")
            val now = app.pistio.core.Time.now()
            T.inst.runOnMainSync { T.c.boards.show(app.pistio.core.live.LiveBoardCache(map.id, app.pistio.core.PistioCore.demoBoard(map, now), now)) }
            Thread.sleep(3_000)
            shot("18-ski-live-status$name")
            val board = T.c.boards.of(map.id) ?: error("no status")
            for ((slug, lift) in listOf("lift" to true, "slope" to false)) {
                val way = map.catalog.first { it.isLift == lift && board.card(it, now, T.c.speech()) != null }
                vm { it.selectedWay.value = way }
                rule.waitFor(hasTestTag("board_line"), 15_000)
                if (name.isNotEmpty()) rule.onNode(hasTestTag("board_line")).performScrollTo()
                shot("18-$slug-card-live-status$name")
            }
            vm { it.selectedWay.value = null; it.resortPage.value = T.c.resorts.info.value }
            rule.waitFor(hasTestTag("board_list"), 15_000)
            shot("18-resort-page-live-status$name")
            rule.onNode(hasTestTag("board_list")).performScrollTo()
            tapTag("board_list"); shot("18-resort-page-live-status-list$name"); down(); shot("18-resort-page-live-status-below$name")
            // Everything on the page leads somewhere: the hours to every lift's, a count to its part of the list, a line to its card on the map.
            rule.onNode(hasTestTag("resort_hours")).performScrollTo()
            tapTag("resort_hours"); shot("18-resort-page-every-lifts-hours$name"); tapTag("resort_hours")
            rule.onNode(hasTestTag("slope_count")).performScrollTo()
            tapTag("slope_count"); shot("18-resort-page-slopes-from-count$name")
            rule.onAllNodes(hasTestTag("way_line"))[0].performScrollTo()
            tapTag("way_line")
            rule.waitFor(hasTestTag("board_line"), 15_000)
            vm { check(it.resortPage.value == null) { "the page is still there" } }
            shot("18-card-from-resort-page$name")
        }
    }

    /** From home, on the page of a resort whose map isn't open: a tapped line opens that map, then the lift's card on it. */
    @Test fun t18c_resortPageFromAfar() {
        start(T.AWAY)
        rule.waitFor(hasTestTag("away_card"), 30_000)
        val area = app.pistio.android.data.SkiAreas.catalog(T.ctx).areas.first { it.name.contains("Mayrhofen", ignoreCase = true) }
        vm { it.visit(area) }
        rule.waitUntil(120_000) { T.c.mapState.value?.first?.id == area.id }
        val map = T.c.mapState.value!!.first
        val now = app.pistio.core.Time.now()
        T.inst.runOnMainSync {
            T.c.boards.show(app.pistio.core.live.LiveBoardCache(map.id, app.pistio.core.PistioCore.demoBoard(map, now), now))
            T.c.autoResort.endExplore()
        }
        rule.waitFor(hasTestTag("away_card"), 30_000)
        check(T.c.mapState.value?.first?.id != area.id) { "the map is still open" }
        step("resort page from afar") {
            vm { it.resortPage.value = area }
            rule.waitFor(hasTestTag("lift_count"), 15_000)
            rule.onNode(hasTestTag("lift_count")).performScrollTo()
            tapTag("lift_count")
            rule.waitFor(hasTestTag("way_line"), 10_000)
            rule.onAllNodes(hasTestTag("way_line"))[0].performScrollTo()
            tapTag("way_line")
            rule.waitFor(hasTestTag("board_line"), 60_000)
            check(T.c.mapState.value?.first?.id == area.id) { "another map" }
            vm { check(it.resortPage.value == null) { "the page is still there" } }
            shot("18-card-from-afar")
        }
    }

    /** A route previewed from home (issue 227): a closed lift's card, the question, the pin, too far, the route and its steps. */
    @Test fun t19_routePreview() = routePreview("")
    @Test fun t19b_routePreviewLargestText() { T.shell("settings put system font_scale 2.0"); routePreview("-largest-text") }

    private fun routePreview(name: String) {
        start(T.AWAY)
        rule.waitFor(hasTestTag("away_card"), 30_000)
        val area = app.pistio.android.data.SkiAreas.catalog(T.ctx).areas.first { it.name.contains("Mayrhofen", ignoreCase = true) }
        vm { it.visit(area) }
        rule.waitUntil(120_000) { T.c.mapState.value?.first?.id == area.id }
        val map = T.c.mapState.value!!.first
        val now = app.pistio.core.Time.now()
        T.inst.runOnMainSync { T.c.boards.show(app.pistio.core.live.LiveBoardCache(map.id, app.pistio.core.PistioCore.demoBoard(map, now), now)) }
        Thread.sleep(6_000)
        val lifts = map.ways.values.filter { it.isLift && it.isNamed }
        val closed = lifts.first { it.name.orEmpty().contains("Knorren") }
        val near = lifts.first { it.name.orEmpty().contains("Horbergbahn") }.geometry.first()
        val state = { T.c.previews.state.value }

        step("preview question$name") {
            vm { it.selectedWay.value = closed }
            rule.waitFor(hasTestTag("take_me_top"), 15_000)
            rule.onAllNodes(hasTestTag("take_me_top"), useUnmergedTree = true)[0].performScrollTo()
            shot("19-card-from-afar$name")
            tapTag("take_me_top")
            rule.waitFor(hasTestTag("preview_ask"), 10_000)
            check(state()!!.ignoreClosed) { "closures aren't ignored by default" }
            shot("19-preview-question$name")
            // The X: back to the card; asked again from there.
            tapTag("preview_close")
            rule.waitFor(hasTestTag("take_me_top"), 10_000)
            check(state() == null) { "the X left the preview open" }
            tapTag("take_me_top")
        }
        step("preview pick$name") {
            tapTag("preview_choose")
            rule.waitFor(hasTestTag("preview_pin"), 10_000)
            Thread.sleep(2_000)
            shot("19-preview-pick$name")
            // The X: back to the card here too.
            tapTag("preview_close")
            rule.waitFor(hasTestTag("take_me_top"), 10_000)
            check(state() == null) { "the X left the preview open" }
            tapTag("take_me_top")
            rule.waitFor(hasTestTag("preview_ask"), 10_000)
            tapTag("preview_choose")
            rule.waitFor(hasTestTag("preview_pin"), 10_000)
            Thread.sleep(1_000)
            tapTag("preview_arrows")
            underPin(Coordinate(near.latitude - 0.12, near.longitude - 0.12))
            rule.waitUntil(15_000) { state()?.spot == app.pistio.core.routing.PreviewSpot.TOO_FAR }
            shot("19-preview-too-far$name")
            underPin(near)
            rule.waitUntil(15_000) { state()?.spot == app.pistio.core.routing.PreviewSpot.READY }
            check(state()!!.proposal!!.at.distanceTo(near) < 300) { "the start isn't where the pin is" }
            shot("19-preview-start$name")
        }
        step("preview route$name") {
            tapTag("preview_directions")
            rule.waitFor(hasTestTag("preview_time"), 30_000)
            val p = state()!!
            check(p.usedClosed > 0 && T.c.navigator.active.value == null) { "a route over a closed lift, and nothing guiding: ${p.usedClosed}" }
            Thread.sleep(2_000)
            shot("19-preview-route$name")
            tapTag("preview_show_steps")
            shot("19-preview-steps$name")
            // Reading on leaves the map where it was; the handle, pulled up, gives the steps the room.
            val sheet = rule.onNode(hasTestTag("preview_steps"))
            val top = { sheet.fetchSemanticsNode().positionInWindow.y }
            val before = top()
            sheet.performTouchInput { swipeUp() }
            rule.waitForIdle()
            check(kotlin.math.abs(top() - before) < 3f) { "scrolling the steps moved the sheet: $before -> ${top()}" }
            shot("19-preview-steps-scrolled$name")
            tapTag("preview_steps_close")
            rule.waitGone(hasTestTag("preview_steps"))
            // Without the closed lift: the same two ends, and what to do about it.
            tapTag("preview_ignore_closed")
            rule.waitUntil(30_000) { state()?.let { !it.ignoreClosed && !it.working } == true }
            check(state()!!.start == p.start && state()!!.destination == p.destination) { "an end changed" }
            shot("19-preview-closures-count$name")
            tapTag("preview_close")
            rule.waitFor(hasTestTag("exploring_bar"), 10_000)
        }
    }

    /** The map moved so that [c] is under the start pin. */
    private fun underPin(c: Coordinate) {
        val tip = rule.onNode(hasTestTag("preview_pin")).fetchSemanticsNode().boundsInRoot.bottom
        T.panMap(scenario, c, 15.0, tip)
    }

    /** Town names on the map of a big ski area: all of it on screen, closer, and one village (where they're gone). */
    @Test fun t16_townNamesOnTheMap() {
        start(T.AWAY)
        rule.waitFor(hasTestTag("away_card"), 30_000)
        val areas = app.pistio.android.data.SkiAreas.catalog(T.ctx).areas
        for ((id, slug) in listOf("ska-68b126bc31" to "les-3-vallees", "ska-b66cd0bd82" to "val-thorens")) step("towns $slug") {
            val area = areas.first { it.id == id }
            vm { it.visit(area) }
            rule.waitUntil(120_000) { T.c.mapState.value?.first?.id == id }
            Thread.sleep(12_000)
            shot("16-towns-$slug")
            for (zoom in listOf(11.0, 12.0, 13.0, 14.0)) {
                T.panMap(scenario, area.box.center, zoom)
                Thread.sleep(4_000)
                shot("16-towns-$slug-zoom-${zoom.toInt()}")
            }
        }
    }

    private fun start(at: Coordinate, vararg switches: String, name: String = "Tester") {
        switches.forEach { used += it; T.shell("setprop debug.pistio.$it 1") }
        T.ready(name = name, at = at)
        T.inst.runOnMainSync { T.c.settings.update { it.copy(language = lang) } }
        scenario = T.launch()
        T.at(at)
    }

    /** Lets the app run without asking the rule anything: in a plain sleep the rule's clock stands still and nothing opens or closes. */
    private fun letRun(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { rule.mainClock.advanceTimeBy(100); Thread.sleep(100) }
    }

    /** A stop on the tour that fails is reported, and the tour goes on. */
    private fun step(what: String, go: () -> Unit) {
        try { go() } catch (e: Throwable) {
            problems.addError(AssertionError("$what: ${e.message?.lineSequence()?.firstOrNull()}", e))
            runCatching { T.shot("missing-${what.replace(' ', '-')}") }
        }
    }

    /** Voice is on the map at a resort, before and during a day (build 43 nearly shipped without it). */
    private fun microphone() = rule.waitFor(hasTestTag("voice_button"), 5_000)

    /** Explore's list. On the test phone the first one sometimes never settles (the real app shows it within 2 s): a search does. */
    private fun exploreList() {
        rule.waitFor(hasTestTag("explore_search"))
        if (runCatching { rule.waitFor(hasTestTag("explore_row"), 5_000) }.isSuccess) return
        rule.onNode(hasTestTag("explore_search")).performTextInput("Sinaia")
        rule.waitFor(hasTestTag("explore_row"), 20_000)
    }

    private fun vm(change: (AppViewModel) -> Unit) = scenario.onActivity { change(ViewModelProvider(it)[AppViewModel::class.java]) }

    /** The Friends tab, once the demo group has been set again after the launch sync. */
    private fun friends() {
        vm { it.groupChat.value = null; it.tab.value = Tab.FRIENDS }
        rule.waitFor(hasTestTag("group_row"), 20_000)
        Thread.sleep(7_000)
    }

    /** Back until the friend's card is gone: past its question, its keyboard, and the half-open sheet. */
    private fun closeCard() = repeat(4) {
        if (rule.exists(hasTestTag("report_or_block"))) { T.device.pressBack(); Thread.sleep(1_500) }
    }

    private fun reopenMore() {
        vm { it.tab.value = Tab.SKI }
        rule.waitForIdle()
        vm { it.tab.value = Tab.MORE }
        rule.waitText(texts.settingsCommunity)
    }

    private fun tapTag(tag: String) {
        rule.waitFor(hasTestTag(tag))
        rule.onAllNodes(hasTestTag(tag), useUnmergedTree = true)[0].performClickSafe()
    }

    private fun swipe(from: Double, to: Double) {
        val d = T.device
        d.swipe(d.displayWidth / 2, (d.displayHeight * from).toInt(), d.displayWidth / 2, (d.displayHeight * to).toInt(), 40)
        d.waitForIdle()
    }

    /** The slopes at Ahornbahn's top, each on one row under its own name (rows once kept the name of their old place). */
    private fun eachSlopeOnce() = listOf("Ahorn Nord", "Filzen").forEach { name ->
        val rows = rule.onAllNodes(hasText(name, substring = true) and hasAnyAncestor(hasTestTag("spot_rows")), useUnmergedTree = true).fetchSemanticsNodes().size
        check(rows == 1) { "“$name” is on $rows rows at the top" }
    }

    private fun down() = swipe(0.75, 0.25)
    private fun up() = swipe(0.3, 0.8)

    /** The phone's own share sheet opens and is still there a few seconds later. */
    private fun shareSheetStays(name: String) {
        Thread.sleep(4_000)
        T.shot(name)
        val front = T.device.currentPackageName
        T.device.pressBack()
        Thread.sleep(1_000)
        check(front != T.PKG) { "the share sheet closed by itself" }
    }

    private fun closeKeyboard() {
        if (T.shell("dumpsys input_method").contains("mInputShown=true")) T.device.pressBack()
    }

    /** [rowsMayCut]: the Friends list cuts a long message on purpose. */
    private fun shot(name: String, rowsMayCut: Boolean = false) {
        rule.waitForIdle()
        Thread.sleep(1_000) // sheets slide in
        T.shot(name)
        runCatching {
            if (!rowsMayCut) rule.cutTexts().forEach { problems.addError(AssertionError("$name: cut off: “$it”")) }
            unevenButtons().forEach { problems.addError(AssertionError("$name: $it")) }
        }.onFailure { problems.addError(it) }
    }

    /** Side by side, words in both, one taller than the other: a label wrapped. */
    private fun unevenButtons(): List<String> {
        val dp = T.ctx.resources.displayMetrics.density
        val buttons = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).fetchSemanticsNodes()
            .mapNotNull { n -> n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }?.let { Triple(it, n.boundsInRoot, n.root) } }
            .filter { (_, b) -> b.width >= 80 * dp && b.height >= 36 * dp }
        return buttons.flatMapIndexed { i, (a, x, window) ->
            buttons.drop(i + 1).filter { (_, y, other) ->
                val gap = maxOf(x.left, y.left) - minOf(x.right, y.right)
                val level = abs(x.center.y - y.center.y) < 12 * dp || abs(x.top - y.top) < 2 * dp
                window === other && level && gap >= 0 && gap <= 24 * dp && abs(x.height - y.height) > 8 * dp
            }.map { (b, y) -> "“$a” and “$b” have different heights (${(x.height / dp).toInt()} and ${(y.height / dp).toInt()} dp)" }
        }
    }
}
