package app.pistio.core

import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortMap
import app.pistio.core.net.ServerApi
import app.pistio.core.net.ServerCall
import app.pistio.core.net.UploadQueue
import app.pistio.core.social.MeetUp
import app.pistio.core.social.MeetUpBook
import app.pistio.core.social.MeetUpMemory
import app.pistio.core.social.MeetUpNews.Kind
import app.pistio.core.social.MeetUpPerson
import app.pistio.core.social.MeetUpPhone
import app.pistio.core.social.MeetUpNow
import app.pistio.core.social.MeetUps
import app.pistio.core.social.QuickMessage
import app.pistio.core.social.QuickMessages
import app.pistio.core.social.ShareDestination
import app.pistio.core.social.SharePerson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MeetUpsTest {
    private val t0 = 1_800_000_000.0
    private val ana = SharePerson("google:1", "Ana Pop")
    private val me = SharePerson("google:me", "Me")
    private val graffer = ShareDestination(46.2465, 10.8530, "Rifugio Graffer", "poi")
    private val sp = Speech.EN

    private fun anas(id: String = "m1", status: String = MeetUps.ASKED, ended: Boolean = false, mihai: String = MeetUps.ASKED, at: Double = t0) =
        MeetUp(id, ana, graffer, "madonna-di-campiglio", at, at + MeetUps.LASTS_S, ended, status = status,
            people = listOf(MeetUpPerson(ana.id, ana.name, status = if (ended) MeetUps.HERE else MeetUps.GOING), MeetUpPerson("google:3", "Mihai", status = mihai)))

    private fun mine(id: String = "x1", dan: String = MeetUps.ASKED, at: Double = t0) =
        MeetUps.new(id, me, graffer, "madonna-di-campiglio", listOf(MeetUpPerson("google:4", "Dan Ion", status = dan)), at)

    @Test
    fun aFriendsMeetUpIsOfferedToldOnceAndFollowed() {
        val (first, news) = MeetUps.took(MeetUpMemory(), listOf(anas()), t0 + 5)
        assertEquals("m1", MeetUps.view(first, t0 + 5).offer?.id)
        assertEquals("Ana set a meeting point: Rifugio Graffer.", news.single().line(null, sp))
        assertEquals(emptyList(), MeetUps.took(first, listOf(anas()), t0 + 15).second)

        // Said yes: at once, also while the server still lists me as asked.
        val said = MeetUps.say(first, "m1", MeetUps.GOING, t0 + 20)
        val late = MeetUps.took(said, listOf(anas()), t0 + 25).first
        val v = MeetUps.view(late, t0 + 25)
        assertNull(v.offer)
        assertEquals("m1", v.active?.id)
        assertEquals("On the way: Ana · No answer yet: Mihai", MeetUps.summary(v, sp))
        assertEquals(emptyMap(), MeetUps.took(late, listOf(anas(status = MeetUps.GOING)), t0 + 35).first.said)
    }

    @Test
    fun noThanksPutsTheCardAway() {
        val said = MeetUps.say(MeetUps.took(MeetUpMemory(), listOf(anas()), t0).first, "m1", MeetUps.DECLINED, t0)
        assertEquals(null to null, MeetUps.view(said, t0).let { it.offer to it.active })
    }

    @Test
    fun everyoneThereAndCalledOffAreSaidOnce() {
        val going = MeetUpMemory(list = listOf(anas(status = MeetUps.GOING)))
        val (over, together) = MeetUps.took(going, listOf(anas(status = MeetUps.HERE, ended = true, mihai = MeetUps.DECLINED)), t0 + 600)
        assertEquals(Kind.TOGETHER, together.single().kind)
        assertEquals("Everyone's here", MeetUps.summary(MeetUps.view(over, t0 + 600), sp))
        assertEquals(emptyList(), MeetUps.took(over, over.list, t0 + 610).second)

        val off = MeetUps.took(going, listOf(anas(status = MeetUps.GOING, ended = true)), t0 + 600)
        assertEquals("Ana called off the meet-up", off.second.single().line(null, sp))
        // I never answered: nothing to say, and the card is gone.
        val never = MeetUps.took(MeetUpMemory(list = listOf(anas())), listOf(anas(ended = true)), t0 + 600)
        assertEquals(emptyList(), never.second)
        assertNull(MeetUps.view(never.first, t0 + 600).offer)
    }

    @Test
    fun mineWorksBeforeTheServerHasIt() {
        val made = MeetUps.make(MeetUpMemory(), mine(), t0)
        assertTrue(MeetUps.view(made, t0).waiting)
        assertEquals("Sends when there's signal", MeetUps.summary(MeetUps.view(made, t0), sp))
        // A poll that left before it was sent doesn't lose it; nor does a restart.
        val still = PistioJson.decodeMeetUpMemory(PistioJson.encodeMeetUpMemory(MeetUps.took(made, emptyList(), t0 + 5).first))
        assertEquals("x1", MeetUps.view(still, t0 + 5).active?.id)
        val (listed, news) = MeetUps.took(still, listOf(mine()), t0 + 10)
        assertEquals(emptyList(), news)
        assertEquals(false, MeetUps.view(listed, t0 + 10).waiting)
        assertEquals("Can't make it: Dan", MeetUps.took(listed, listOf(mine(dan = MeetUps.DECLINED)), t0 + 20).second.single().line(null, sp))
        assertNull(MeetUps.view(MeetUps.refused(made, "x1"), t0).active)
    }

    @Test
    fun endingOrReplacingMineIsNoNewsToMe() {
        val one = MeetUpMemory(list = listOf(mine()))
        val ended = MeetUps.say(one, "x1", MeetUps.ENDED, t0 + 5)
        assertNull(MeetUps.view(ended, t0 + 5).active)
        val (after, news) = MeetUps.took(ended, listOf(mine().copy(ended = true)), t0 + 10)
        assertEquals(emptyList(), news)
        assertNull(MeetUps.view(after, t0 + 10).active)

        val two = MeetUps.make(one, mine("x2", at = t0 + 60), t0 + 60)
        assertEquals("x2", MeetUps.view(MeetUps.took(two, listOf(mine()), t0 + 65).first, t0 + 65).active?.id)
    }

    @Test
    fun goingElsewhereTellsTheOthers() {
        val going = MeetUpMemory(list = listOf(anas(status = MeetUps.GOING)))
        assertEquals(listOf("m1"), MeetUps.leaving(going, "x1", t0))
        val v = MeetUps.view(MeetUps.make(going, mine(at = t0 + 5), t0 + 5), t0 + 5)
        assertEquals("x1", v.active?.id)
        assertEquals(MeetUps.DECLINED, MeetUps.make(going, mine(), t0).said["m1"])
    }

    @Test
    fun iAmThereOnlyWithAFreshPositionAtThePlace() {
        val going = MeetUpMemory(list = listOf(anas(status = MeetUps.GOING)))
        val near = Coordinate(46.24655, 10.8531)
        assertEquals("m1", MeetUps.arrivedAt(going, near, t0 + 590, t0 + 600)?.id)
        assertNull(MeetUps.arrivedAt(going, near, t0 + 100, t0 + 600))
        assertNull(MeetUps.arrivedAt(going, Coordinate(46.2480, 10.8530), t0 + 590, t0 + 600))
        assertNull(MeetUps.arrivedAt(MeetUpMemory(list = listOf(anas())), near, t0 + 590, t0 + 600)) // only asked
        assertNull(MeetUps.arrivedAt(MeetUps.say(going, "m1", MeetUps.HERE, t0), near, t0 + 590, t0 + 600)) // said already
    }

    @Test
    fun timeRunsOutQuietly() {
        val going = MeetUpMemory(list = listOf(anas(status = MeetUps.GOING)))
        val end = t0 + MeetUps.LASTS_S + 1
        assertNull(MeetUps.view(going, end).active)
        assertEquals(emptyList(), MeetUps.took(going, listOf(anas(status = MeetUps.GOING, ended = true)), end).second)
    }

    @Test
    fun itWaitsInTheQueueUnderItsOwnKind() {
        val q = UploadQueue()
        val u = q.add(ServerApi.createMeetUp(mine()), t0)
        assertEquals(UploadQueue.KIND_MEET_UP, u.kind)
        assertEquals("x1", PistioJson.meetUpId(u.body))
        assertEquals("/api/meetups/m1/answer", UploadQueue.call(q.add(ServerApi.answerMeetUp("m1", MeetUps.HERE), t0))?.path)
    }

    @Test
    fun readsTheServersList() {
        val r = PistioJson.decodeRideShares("""{"shares":[],"mine":null,"meetUps":[{"id":"m1","owner":{"id":"google:1","name":"Ana Pop"},"destination":{"lat":46.2,"lon":10.8,"name":"Rifugio Graffer","ref":"n1"},"createdAt":1,"endsAt":2,"ended":false,"mine":false,"status":"asked","people":[{"id":"google:1","name":"Ana Pop","status":"going"}]}]}""")
        assertEquals("Ana", r.meetUps.single().people.single().firstName)
    }

    private inner class Phone : MeetUpPhone {
        override var now = t0
        override val sayingIn = sp
        override val openMap: ResortMap? = null
        var kept = ""
        val sent = mutableListOf<ServerCall>()
        val said = mutableListOf<String>()
        val shown = mutableListOf<String>()
        override fun keep(memory: String) { kept = memory }
        override fun send(call: ServerCall) { sent += call }
        override fun say(text: String) { said += text }
        override fun reply(text: String) { shown += text }
        override fun changed(view: MeetUpNow) {}
        val lines = mutableListOf<QuickMessage>()
        val outcome = mutableMapOf<String, Boolean>()
        override fun post(line: QuickMessage) { lines += line }
        override fun posted(lineId: String, sent: Boolean) { outcome[lineId] = sent }
        override fun log(event: String, about: Map<String, Any>) { assertTrue(about.values.none { it.toString().contains("Ana") || it.toString().contains("Graffer") }) }
    }

    @Test
    fun aRunIsNeverInterrupted() {
        val phone = Phone(); val book = MeetUpBook(null, phone)
        book.took(listOf(anas()), recording = true)
        book.round(null, 0.0, onRun = true)
        assertEquals(emptyList(), phone.said)
        book.round(null, 0.0, onRun = false)
        book.round(null, 0.0, onRun = false)
        assertEquals(listOf("Ana set a meeting point: Rifugio Graffer."), phone.said)
    }

    @Test
    fun arrivingIsSentByItselfAndOnce() {
        val phone = Phone(); val book = MeetUpBook(null, phone)
        book.took(listOf(anas()), recording = true)
        book.answer(book.view.offer!!, MeetUps.GOING)
        val there = Coordinate(46.2465, 10.8530)
        book.round(there, t0, onRun = true); book.round(there, t0, onRun = true)
        assertEquals(listOf("""{"status":"going"}""", """{"status":"here"}"""), phone.sent.map { it.body })
        // After a restart it still knows.
        assertEquals(MeetUps.HERE, MeetUpBook(phone.kept, Phone()).view.active?.status)
    }

    @Test
    fun aRefusedMeetUpIsSaid() {
        val phone = Phone(); val book = MeetUpBook(null, phone)
        book.make("x1", me, graffer, null, mine().people, null, local = false)
        book.refused(phone.sent.single().body!!)
        assertNull(book.view.active)
        assertEquals(1, phone.shown.size)
        book.make("x2", me, graffer, null, mine().people, null, local = true)
        assertEquals(1, phone.sent.size) // demo friends: nothing leaves the phone
        assertEquals(false, book.view.waiting)
    }

    @Test
    fun aGroupsMeetUpIsInItsChat() {
        val phone = Phone(); val book = MeetUpBook(null, phone)
        book.make("x1", me, graffer, null, mine().people, "g1", local = false)
        val line = phone.lines.single()
        assertEquals("g1", line.groupId); assertEquals(QuickMessage.PENDING, line.state)
        assertEquals("Meeting point: Rifugio Graffer", QuickMessages.text(line, sp))
        assertTrue(phone.sent.single().body!!.contains("\"groupId\":\"g1\""))
        book.sent(phone.sent.single().body!!)
        assertEquals(mapOf("mu_x1" to true), phone.outcome.toMap())
        assertEquals("x1", MeetUps.fromChat(book.view, line, t0)?.id)
        assertNull(MeetUps.fromChat(book.view, line, t0 + MeetUps.LASTS_S + 1))
        // An ordinary "Meet at ...?" is still a question.
        assertNull(MeetUps.fromChat(book.view, line.copy(id = "m2"), t0))
        assertEquals("Meet at Rifugio Graffer?", QuickMessages.text(line.copy(id = "m2"), sp))
    }

    @Test
    fun theChatStillTakesMeThereAfterASayNo() {
        val phone = Phone(); val book = MeetUpBook(null, phone)
        book.took(listOf(anas()), recording = false)
        val line = MeetUps.chatMessage(anas(), "g1", "google:1", QuickMessage.SENT)
        book.answer(book.view.offer!!, MeetUps.DECLINED)
        val m = MeetUps.fromChat(book.view, line, t0)!!
        assertEquals(false, m.joined)
        book.answer(m, MeetUps.GOING)
        assertEquals(m.id, book.view.active?.id)
        book.answer(m, MeetUps.HERE)
        assertNull(MeetUps.fromChat(book.view, line, t0)) // there already
    }
}
