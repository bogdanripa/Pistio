package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.social.ChatKey
import app.pistio.core.social.Friend
import app.pistio.core.social.GroupChat
import app.pistio.core.social.GroupMember
import app.pistio.core.social.QuickCode
import app.pistio.core.social.QuickInbox
import app.pistio.core.social.QuickMeNow
import app.pistio.core.social.QuickMessage
import app.pistio.core.social.QuickMessages
import app.pistio.core.social.SkiGroup
import app.pistio.core.social.SocialGraph
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GroupChatTest {
    private val en = Speech(Lang.EN, null)
    private val ro = Speech(Lang.RO, null)
    private val me = "me"
    private val now = 1_800_000_000.0

    private fun said(id: String, from: String, at: Double, group: String? = "g1", text: String = id, created: Double? = at) =
        QuickMessage(id, from, if (group == null) (if (from == me) "ioana" else me) else "", "text", at = at, state = QuickMessage.SENT, text = text,
            groupId = group, createdAt = created)

    private fun box(vararg m: QuickMessage, from: Double = now - 1000) = QuickInbox().apply {
        merge("""{"messages":[],"reads":{},"unreadFrom":$from}""", setOf("ioana"), setOf("g1", "g2"), me, now)
        m.forEach { received(it) }
    }

    @Test
    fun unreadPerChatAndReadingClearsOne() {
        val b = box(said("a", "ioana", now - 50), said("b", "andrei", now - 40), said("mine", me, now - 30), said("c", "ioana", now - 20, group = null))
        assertEquals(mapOf("g:g1" to 2, "u:ioana" to 1), b.unread(me))
        assertEquals("a", b.firstUnread("g:g1", me))
        assertEquals(now - 40, b.read("g:g1", me))
        assertNull(b.read("g:g1", me), "nothing new: nothing to tell the server")
        assertEquals(mapOf("u:ioana" to 1), b.unread(me))
        assertEquals(listOf("a", "b", "mine"), b.groupThread("g1").map { it.id })
        assertEquals(listOf("c"), b.thread("ioana", me).map { it.id }, "a group's messages stay out of the friend's card")
        // Written before I looked, but it reached the server after: still new.
        b.received(said("late", "andrei", now - 600, created = now - 10))
        assertEquals(1, b.unread(me)["g:g1"])
    }

    @Test
    fun nothingIsUnreadBeforeTheFirstSyncOrFromBeforeIt() {
        val fresh = QuickInbox().apply { received(said("a", "ioana", now)) }
        assertTrue(fresh.unread(me).isEmpty())
        assertTrue(box(said("old", "ioana", now - 2000)).unread(me).isEmpty())
    }

    @Test
    fun aForgottenGroupStartsOver() {
        val b = box(said("a", "ioana", now - 50), said("c", "ioana", now - 20, group = null))
        b.read("g:g1", me)
        b.add(said("mine", me, now - 10))
        b.forgetGroup("g1")
        assertTrue(b.groupThread("g1").isEmpty())
        assertEquals(1, b.thread("ioana", me).size, "the one-to-one chat stays")
        b.received(said("a", "ioana", now - 50))
        assertEquals(1, b.unread(me)["g:g1"], "unread again: what I'd read went too")
    }

    @Test
    fun syncBringsGroupMessagesAndWhatIReadElsewhere() {
        val b = box(said("a", "ioana", now - 50))
        val raw = """{"friends":[],"messages":[],"texts":[],"groupMessages":[
            {"id":"a","fromId":"ioana","groupId":"g1","code":"text","text":"a","at":${now - 50},"createdAt":${now - 50}},
            {"id":"b","fromId":"andrei","groupId":"g1","code":"yes","at":${now - 5},"createdAt":${now - 5}}],
            "reads":{"g:g1":${now - 50}},"unreadFrom":${now - 1000}}"""
        b.merge(raw, setOf("ioana"), setOf("g1"), me, now)
        assertEquals(mapOf("g:g1" to 1), b.unread(me))
        assertEquals("b", b.firstUnread("g:g1", me))
        // An older server answer never makes something unread again.
        b.read("g:g1", me)
        b.merge(raw, setOf("ioana"), setOf("g1"), me, now)
        assertTrue(b.unread(me).isEmpty())
        // Out of the group: its messages go.
        b.merge("""{"messages":[]}""", setOf("ioana"), emptySet(), me, now)
        assertTrue(b.groupThread("g1").isEmpty())
    }

    @Test
    fun savedWithReadsAndOldFilesStillLoad() {
        val b = box(said("a", "ioana", now - 50), said("b", "ioana", now - 40, group = "g2"))
        b.read("g:g1", me)
        val again = QuickInbox().apply { load(b.encode()) }
        assertEquals(mapOf("g:g2" to 1), again.unread(me))
        val old = QuickInbox().apply { load("""[{"id":"x1","fromId":"ioana","toId":"me","code":"eta","at":5.0,"state":"sent"}]""") }
        assertEquals(listOf("x1"), old.thread("ioana", me).map { it.id })
        old.load("[]")
        assertTrue(old.all.isEmpty())
    }

    @Test
    fun blockingTakesTheirGroupMessagesToo() {
        val b = box(said("a", "ioana", now - 50), said("b", "andrei", now - 40), said("c", "ioana", now - 30, group = null))
        b.forget("ioana", me)
        assertEquals(listOf("b"), b.all.map { it.id })
    }

    @Test
    fun namesOnceAndPhotoByTheLast() {
        val l = GroupChat.lines(listOf(said("1", "radu", 1.0), said("2", "andrei", 2.0), said("3", "andrei", 3.0), said("4", "andrei", 4.0), said("5", me, 5.0)), me, "3", 2, listOf(GroupMember("radu", "Radu Stan")), en)
        assertEquals(listOf("Radu", "Left the group"), l.take(2).map { it.name })
        assertEquals(listOf(true, true, true, false, false), l.map { it.showName })
        assertEquals(listOf(true, true, false, true, false), l.map { it.showPhoto })
        assertEquals(listOf(null, null, 2, null, null), l.map { it.freshAbove })
        assertEquals("2 new", GroupChat.freshLine(2, en))
        assertTrue(GroupChat.lines(listOf(said("1", "radu", 1.0)), me, null, 0, emptyList(), en).none { it.freshAbove != null })
    }

    @Test
    fun pushAndBodies() {
        val data = mapOf("kind" to "group_message", "id" to "abcdefgh", "fromId" to "ioana", "groupId" to "g1", "code" to "text", "text" to "Hi", "at" to "5.5",
            "createdAt" to "1800000000.123456")
        val m = QuickMessages.fromPush(data)!!
        assertEquals("g:g1", m.chat(me))
        assertEquals(1800000000.123456, m.createdAt)
        assertNull(QuickMessages.fromPush(data - "groupId"))
        val body = QuickMessages.body(m)
        assertTrue("\"groupId\":\"g1\"" in body && "toId" !in body, body)
        assertEquals("""{"chat":"g:g1","at":12.5}""", ChatKey.readBody("g:g1", 12.5))
        assertTrue("toId" in QuickMessages.body(said("a", me, 1.0, group = null)))
    }

    @Test
    fun wordsForSeveralPeople() {
        val m = QuickMessage("a", me, "", "wait_for_me", "Fortini", "lift_bottom", at = 1.0, groupId = "g1")
        assertEquals("Așteptați-mă la baza Fortini", QuickMessages.text(m, ro))
        assertEquals("Wait for me at the bottom of Fortini", QuickMessages.text(m, en))
        assertEquals("Așteaptă-mă la baza Fortini", QuickMessages.text(m.copy(groupId = null, toId = "ioana"), ro))
        assertEquals("Radu: Hi", GroupChat.preview(said("a", "radu", 1.0, text = "Hi"), me, "Radu Stan", en))
        assertEquals("Tu: Hi", GroupChat.preview(said("a", me, 1.0, text = "Hi"), me, "Bogdan", ro))
    }

    @Test
    fun repliesFirstThenWhatEveryoneWantsToKnow() {
        val nowhere = QuickMeNow(null, null, null, null, false, null, null)
        val ask = QuickMessage("a", "ioana", "", "lunch", "Baita Rosa", "hut", at = now - 60, groupId = "g1")
        // 1_800_000_000 is 08:00 UTC: no lunch or après prompts.
        val s = QuickMessages.suggestGroup(null, nowhere, listOf(ask), me, now, TimeZone.UTC, en)
        assertEquals(listOf("Yes", "Not now", "Wait for me", "On my way"), s.map { it.label })
        assertEquals(listOf(true, true, false, false), s.map { it.isReply })
        val mine = QuickMessage("b", me, "", "wait_for_me", at = now - 30, groupId = "g1")
        assertEquals(listOf("Vin spre voi", "Unde sunteți?", "Ne vedem?"),
            QuickMessages.suggestGroup(null, nowhere, listOf(ask, mine), me, now, TimeZone.UTC, ro).map { it.label })
        assertFalse(QuickMessages.suggestGroup(null, nowhere, emptyList(), me, now, TimeZone.UTC, en).any { it.code == QuickCode.LUNCH })
    }

    @Test
    fun modeDecidesWhosePlaceISee() {
        val g = SkiGroup("g1", "Dolomites crew", me, listOf(me, "ioana", "andrei", "elena"), 0.0,
            members = listOf(GroupMember(me, "Me"), GroupMember("elena", "Elena"), GroupMember("ioana", "Ioana"), GroupMember("andrei", "Andrei")))
        val graph = SocialGraph(friends = listOf(Friend("ioana", "Ioana", 0.0), Friend("elena", "Elena", 0.0)), groups = listOf(g))
        val ioana = GroupChat.Seen("ioana", here = true, paused = false, place = "Red 77")
        val andrei = GroupChat.Seen("andrei", here = true, paused = false, place = "Spinale")
        val group = GroupChat.people(g, listOf(ioana, andrei), graph, g, true, me, en)
        assertEquals(listOf("Ioana" to "Red 77", "Andrei" to "Spinale", "Elena" to "Not here"), group.map { it.member.name to it.place })
        assertEquals("3 of 4 here now", GroupChat.hereLine(group, g, g, true, en))
        val friends = GroupChat.people(g, listOf(ioana), graph, null, true, me, en)
        assertEquals(listOf("Ioana" to "Red 77", "Elena" to "Not here", "Andrei" to null), friends.map { it.member.name to it.place })
        assertEquals("1 friend here now", GroupChat.hereLine(friends, g, null, true, en))
        val home = GroupChat.people(g, emptyList(), graph, g, false, me, en)
        assertTrue(home.all { it.place == null })
        assertEquals("4 members", GroupChat.hereLine(home, g, g, false, en))
        assertEquals(GroupChat.Seen("a", false, false, "12 min ago"), GroupChat.seen("a", "Red 77", ActivityKind.SKIING, now - 720, true, false, now, en))
        assertEquals("On a lift", GroupChat.seen("a", null, ActivityKind.LIFT, now, false, false, now, en).place)
        assertEquals(listOf("1", "99", "99+"), listOf(1, 99, 100).map { GroupChat.badge(it) })
    }
}
