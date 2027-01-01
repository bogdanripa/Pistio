package app.pistio.core.social

import app.pistio.core.Coordinate
import app.pistio.core.PistioJson
import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortMap
import app.pistio.core.net.ServerApi
import app.pistio.core.net.ServerCall

/** What [MeetUpBook] asks of the phone. Used on the main thread only. */
interface MeetUpPhone {
    /** Epoch seconds. */
    val now: Double
    val sayingIn: Speech
    val openMap: ResortMap?
    /** Writes it to disk, for after a restart. */
    fun keep(memory: String)
    /** Into the waiting list that goes out when there's a signal. */
    fun send(call: ServerCall)
    fun say(text: String)
    /** Said, and shown for a few seconds. */
    fun reply(text: String)
    fun changed(view: MeetUpNow)
    /** A group's meet-up, into its chat on this phone at once. */
    fun post(line: QuickMessage)
    /** The server has that line of mine, or won't have it. */
    fun posted(lineId: String, sent: Boolean)
    /** How many and which answer; never who or where. */
    fun log(event: String, about: Map<String, Any>)
}

/** The meet-ups on this phone: both apps show [view] and call this. The rules are in [MeetUps]. */
class MeetUpBook(saved: String?, private val phone: MeetUpPhone) {
    private var memory = PistioJson.decodeMeetUpMemory(saved ?: "{}")
    /** News from during a run, for the next stop or lift. */
    private val held = mutableListOf<MeetUpNews>()

    val view: MeetUpNow get() = MeetUps.view(memory, phone.now)

    private fun set(m: MeetUpMemory) {
        if (m != memory) { memory = m; phone.keep(PistioJson.encodeMeetUpMemory(m)) }
        phone.changed(view)
    }

    /** I picked the place: everyone in [people] gets it, and [groupId]'s chat if it was planned there. [local]: demo friends, who have no phones. */
    fun make(id: String, me: SharePerson, destination: ShareDestination, area: String?, people: List<MeetUpPerson>, groupId: String?, local: Boolean) {
        val now = phone.now
        val m = MeetUps.new(if (local) MeetUps.LOCAL_PREFIX + id else id, me, destination, area,
            if (local) people.map { it.copy(status = MeetUps.GOING) } else people, now)
        val left = MeetUps.leaving(memory, m.id, now)
        set(MeetUps.make(memory, m, now))
        if (!local) phone.send(ServerApi.createMeetUp(m, groupId))
        groupId?.let { phone.post(MeetUps.chatMessage(m, it, me.id, if (local) QuickMessage.SENT else QuickMessage.PENDING)) }
        left.forEach(::decline)
        phone.log("created", mapOf("people" to people.size, "group" to (groupId != null), "demo" to local))
    }

    /** "Take me there", "Can't make it", or my phone is at the place. */
    fun answer(m: MeetUp, status: String) {
        val now = phone.now
        val left = if (status == MeetUps.GOING) MeetUps.leaving(memory, m.id, now) else emptyList()
        set(MeetUps.say(memory, m.id, status, now))
        if (!MeetUps.isLocal(m.id)) phone.send(ServerApi.answerMeetUp(m.id, status))
        left.forEach(::decline)
        phone.log("answered", mapOf("status" to status, "after_s" to (now - m.createdAt).toInt()))
    }

    private fun decline(id: String) { if (!MeetUps.isLocal(id)) phone.send(ServerApi.answerMeetUp(id, MeetUps.DECLINED)) }

    /** Mine: called off for everyone. */
    fun end(m: MeetUp) {
        set(MeetUps.say(memory, m.id, MeetUps.ENDED, phone.now))
        if (!MeetUps.isLocal(m.id)) phone.send(ServerApi.endMeetUp(m.id))
        phone.log("ended", mapOf("after_s" to (phone.now - m.createdAt).toInt()))
    }

    /** The server's list, with friends' rides. */
    fun took(list: List<MeetUp>, recording: Boolean) {
        val (next, news) = MeetUps.took(memory, list, phone.now)
        set(next)
        for (n in news) phone.log("news", mapOf("kind" to n.kind.name.lowercase()))
        // No day running: a friend's meet-up is on its card already.
        if (recording) held += news
        else news.filter { it.kind != MeetUpNews.Kind.ASKED }.takeIf { it.isNotEmpty() }?.let { phone.reply(words(it)) }
    }

    /** With every position, signal or not: am I there, and is this a moment to say what's new? */
    fun round(me: Coordinate?, fixAt: Double, onRun: Boolean) {
        if (held.isEmpty() && memory.made == null && memory.list.isEmpty()) return
        if (me != null) MeetUps.arrivedAt(memory, me, fixAt, phone.now)?.let { answer(it, MeetUps.HERE) }
        if (onRun || held.isEmpty()) return
        val offer = view.offer?.id
        val still = held.filter { it.kind != MeetUpNews.Kind.ASKED || it.meetUp.id == offer }
        held.clear()
        if (still.isNotEmpty()) phone.say(words(still))
    }

    private fun words(news: List<MeetUpNews>) = news.joinToString(" ") { n ->
        n.line(phone.openMap, phone.sayingIn).let { if (it.last() in ".!?") it else "$it." }
    }

    /** The server has a meet-up of mine ([body] of the call). */
    fun sent(body: String) { PistioJson.meetUpId(body)?.let { phone.posted(MeetUps.MESSAGE_PREFIX + it, sent = true) } }

    /** The server won't have a meet-up of mine ([body] of the call): nobody is on their way, so say so. */
    fun refused(body: String) {
        val id = PistioJson.meetUpId(body) ?: return
        val next = MeetUps.refused(memory, id)
        phone.posted(MeetUps.MESSAGE_PREFIX + id, sent = false)
        if (next == memory) return
        set(next)
        phone.reply(phone.sayingIn.texts.meetUpNotSent)
    }

    /** Signed out. */
    fun clear() { held.clear(); set(MeetUpMemory()) }

    /** Pictures and demos only: a made-up friend's meet-up at a hut on the open map, in the demo group's chat too. Never sent. */
    fun demoOffer(name: String, me: Coordinate?) {
        val map = phone.openMap ?: return
        val huts = map.pointsOfInterest.filter { it.name != null }
        val hut = (if (me == null) huts.firstOrNull() else huts.minByOrNull { kotlin.math.abs(it.coordinate.distanceTo(me) - 1500) }) ?: return
        val now = phone.now
        val owner = SharePerson("debug-friend", name)
        val m = MeetUp(MeetUps.LOCAL_PREFIX + now.toLong(), owner,
            ShareDestination(hut.coordinate.latitude, hut.coordinate.longitude, hut.name.orEmpty(), "poi", hut.id), map.id, now, now + MeetUps.LASTS_S,
            people = listOf(MeetUpPerson(owner.id, name, status = MeetUps.GOING), MeetUpPerson("debug-2", "Mihai", status = MeetUps.GOING), MeetUpPerson("debug-3", "Ioana")))
        set(memory.copy(said = emptyMap(), made = null, list = listOf(m)))
        phone.post(MeetUps.chatMessage(m, "demo-group", "demo-ana", QuickMessage.SENT))
    }
}
