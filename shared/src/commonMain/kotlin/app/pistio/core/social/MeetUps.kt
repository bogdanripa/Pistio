package app.pistio.core.social

import app.pistio.core.Coordinate
import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortMap
import app.pistio.core.routing.MeetUpPlan
import app.pistio.core.routing.Route
import kotlinx.serialization.Serializable

/**
 * A meet-up everyone gets: whoever plans it picks the place and the people, and each phone guides its own skier there
 * (own route, own level). Only the place and everyone's answer go through the server (server/meetups.js), never a route.
 *
 * It comes with friends' rides (GET /api/shares). Everything I do counts at once on my phone and waits for a signal
 * if it has to ([MeetUpMemory] is kept on disk, [MeetUps] changes it, [MeetUps.view] is what to show).
 */
@Serializable
data class MeetUp(
    val id: String,
    val owner: SharePerson,
    val destination: ShareDestination,
    val area: String? = null,
    val createdAt: Double,
    val endsAt: Double,
    /** Everyone is there, its owner called it off, or its time ran out. */
    val ended: Boolean = false,
    /** I made it. */
    val mine: Boolean = false,
    /** My own answer: [MeetUps.ASKED], [MeetUps.GOING], [MeetUps.HERE] or [MeetUps.DECLINED]. */
    val status: String = MeetUps.ASKED,
    /** Everyone else in it that I know, its owner too. */
    val people: List<MeetUpPerson> = emptyList(),
) {
    fun isLive(now: Double): Boolean = !ended && now < endsAt
    /** I'm in it: I said I'd come, or I'm there. */
    val joined: Boolean get() = status == MeetUps.GOING || status == MeetUps.HERE
    /** Over because everyone who was coming is there. */
    val together: Boolean get() = ended && status == MeetUps.HERE && people.any { it.status == MeetUps.HERE } &&
        people.none { it.status == MeetUps.GOING || it.status == MeetUps.ASKED }
}

@Serializable
data class MeetUpPerson(val id: String, val name: String, val picture: String? = null, val status: String = MeetUps.ASKED) {
    val firstName: String get() = SharePerson(id, name).firstName
}

/** What the phone keeps, also over a restart without signal. */
@Serializable
data class MeetUpMemory(
    /** As the server last listed them, newest first. */
    val list: List<MeetUp> = emptyList(),
    /** The one I just made, until the server lists it. */
    val made: MeetUp? = null,
    /** What I said (by meet-up), until the server says the same. [MeetUps.ENDED]: I ended it. */
    val said: Map<String, String> = emptyMap(),
)

/** What to show. */
data class MeetUpNow(
    /** A friend's meet-up that waits for my answer: the card. */
    val offer: MeetUp? = null,
    /** The one I'm in; just over (`ended`) for a while too. */
    val active: MeetUp? = null,
    /** I made it and it's still waiting for a signal: nobody else has it yet. */
    val waiting: Boolean = false,
    /** Every one that's still going, whatever I answered: for the button in the group's chat. */
    val open: List<MeetUp> = emptyList(),
)

/** What changed since the last answer from the server, to say once. */
data class MeetUpNews(val kind: Kind, val meetUp: MeetUp, val name: String = "") {
    enum class Kind { ASKED, TOGETHER, CALLED_OFF, DECLINED }

    fun line(map: ResortMap?, sp: Speech): String = when (kind) {
        Kind.ASKED -> sp.texts.setAMeetingPointAt(name = name, place = MeetUps.place(meetUp, map, sp))
        Kind.TOGETHER -> sp.texts.everyonesHere
        Kind.CALLED_OFF -> sp.texts.calledOffTheMeetUp(name)
        Kind.DECLINED -> sp.texts.meetUpNotComing(name)
    }
}

object MeetUps {
    const val ASKED = "asked"
    const val GOING = "going"
    const val HERE = "here"
    const val DECLINED = "declined"
    /** Only in [MeetUpMemory.said]. */
    const val ENDED = "ended"

    /** Made on this phone for demo friends and pictures: never sent. */
    const val LOCAL_PREFIX = "debug:"
    fun isLocal(id: String): Boolean = id.startsWith(LOCAL_PREFIX)

    /** A group's meet-up in its chat: this and the meet-up's id (as in server/meetups.js). */
    const val MESSAGE_PREFIX = "mu_"

    /** As on the server (MEETUP_TTL_S). */
    const val LASTS_S = 2 * 3600.0
    /** This close to the meeting point, I'm there. */
    const val HERE_M = 60.0
    /** A fix older than this doesn't say where I am. */
    private const val FIX_MAX_AGE_S = 120.0

    /** Where a planned meet-up is, with the hut's id, so each phone can name it in its own language. */
    fun destination(plan: MeetUpPlan, map: ResortMap): ShareDestination {
        val at = map.nodes[plan.meetingNode]
        val poi = map.pointsOfInterest.firstOrNull { it.nodeId == plan.meetingNode }
        return ShareDestination(at.latitude, at.longitude, plan.meetingName, poi?.let { "poi" }, poi?.id)
    }

    fun place(m: MeetUp, map: ResortMap?, sp: Speech): String =
        map?.pointsOfInterest?.firstOrNull { it.id == m.destination.ref }?.let { sp.poiName(it, map) } ?: m.destination.name

    // What I do.

    /** A new one of mine. It replaces the one I had, and I'm no longer on my way to a friend's: [leaving]. */
    fun make(memory: MeetUpMemory, meetUp: MeetUp, now: Double): MeetUpMemory {
        val mine = all(memory).filter { it.mine && it.isLive(now) }.associate { it.id to ENDED }
        return memory.copy(made = meetUp, said = memory.said + mine + leaving(memory, meetUp.id, now).associateWith { DECLINED })
    }

    fun say(memory: MeetUpMemory, id: String, status: String, now: Double): MeetUpMemory {
        val left = if (status == GOING) leaving(memory, id, now).associateWith { DECLINED } else emptyMap()
        return memory.copy(said = memory.said + left + (id to status))
    }

    /** Friends' meet-ups I'd said yes to and now go elsewhere instead of: their people should know. */
    fun leaving(memory: MeetUpMemory, goingTo: String, now: Double): List<String> =
        all(memory).filter { it.id != goingTo && it.status == GOING && it.isLive(now) && !it.mine }.map { it.id }

    /** The server refused mine (nobody there any more, or it waited for a signal too long): it never was. */
    fun refused(memory: MeetUpMemory, id: String): MeetUpMemory = if (memory.made?.id == id) memory.copy(made = null) else memory

    /** I'm at the meeting point of the one I'm on my way to. */
    fun arrivedAt(memory: MeetUpMemory, me: Coordinate, fixAt: Double, now: Double): MeetUp? =
        view(memory, now).active?.takeIf { it.status == GOING && it.isLive(now) && now - fixAt < FIX_MAX_AGE_S &&
            me.distanceTo(it.destination.coordinate) <= HERE_M }

    // What the server says.

    /** A new answer from the server: what to keep, and what's worth saying about it. */
    fun took(memory: MeetUpMemory, list: List<MeetUp>, now: Double): Pair<MeetUpMemory, List<MeetUpNews>> {
        val before = all(memory).associateBy { it.id }
        val next = MeetUpMemory(
            list = list,
            made = memory.made?.takeIf { m -> m.isLive(now) && list.none { it.id == m.id } },
            said = memory.said.filter { (id, what) ->
                val listed = list.firstOrNull { it.id == id }
                when {
                    // Not there yet: mine, still waiting for a signal.
                    listed == null -> id == memory.made?.id
                    // Ended by me: nothing more about it, for as long as it's listed.
                    what == ENDED -> true
                    else -> !listed.ended && listed.status != what
                }
            },
        )
        val news = all(next).filter { next.said[it.id] != ENDED }.flatMap { m ->
            val old = before[m.id]
            when {
                m.isLive(now) && old == null && m.status == ASKED -> listOf(MeetUpNews(MeetUpNews.Kind.ASKED, m, m.owner.firstName))
                // Time ran out: nothing to say.
                m.ended && old?.isLive(now) == true && m.joined ->
                    if (m.together) listOf(MeetUpNews(MeetUpNews.Kind.TOGETHER, m))
                    else if (!m.mine) listOf(MeetUpNews(MeetUpNews.Kind.CALLED_OFF, m, m.owner.firstName)) else emptyList()
                m.mine && m.isLive(now) && old != null -> m.people.filter { p -> p.status == DECLINED && old.people.any { it.id == p.id && it.status != DECLINED } }
                    .map { MeetUpNews(MeetUpNews.Kind.DECLINED, m, it.firstName) }
                else -> emptyList()
            }
        }
        return next to news
    }

    private fun all(memory: MeetUpMemory): List<MeetUp> =
        (listOfNotNull(memory.made) + memory.list.filter { it.id != memory.made?.id })
            .map { m -> memory.said[m.id]?.takeIf { it != ENDED }?.let { m.copy(status = it) } ?: m }

    fun view(memory: MeetUpMemory, now: Double): MeetUpNow {
        val open = all(memory).filter { memory.said[it.id] != ENDED }.sortedByDescending { it.createdAt }
        val active = open.firstOrNull { it.joined && it.isLive(now) } ?: open.firstOrNull { it.joined && it.ended && it.endsAt > now }
        return MeetUpNow(
            offer = open.firstOrNull { it.status == ASKED && it.isLive(now) && !it.mine },
            active = active,
            waiting = active != null && active.id == memory.made?.id && !isLocal(active.id),
            open = open.filter { it.isLive(now) },
        )
    }

    // In the group's chat.

    /** The line a group's meet-up is in its chat: the place, one tap from being guided there. */
    fun chatMessage(m: MeetUp, groupId: String, fromId: String, state: String): QuickMessage = QuickMessage(
        id = MESSAGE_PREFIX + m.id, fromId = fromId, code = QuickCode.MEET_AT.wire, place = m.destination.name, placeKind = QuickPlaceKind.HUT,
        lat = m.destination.lat, lon = m.destination.lon, at = m.createdAt, state = state, groupId = groupId)

    /** The meet-up behind a line of the chat, while I can still be guided there as part of it; null once it's over or I'm there. */
    fun fromChat(v: MeetUpNow, line: QuickMessage, now: Double): MeetUp? =
        line.meetUpId?.let { id -> v.open.firstOrNull { it.id == id && it.isLive(now) && it.status != HERE } }

    // Words.

    /** Who is where, one line for each: "Already there: Ana", "On the way: Mihai, Dan". */
    fun lines(m: MeetUp, sp: Speech): List<String> {
        fun names(status: String) = m.people.filter { it.status == status }.joinToString(", ") { it.firstName }.ifEmpty { null }
        return listOfNotNull(
            names(HERE)?.let { sp.texts.meetUpThere(it) },
            names(GOING)?.let { sp.texts.meetUpOnTheWay(it) },
            names(ASKED)?.let { sp.texts.meetUpNoAnswer(it) },
            names(DECLINED)?.let { sp.texts.meetUpNotComing(it) },
        )
    }

    /** The row under the route, or the small card: how it stands. */
    fun summary(v: MeetUpNow, sp: Speech): String {
        val m = v.active ?: return ""
        return when {
            v.waiting -> sp.texts.sendsWhenTheresSignal
            m.together -> sp.texts.everyonesHereTitle
            m.ended -> sp.texts.calledOffTheMeetUp(m.owner.firstName)
            else -> lines(m, sp).joinToString(" · ")
        }
    }

    /** One person's answer, next to their name. */
    fun statusWord(status: String, sp: Speech): String = when (status) {
        HERE -> sp.texts.alreadyThere
        GOING -> sp.texts.onTheWay
        DECLINED -> sp.texts.cantMakeIt
        else -> sp.texts.noAnswerYet
    }

    /** Under someone's name in the plan: their slopes and lifts; "Walk" when it's only that; "Already there" once they are. */
    fun routeLine(r: Route, sp: Speech): String =
        r.summary.ifEmpty { if (r.duration < 60) sp.texts.alreadyThere else sp.texts.walk }

    /** "Ana set a meeting point" */
    fun offerLine(m: MeetUp, sp: Speech): String = sp.texts.setAMeetingPoint(m.owner.firstName)

    fun new(id: String, me: SharePerson, destination: ShareDestination, area: String?, people: List<MeetUpPerson>, now: Double): MeetUp =
        MeetUp(id, me, destination, area, now, now + LASTS_S, mine = true, status = GOING, people = people)
}
