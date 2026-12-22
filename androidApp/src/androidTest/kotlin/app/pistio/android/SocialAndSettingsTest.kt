package app.pistio.android

import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.pistio.android.data.AppUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Friends (invite, QR), groups, quick messages, settings switches and the update banner. */
@RunWith(AndroidJUnit4::class)
class SocialAndSettingsTest {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val failShot = FailShot()

    @Test fun friends_addFriend_qrCode() {
        T.ready()
        T.launch()
        T.at(T.AWAY)
        rule.tapText("Friends")
        rule.waitText("Add a friend")
        T.shot("friends")
        rule.tapText("Add a friend", substring = true)
        // "Is your friend next to you?" (first time), then "Shake together" with the QR code and a link as ways out.
        rule.waitUntil(20_000) { rule.has("Is your friend next to you?") || rule.has("Shake together") }
        if (rule.has("Is your friend next to you?")) { T.shot("add-friend-ask"); rule.tapText("Yes, shake phones") }
        rule.waitText("Shake together")
        T.shot("shake-together")
        rule.tapText("Show a QR code", substring = true)
        rule.waitText("Scan with the camera")
        T.shot("invite-qr")
        rule.tapText("Done")
        rule.waitGone(hasText("Scan with the camera"))
    }

    @Test fun friends_sendLink_opensShareSheet() {
        T.ready()
        T.launch()
        T.at(T.AWAY)
        rule.tapText("Friends")
        rule.tapText("Add a friend", substring = true)
        rule.tapText("No, send a link")
        // Android's share sheet, with the invite text.
        assertTrue("share sheet", T.systemShows(".*(Invite with|Share|Copy).*", 10_000))
        T.shot("invite-share")
        T.device.pressBack()
        rule.waitText("Add a friend")
    }

    @Test fun groups_create() {
        T.ready()
        T.launch()
        T.at(T.AWAY)
        rule.tapText("Friends")
        rule.tapText("New group")
        rule.waitText("Friends in it")
        rule.onNode(hasSetTextAction()).performTextInput("Sinaia crew")
        rule.tapText("Create")
        // Straight into its chat.
        rule.waitText("SINAIA CREW")
        T.shot("group")
        rule.waitUntil(10_000) { T.c.social.graph.value.groups.any { it.name == "Sinaia crew" } }
    }

    @Test fun quickMessage_toDemoFriend() {
        T.ready(at = T.POIANA)
        val s = T.launch()
        T.at(T.POIANA)
        rule.waitFor(hasTestTag("start_panel"), 120_000)
        // Guests (the developer account) get demo friends at the ski area.
        rule.waitUntil(30_000) { T.c.friends.friends.value.any { it.id == "demo-1" } }
        s.onActivity { ViewModelProvider(it)[AppViewModel::class.java].openFriendSheet.value = "demo-1" }
        rule.waitText("QUICK MESSAGE")
        rule.waitFor(hasTestTag("write_your_own"))
        T.shot("friend-sheet")
        // Once the sheet has settled (a tap while it slides up can be lost).
        Thread.sleep(1_500)
        rule.onAllNodes(hasTestTag("quick_suggestion"), useUnmergedTree = true).onFirst().performClick()
        rule.waitUntil(10_000) { T.c.messages.thread("demo-1").isNotEmpty() }
        rule.waitGone(hasText("QUICK MESSAGE"), 10_000)
        T.shot("quick-message-sent")
        // "Write your own": the rules once, then the box; the words land in the conversation as written.
        rule.onNode(hasTestTag("write_your_own")).performClick()
        rule.onNode(hasTestTag("agree_rules")).performClick()
        rule.waitFor(hasTestTag("message_box"))
        rule.onNode(hasTestTag("message_box")).performTextInput("Got us a table by the window")
        T.shot("typed-message")
        rule.onNode(hasTestTag("send_message")).performClick()
        rule.waitUntil(10_000) { T.c.messages.thread("demo-1").last().text == "Got us a table by the window" }
        rule.waitFor(hasContentDescription("Got us a table by the window", substring = true))
        // They wrote something: it can be reported. Blocking closes the card and forgets the conversation.
        s.onActivity {
            T.c.messages.received(mapOf("kind" to "friend_message", "id" to "typed-by-mihai", "fromId" to "demo-1", "toId" to T.c.userId,
                "code" to "text", "text" to "On my way", "at" to "${System.currentTimeMillis() / 1000.0}"))
        }
        rule.onNode(hasTestTag("report_or_block")).performScrollTo().performClick()
        rule.onNode(hasTestTag("report_messages")).performClick()
        rule.waitFor(hasText("Reported", substring = true))
        T.shot("report-or-block")
        rule.onNode(hasTestTag("block_person")).performClick()
        rule.waitGone(hasTestTag("report_or_block"), 10_000)
        rule.waitUntil(5_000) { T.c.messages.thread("demo-1").isEmpty() && T.c.social.blocked.value.any { it.id == "demo-1" } }
    }

    /** The demo group (3 unseen messages): red numbers, the chat, a reply, the members page, and the numbers gone after. */
    @Test fun groupChat_unreadReplyAndMembers() {
        T.shell("setprop debug.pistio.demogroup 1")
        try {
            T.ready(at = T.POIANA)
            T.launch()
            T.at(T.POIANA)
            rule.tapText("Friends")
            rule.waitFor(hasTestTag("group_row"), 20_000)
            Thread.sleep(7_000) // the demo group is set again after the launch sync
            val chat = app.pistio.core.social.ChatKey.group("demo-group")
            assertEquals(3, T.c.messages.unread()[chat])
            rule.waitFor(hasContentDescription("3 unread messages"))
            T.shot("friends-unread")
            rule.onAllNodes(hasTestTag("group_row")).onFirst().performClick()
            rule.waitText("3 new")
            rule.waitText("MADONNA CREW")
            T.shot("group-chat")
            // Seen, so nothing is unread; the line stays while the chat is open.
            rule.waitUntil(5_000) { T.c.messages.unread()[chat] == null }
            rule.waitText("3 new")
            rule.onAllNodes(hasTestTag("quick_suggestion"), useUnmergedTree = true).onFirst().performClick()
            rule.waitUntil(10_000) { T.c.messages.groupThread("demo-group").last().fromId == T.c.userId }
            // A new one while I'm looking: shown, and not counted.
            T.inst.runOnMainSync {
                T.c.messages.received(mapOf("kind" to "group_message", "id" to "typed-by-george", "fromId" to "demo-george", "groupId" to "demo-group",
                    "code" to "text", "text" to "See you there", "at" to "${System.currentTimeMillis() / 1000.0}"))
            }
            rule.waitFor(hasContentDescription("See you there", substring = true))
            rule.waitUntil(5_000) { T.c.messages.unread()[chat] == null }
            T.shot("group-chat-reply")
            // Someone who isn't a friend: their card has "Add friend".
            rule.onNode(hasTestTag("group_members")).performClick()
            rule.waitText("4 MEMBERS")
            T.shot("group-members")
            rule.waitFor(hasTestTag("member_add"))
            T.device.pressBack()
            rule.waitText("MADONNA CREW")
            rule.onNode(hasTestTag("back")).performClick()
            rule.waitFor(hasTestTag("group_row"))
            rule.waitGone(hasTestTag("unread"))
        } finally { T.shell("setprop debug.pistio.demogroup 0") }
    }

    @Test fun settings_switches() {
        T.ready()
        T.launch()
        T.at(T.AWAY)
        rule.tapText("More")
        rule.waitText("Settings & community")
        val share = rule.onNode(hasTestTag("toggle:Share my live location with friends"), useUnmergedTree = true)
        share.performScrollTo()
        val before = T.c.settings.current.shareLiveLocation
        share.performClick()
        rule.waitUntil(5_000) { T.c.settings.current.shareLiveLocation != before }
        share.performClick()
        rule.waitUntil(5_000) { T.c.settings.current.shareLiveLocation == before }
        T.shot("settings")
    }

    @Test fun settings_autoStartDay_switch_andDisclosureDecline() {
        T.ready()
        T.launch()
        T.at(T.AWAY)
        rule.tapText("More")
        rule.tapText("Notifications")
        rule.waitText("Start my ski day automatically")
        val sw = rule.onNode(hasTestTag("toggle:auto_start"), useUnmergedTree = true)
        assertTrue(T.c.settings.current.autoStartDay)
        sw.assertIsOn()
        sw.performClick()
        rule.waitUntil(5_000) { !T.c.settings.current.autoStartDay }
        sw.assertIsOff()
        // On again without "Allow all the time": the disclosure (Android 10+); No thanks keeps the switch on.
        sw.performClick()
        rule.waitUntil(5_000) { T.c.settings.current.autoStartDay }
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            rule.waitText("Pistio collects location data", 10_000)
            T.shot("disclosure-settings")
            rule.tapText("No thanks")
            rule.waitGone(hasText("Pistio collects location data", substring = true))
            rule.waitText("Needs location \"Allow all the time\"")
        }
        T.shot("notifications-settings")
    }

    @Test fun updateBanner_showsAndDismisses() {
        T.ready()
        T.launch()
        T.at(T.AWAY)
        rule.waitText("EXPLORE RESORTS")
        T.inst.runOnMainSync { T.c.update.showForTest(AppUpdate.Available("1.0.3", 99, "https://pistioapp.com/pistio.apk")) }
        rule.waitText("Pistio 1.0.3 (99) is out")
        T.shot("update-banner")
        rule.onNode(hasContentDescription("Not now")).performClick()
        rule.waitGone(hasText("is out", substring = true))
        assertEquals(null, T.c.update.available.value)
    }

    /** A switch in a row with [m] (the label, or the label in a column beside it). */
    private fun hasParentWith(m: androidx.compose.ui.test.SemanticsMatcher) = androidx.compose.ui.test.hasParent(
        androidx.compose.ui.test.hasAnyChild(m) or androidx.compose.ui.test.hasAnyChild(androidx.compose.ui.test.hasAnyChild(m)))
}
