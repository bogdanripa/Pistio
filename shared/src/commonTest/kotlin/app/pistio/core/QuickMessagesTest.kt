package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import app.pistio.core.social.ChatKey
import app.pistio.core.social.HeadingTo
import app.pistio.core.social.QuickCode
import app.pistio.core.social.QuickFriendNow
import app.pistio.core.social.QuickInbox
import app.pistio.core.social.QuickMeNow
import app.pistio.core.social.QuickMessage
import app.pistio.core.social.QuickMessages
import app.pistio.core.social.QuickPlaceKind
import app.pistio.core.social.Receipt
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One-tap messages on the sample resort (see RoutingTest): Fortini chairlift, Cabana at its top, Ursul drag lift. */
class QuickMessagesTest {
    private val map = SampleResort.map()
    private val zone = TimeZone.of("Europe/Rome")
    private val en = Speech(Lang.EN, null)
    private val ro = Speech(Lang.RO, null)
    private val me = "me"
    private val sergiu = "sergiu"

    /** 19 Dec 2026 at [h]:[m] in the Alps. */
    private fun at(h: Int, m: Int = 0) = LocalDateTime(2026, 12, 19, h, m).toInstant(zone).toEpochMilliseconds() / 1000.0

    private val onRed53 = Coordinate(45.005, 25.002)
    private val cabana = Coordinate(45.0101, 25.0001)

    private fun friend(
        pos: Coordinate? = onRed53, activity: ActivityKind? = ActivityKind.SKIING, fresh: Boolean = true,
        still: Double? = null, heading: HeadingTo? = null,
    ) = QuickFriendNow(pos, activity, fresh, still, heading)

    private fun meNow(
        pos: Coordinate? = SampleResort.bottom, activity: ActivityKind? = ActivityKind.SKIING, still: Double? = null,
        route: app.pistio.core.routing.Route? = null, toFriend: Boolean = false, eta: Double? = null, heading: HeadingTo? = null,
    ) = QuickMeNow(pos, activity, still, route, toFriend, eta, heading)

    private fun suggest(
        f: QuickFriendNow = friend(), m: QuickMeNow = meNow(), now: Double = at(10), thread: List<QuickMessage> = emptyList(),
        sp: Speech = en, withMap: Boolean = true,
    ) = QuickMessages.suggest(if (withMap) map else null, m, f, thread, me, now, zone, sp)

    private fun msg(id: String, from: String, code: QuickCode, at: Double, place: String? = null) =
        QuickMessage(id, from, if (from == me) sergiu else me, code.wire, place = place, at = at, state = QuickMessage.SENT)

    @Test
    fun stoppedOnASlopeForTwoMinutesAsksIfTheyAreOk() {
        val s = suggest(friend(activity = ActivityKind.STOPPED, still = 150.0))
        assertEquals(QuickCode.YOU_OK, s.first().code)
        assertEquals("You OK? 🙂", s.first().label)
        assertEquals("Ești OK? 🙂", suggest(friend(activity = ActivityKind.STOPPED, still = 150.0), sp = ro).first().label)
        // A minute isn't long enough; nor is a stop we can't see (old position).
        assertTrue(suggest(friend(activity = ActivityKind.STOPPED, still = 60.0)).none { it.code == QuickCode.YOU_OK })
        assertTrue(suggest(friend(activity = ActivityKind.STOPPED, still = 600.0, fresh = false)).none { it.code == QuickCode.YOU_OK })
    }

    @Test
    fun stoppedAtAHutAtLunchTimeIsLunchNotATrouble() {
        val s = suggest(friend(pos = cabana, activity = ActivityKind.STOPPED, still = 900.0), now = at(12, 10))
        assertTrue(s.none { it.code == QuickCode.YOU_OK })
        val lunch = s.first { it.code == QuickCode.LUNCH }
        assertEquals("Lunch at Cabana?", lunch.label)
        assertEquals(QuickPlaceKind.HUT, lunch.spot?.kind)
        assertEquals("Mâncăm la Cabana?", suggest(friend(pos = cabana, activity = ActivityKind.STOPPED, still = 900.0), now = at(12, 10), sp = ro)
            .first { it.code == QuickCode.LUNCH }.label)
        // Later on, away from a hut: "Had lunch?"; before lunch time, nothing about lunch.
        assertTrue(suggest(now = at(13, 15)).any { it.code == QuickCode.HAD_LUNCH })
        assertTrue(suggest(now = at(10)).none { it.code == QuickCode.LUNCH || it.code == QuickCode.HAD_LUNCH })
        assertTrue(suggest(now = at(15)).none { it.code == QuickCode.LUNCH || it.code == QuickCode.HAD_LUNCH })
    }

    @Test
    fun onALiftMeetAtTheTopOrWhichLift() {
        val onFortini = Coordinate(45.006, 25.0)
        val s = suggest(friend(pos = onFortini, activity = ActivityKind.LIFT))
        val meet = s.first { it.code == QuickCode.MEET_AT }
        assertEquals("Meet at the top of Fortini?", meet.label)
        assertEquals(QuickPlaceKind.LIFT_TOP, meet.spot?.kind)
        assertEquals(45.010, meet.spot!!.lat, 1e-6)
        // Without the map we don't know which lift: ask.
        assertTrue(suggest(friend(pos = onFortini, activity = ActivityKind.LIFT), withMap = false).any { it.code == QuickCode.WHICH_LIFT })
    }

    @Test
    fun headingSomewhereAsksEta() {
        val h = HeadingTo("Cabana", cabana.latitude, cabana.longitude, etaAt = at(10) + 420)
        assertTrue(suggest(friend(heading = h)).any { it.code == QuickCode.ETA && it.label == "ETA?" })
        assertTrue(suggest(friend()).none { it.code == QuickCode.ETA })
    }

    @Test
    fun navigatingToThemSaysOnMyWayWithMyEta() {
        val s = suggest(m = meNow(toFriend = true, eta = 370.0))
        val omw = s.first { it.code == QuickCode.ON_MY_WAY }
        assertEquals("On my way · ~6 min", omw.label)
        assertEquals(6, omw.etaMin)
        assertEquals("Vin spre tine · ~6 min", suggest(m = meNow(toFriend = true, eta = 370.0), sp = ro).first { it.code == QuickCode.ON_MY_WAY }.label)
    }

    @Test
    fun friendAtTheBottomOfTheLiftIAmHeadingToWaitForMe() {
        val router = Router(map)
        val route = assertNotNull(router.route(SampleResort.top, map.nearestNode(SampleResort.bottom)!!, SkierProfile.BEGINNER, RoutingConditions(at(10))))
        assertEquals("Blue 12 → Drag lift Ursul → Blue 14", route.summary)
        val s = suggest(friend(pos = SampleResort.ursulBottom, activity = ActivityKind.STOPPED, still = 30.0), m = meNow(pos = SampleResort.top, route = route))
        val w = s.first()
        assertEquals(QuickCode.WAIT_FOR_ME, w.code)
        assertEquals("Wait for me at the bottom of Ursul", w.label)
        assertEquals(QuickPlaceKind.LIFT_BOTTOM, w.spot?.kind)
        val f = QuickMessages.facts(map, meNow(pos = SampleResort.top, route = route), friend(pos = SampleResort.ursulBottom), at(10), zone)
        assertTrue(f.friendAheadOnMyRoute)
        assertEquals("Ursul", f.friendAtMyNextLift?.name)
        // No route: skiing down from the top while they've stopped at the bottom.
        val down = suggest(friend(pos = SampleResort.bottom, activity = ActivityKind.STOPPED, still = 60.0), m = meNow(pos = SampleResort.top))
        assertEquals("Wait for me at the bottom of Fortini", down.first { it.code == QuickCode.WAIT_FOR_ME }.label)
        assertTrue(suggest(friend(pos = SampleResort.bottom, activity = ActivityKind.SKIING), m = meNow(pos = SampleResort.top)).none { it.code == QuickCode.WAIT_FOR_ME })
        // Somewhere else entirely (on the red, not on my way): no "wait for me".
        assertTrue(suggest(friend(pos = Coordinate(45.005, 24.999)), m = meNow(pos = SampleResort.top, route = route)).none { it.code == QuickCode.WAIT_FOR_ME })
    }

    @Test
    fun stoppedBelowThemIllWaitForYou() {
        // I'm at the bottom of Fortini, stopped; Sergiu is up at the top, still to come down.
        val m = meNow(pos = SampleResort.bottom, activity = ActivityKind.STOPPED, still = 90.0)
        val s = suggest(friend(pos = SampleResort.top), m = m)
        val w = s.first { it.code == QuickCode.ILL_WAIT }
        assertEquals("I'll wait for you at the bottom of Fortini", w.label)
        assertEquals("Te aștept jos la Fortini", suggest(friend(pos = SampleResort.top), m = m, sp = ro).first { it.code == QuickCode.ILL_WAIT }.label)
        // They're below me: nothing to wait for. Still moving: not yet.
        assertTrue(suggest(friend(pos = SampleResort.bottom), m = meNow(pos = SampleResort.top, activity = ActivityKind.STOPPED, still = 90.0)).none { it.code == QuickCode.ILL_WAIT })
        assertTrue(suggest(friend(pos = SampleResort.top), m = meNow(pos = SampleResort.bottom)).none { it.code == QuickCode.ILL_WAIT })
    }

    @Test
    fun lateAfternoonApresAndAlwaysAMeetingPlace() {
        assertTrue(suggest(now = at(16)).any { it.code == QuickCode.APRES && it.label == "Après?" })
        assertTrue(suggest(now = at(11)).none { it.code == QuickCode.APRES })
        val meet = suggest().first { it.code == QuickCode.MEET_AT }
        assertNotNull(meet.spot)
        // Position hidden or old: "Where are you?".
        assertTrue(suggest(friend(fresh = false)).any { it.code == QuickCode.WHERE })
    }

    @Test
    fun atMostFourNoRepeatsNothingISentJustNow() {
        val busy = suggest(friend(activity = ActivityKind.STOPPED, still = 300.0, heading = HeadingTo("Cabana", 45.0, 25.0, etaAt = at(13) + 300)),
            m = meNow(toFriend = true, eta = 300.0), now = at(13))
        assertEquals(4, busy.size)
        assertEquals(busy.size, busy.map { it.code }.toSet().size)
        // I asked "You OK?" 3 minutes ago and they haven't answered: not offered again.
        val asked = listOf(msg("a1", me, QuickCode.YOU_OK, at(10) - 180))
        assertTrue(suggest(friend(activity = ActivityKind.STOPPED, still = 300.0), thread = asked).none { it.code == QuickCode.YOU_OK })
    }

    @Test
    fun repliesToTheirOpenQuestionComeFirst() {
        val q = msg("q1", sergiu, QuickCode.YOU_OK, at(10) - 120)
        val s = suggest(m = meNow(pos = SampleResort.bottom), thread = listOf(q))
        assertEquals(listOf(QuickCode.IM_OK, QuickCode.NEED_HELP, QuickCode.HERE), s.take(3).map { it.code })
        assertTrue(s.take(3).all { it.isReply && it.replyTo == "q1" })
        assertEquals("I'm OK 👍", s[0].label)
        assertEquals("Sunt OK 👍", suggest(thread = listOf(q), sp = ro)[0].label)
        // "Need help" carries where I am.
        val help = s[1].message("h1", me, sergiu, at(10))
        assertEquals(SampleResort.bottom.latitude, help.lat!!, 1e-9)
        assertEquals("q1", help.replyTo)
        assertEquals(QuickMessage.PENDING, help.state)
        // "Here" names the lift I'm standing at.
        assertEquals("I'm at the bottom of Fortini", s[2].label)
        // Answered already, or asked long ago: back to prompts.
        assertTrue(suggest(thread = listOf(q, msg("r1", me, QuickCode.IM_OK, at(10) - 60))).none { it.isReply })
        assertTrue(suggest(thread = listOf(q.copy(at = at(10) - 3600))).none { it.isReply })
    }

    @Test
    fun replyShapes() {
        fun replies(code: QuickCode, m: QuickMeNow = meNow()) =
            suggest(m = m, thread = listOf(msg("q", sergiu, code, at(10) - 60))).filter { it.isReply }.map { it.code }
        assertEquals(listOf(QuickCode.YES, QuickCode.NOT_YET), replies(QuickCode.HAD_LUNCH))
        assertEquals(listOf(QuickCode.OK_WAITING, QuickCode.GO_AHEAD), replies(QuickCode.WAIT_FOR_ME))
        assertEquals(listOf(QuickCode.OK_WAITING, QuickCode.GO_AHEAD), replies(QuickCode.ON_MY_WAY))
        assertEquals(listOf(QuickCode.ON_MY_WAY, QuickCode.GO_AHEAD), replies(QuickCode.ILL_WAIT))
        assertEquals(listOf(QuickCode.ON_MY_WAY, QuickCode.OK), replies(QuickCode.NEED_HELP))
        // "ETA?" while I'm navigating: my ETA to where I'm going.
        val heading = HeadingTo("Cabana", cabana.latitude, cabana.longitude, etaAt = at(10) + 360)
        val eta = suggest(m = meNow(heading = heading), thread = listOf(msg("q", sergiu, QuickCode.ETA, at(10) - 60))).first()
        assertEquals(QuickCode.ETA_MIN, eta.code)
        assertEquals("In ~6 min", eta.label)
        // "Which lift?" on a lift: its name.
        val onLift = suggest(m = meNow(pos = Coordinate(45.006, 25.0), activity = ActivityKind.LIFT),
            thread = listOf(msg("q", sergiu, QuickCode.WHICH_LIFT, at(10) - 60))).first()
        assertEquals("On Fortini", onLift.label)
        assertEquals(listOf(QuickCode.SEE_YOU, QuickCode.NOT_NOW), replies(QuickCode.MEET_AT))
    }

    @Test
    fun everyCodeHasWordsInBothLanguages() {
        for (c in QuickCode.entries) for (sp in listOf(en, ro)) {
            assertTrue(QuickMessages.text(c, null, null, null, sp).isNotBlank(), "${c.wire} ${sp.lang}")
            assertTrue(QuickMessages.text(c, "Fortini", QuickPlaceKind.LIFT_BOTTOM, 5, sp).isNotBlank())
        }
        assertTrue(QuickCode.NEED_HELP.urgent)
        assertFalse(QuickCode.YOU_OK.urgent)
        assertEquals("Wait for me at the top of Fortini", QuickMessages.text(QuickCode.WAIT_FOR_ME, "Fortini", QuickPlaceKind.LIFT_TOP, null, en))
        assertEquals("Sunt pe 53 Lupului", QuickMessages.text(QuickCode.HERE, "53 Lupului", QuickPlaceKind.WAY, null, ro))
        // A hut whose name already starts with "la": not "la La ceaunu' crăpat".
        assertEquals("Așteaptă-mă La ceaunu' crăpat", QuickMessages.text(QuickCode.WAIT_FOR_ME, "La ceaunu' crăpat", QuickPlaceKind.HUT, null, ro))
        assertEquals("Așteaptă-mă la Lacul Bâlea", QuickMessages.text(QuickCode.WAIT_FOR_ME, "Lacul Bâlea", QuickPlaceKind.HUT, null, ro))
        assertEquals("Wait for me At the Top", QuickMessages.text(QuickCode.WAIT_FOR_ME, "At the Top", QuickPlaceKind.HUT, null, en))
    }

    @Test
    fun stillForFromMyTrack() {
        val t = at(10)
        val moving = (0..10).map { TrackPoint(t - 200 + it * 10.0, Coordinate(45.0 + it * 0.001, 25.0)) }
        assertNull(QuickMessages.stillFor(moving, t - 100))
        val stopped = moving + (0..9).map { TrackPoint(t - 90 + it * 10.0, Coordinate(45.02, 25.0)) }
        assertEquals(90.0, assertNotNull(QuickMessages.stillFor(stopped, t)), 0.01)
        assertNull(QuickMessages.stillFor(emptyList(), t))
        // An old track (not recording): unknown.
        assertNull(QuickMessages.stillFor(stopped, t + 3600))
    }

    @Test
    fun wireFormats() {
        val m = QuickMessage("m123456789", me, sergiu, "wait_for_me", "Fortini", QuickPlaceKind.LIFT_BOTTOM, 45.0, 25.0, null, null, 1000.0, QuickMessage.PENDING)
        val body = QuickMessages.body(m)
        assertTrue(body.contains("\"toId\":\"sergiu\"") && body.contains("\"placeKind\":\"lift_bottom\"") && !body.contains("state") && !body.contains("fromId"))
        assertEquals("m123456789", QuickMessages.idOf(body))
        val push = mapOf("kind" to "friend_message", "id" to "abcdefgh1", "fromId" to sergiu, "toId" to me, "code" to "need_help",
            "lat" to "45.1", "lon" to "25.2", "at" to "1000", "name" to "Sergiu", "urgent" to "1")
        val p = assertNotNull(QuickMessages.fromPush(push))
        assertEquals(QuickCode.NEED_HELP, p.quickCode)
        assertEquals(45.1, p.pin!!.latitude)
        assertNull(QuickMessages.fromPush(push + ("code" to "free text")))
        assertNull(QuickMessages.fromPush(push + ("kind" to "friend_day")))
        val server = QuickMessages.decodeServer("""{"friends":[],"messages":[{"id":"abcdefgh2","fromId":"me","toId":"sergiu","code":"eta","at":5,"extra":1}]}""")
        assertEquals(listOf("abcdefgh2"), server.map { it.id })
        assertTrue(QuickMessages.decodeServer("""{"friends":[]}""").isEmpty())
        assertTrue(QuickMessages.newId().length >= 8)
    }

    @Test
    fun typedMessagesGoAsWrittenAndComeBack() {
        assertNull(QuickMessages.typed("  \n ", "id", me, sergiu, 1.0))
        val m = assertNotNull(QuickMessages.typed(" Got us\na  table ☕ ", "m123456789", me, sergiu, 1000.0))
        assertEquals("Got us a table ☕", QuickMessages.text(m, ro))
        assertTrue(m.isPending && m.isTyped)
        assertTrue(QuickMessages.body(m).contains("\"code\":\"text\"") && QuickMessages.body(m).contains("\"text\":\"Got us a table ☕\""))
        assertEquals(140, QuickMessages.limit("a".repeat(200)).length)
        assertEquals(139, QuickMessages.limit("a".repeat(139) + "🙂").length)
        // One-tap messages carry no text at all.
        assertFalse(QuickMessages.body(msg("a", me, QuickCode.ETA, 1.0)).contains("\"text\""))
        val push = mapOf("kind" to "friend_message", "id" to "abcdefgh1", "fromId" to sergiu, "toId" to me, "code" to "text", "text" to "Hi", "at" to "1000")
        assertEquals("Hi", QuickMessages.text(assertNotNull(QuickMessages.fromPush(push)), en))
        assertNull(QuickMessages.fromPush(push - "text"))
        // The server sends typed ones apart; the thread has both, in order.
        val server = QuickMessages.decodeServer("""{"messages":[{"id":"a1","fromId":"me","toId":"sergiu","code":"eta","at":5}],
            "texts":[{"id":"t1","fromId":"sergiu","toId":"me","code":"text","text":"Soon","at":4}]}""")
        val box = QuickInbox().apply { merge(server, setOf(sergiu), me, 10.0) }
        assertEquals(listOf("Soon", "ETA?"), box.thread(sergiu, me).map { QuickMessages.text(it, en) })
        assertEquals(box.all, QuickInbox().apply { load(box.encode()) }.all)
        // Refused words say so; other refusals are just "Not sent".
        box.add(m); box.failed(m.id, 422)
        assertTrue(box.thread(sergiu, me).last().isFailed)
        assertEquals("Not sent. Keep it friendly.", QuickMessages.stateLine(box.thread(sergiu, me).last(), en))
        box.failed(m.id, 403)
        assertEquals("Not sent", QuickMessages.stateLine(box.thread(sergiu, me).last(), en))
        box.forget(sergiu, me)
        assertTrue(box.all.isEmpty())
    }

    @Test
    fun somethingTypedGetsPlainReplies() {
        val typed = QuickMessage("q", sergiu, me, "text", at = at(10) - 60, state = QuickMessage.SENT, text = "Coffee?")
        val s = suggest(thread = listOf(typed))
        assertEquals(listOf(QuickCode.OK, QuickCode.NOT_NOW), s.filter { it.isReply }.map { it.code })
        assertTrue(s.none { it.code == QuickCode.TEXT })
        assertEquals("q", s.first().replyTo)
    }

    @Test
    fun checkmarksOnlyGoUpAndStayAcrossASync() {
        val box = QuickInbox()
        val now = at(10)
        val chat = ChatKey.person(sergiu)
        fun receipt() = box.all.first { it.id == "m1" }.receipt
        box.add(msg("m1", me, QuickCode.ETA, now).copy(state = QuickMessage.PENDING))
        assertNull(receipt())
        assertTrue(box.awaitsReceipt(chat, me, now))
        box.sent("m1")
        assertEquals(Receipt.SENT, receipt())
        assertEquals(1, box.receipts("""{"receipts":{"m1":"delivered","someone-elses":"read"}}"""))
        assertEquals(Receipt.DELIVERED, receipt())
        // The answer to the send came late, and the sync brings the message again: nothing is taken back.
        box.sent("m1")
        box.merge("""{"messages":[{"id":"m1","fromId":"me","toId":"sergiu","code":"eta","at":$now}],"receipts":{}}""", setOf(sergiu), emptySet(), me, now)
        assertEquals(Receipt.DELIVERED, receipt())
        box.merge("""{"messages":[{"id":"m1","fromId":"me","toId":"sergiu","code":"eta","at":$now}],"receipts":{"m1":"read"}}""", setOf(sergiu), emptySet(), me, now)
        assertEquals(Receipt.READ, receipt())
        assertEquals(0, box.receipts("""{"receipts":{"m1":"delivered"}}"""))
        assertEquals(Receipt.READ, QuickInbox().apply { load(box.encode()) }.all.first().receipt)
        assertNull(QuickMessages.stateLine(box.all.first(), en))
        assertFalse(box.awaitsReceipt(chat, me, now))
        // The lost answer: marks come while the phone still thinks it's waiting.
        box.add(msg("m2", me, QuickCode.OK, now).copy(state = QuickMessage.PENDING))
        assertEquals(1, box.receipts("""{"receipts":{"m2":"delivered"}}"""))
        // Not sent, theirs, or older than the server answers for: nothing to ask.
        box.failed("m2")
        assertNull(box.all.first { it.id == "m2" }.receipt)
        box.received(msg("r1", sergiu, QuickCode.OK, now))
        box.add(msg("old", me, QuickCode.OK, now - 4 * 86_400))
        assertFalse(box.awaitsReceipt(chat, me, now))
        assertEquals(0, box.receipts("not json"))
        assertEquals("""{"ids":["m2"]}""", QuickMessages.receivedBody("m2"))
        assertEquals(listOf("Livrat", "Read"), listOf(QuickMessages.receiptWord(Receipt.DELIVERED, ro), QuickMessages.receiptWord(Receipt.READ, en)))
        assertTrue(QuickMessages.RECEIPT_WAITS_S.zipWithNext().all { (a, b) -> b > a })
    }

    @Test
    fun inboxKeepsPendingMergesServerDropsOldAndExFriends() {
        val box = QuickInbox()
        val now = at(10)
        box.add(msg("p1", me, QuickCode.ETA, now - 30).copy(state = QuickMessage.PENDING))
        assertTrue(box.received(msg("r1", sergiu, QuickCode.YOU_OK, now - 60)))
        assertFalse(box.received(msg("r1", sergiu, QuickCode.YOU_OK, now - 60)))
        box.merge(listOf(msg("r1", sergiu, QuickCode.YOU_OK, now - 60), msg("s1", me, QuickCode.IM_OK, now - 50)), setOf(sergiu), me, now)
        assertEquals(listOf("r1", "s1", "p1"), box.thread(sergiu, me).map { it.id })
        assertTrue(box.thread(sergiu, me).last().isPending)
        box.sent("p1")
        assertEquals(QuickMessage.SENT, box.thread(sergiu, me).last().state)
        box.add(msg("p2", me, QuickCode.OK, now).copy(state = QuickMessage.PENDING))
        box.failed("p2")
        assertTrue(box.thread(sergiu, me).last().isFailed)
        assertEquals("Not sent", QuickMessages.stateLine(box.thread(sergiu, me).last(), en))
        // Saved and loaded.
        val copy = QuickInbox().apply { load(box.encode()) }
        assertEquals(box.all, copy.all)
        // Two weeks later, or no longer friends: gone.
        box.add(msg("old", sergiu, QuickCode.OK, now - QuickMessages.KEEP_S - 10))
        box.prune(setOf(sergiu), me, now)
        assertTrue(box.all.none { it.id == "old" })
        box.prune(emptySet(), me, now)
        assertTrue(box.all.isEmpty())
    }
}

class DemoFriendSpotsTest {
    @Test
    fun demoFriendsStandWhereEachMessageMakesSense() {
        val map = SampleResort.map()
        val spots = assertNotNull(app.pistio.core.social.DemoFriendSpots.around(map, SampleResort.top))
        val ana = assertNotNull(spots[0]); val mihai = assertNotNull(spots[1]); val ioana = assertNotNull(spots[2])
        assertEquals(ActivityKind.LIFT, ana.activity)
        assertTrue(ana.way!!.isLift)
        assertEquals(ActivityKind.STOPPED, mihai.activity)
        assertEquals(app.pistio.core.map.WayType.PISTE, mihai.way?.type)
        assertTrue(ioana.position.distanceTo(Coordinate(45.0101, 25.0001)) < 30)
        assertNull(app.pistio.core.social.DemoFriendSpots.around(map, Coordinate(40.0, 10.0)))
        assertNull(app.pistio.core.social.DemoFriendSpots.around(map, null))
    }
}
