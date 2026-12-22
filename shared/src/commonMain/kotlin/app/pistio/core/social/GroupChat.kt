package app.pistio.core.social

import app.pistio.core.i18n.Speech
import app.pistio.core.activity.ActivityKind
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The name of a conversation, as the server keeps it (server/groupchat.js). */
object ChatKey {
    fun person(id: String) = "u:$id"
    fun group(id: String) = "g:$id"

    /** POST /api/chat-reads body. */
    fun readBody(chat: String, at: Double): String =
        JsonObject.serializer().let { kotlinx.serialization.json.Json.encodeToString(it, buildJsonObject { put("chat", chat); put("at", at) }) }
}

/** One line of the group's conversation: a message, and what's drawn around it. */
data class GroupLine(
    val message: QuickMessage,
    /** Who wrote it. */
    val person: GroupMember,
    /** Their first name. */
    val name: String,
    val mine: Boolean,
    /** Above the first of someone's messages in a row. */
    val showName: Boolean,
    /** Beside the last of them. */
    val showPhoto: Boolean,
    /** "3 new" goes above this one. */
    val freshAbove: Int? = null,
)

/** Someone in the strip on top of the chat. */
data class GroupPerson(
    val member: GroupMember,
    /** Here now: teal ring. */
    val here: Boolean,
    /** "Red 77", "On a lift", "Not here"; null when I can't know (friends mode, not a friend). */
    val place: String?,
)

/**
 * The group chat (approved mockup, Dec 22): what it says and how messages are grouped, for both apps. Everyone in the
 * group reads and writes there in either ski mode; the mode only decides whose place I see.
 */
object GroupChat {
    /** Messages shown before "Earlier messages". */
    const val SHOWN = 30

    /**
     * The lines, oldest first. [people] are those whose names I know (the group's and my friends); someone who left has
     * none. [newFrom] is the first of the [fresh] messages I hadn't seen when I opened the chat.
     */
    fun lines(messages: List<QuickMessage>, meId: String, newFrom: String?, fresh: Int, people: List<GroupMember>, sp: Speech): List<GroupLine> {
        val known = people.associateBy { it.id }
        val from = messages.indexOfFirst { it.id == newFrom }
        return messages.mapIndexed { i, m ->
            val mine = m.fromId == meId
            val starts = i == 0 || i == from || messages[i - 1].fromId != m.fromId
            val ends = i == messages.lastIndex || i + 1 == from || messages[i + 1].fromId != m.fromId
            val who = known[m.fromId] ?: GroupMember(m.fromId, sp.t("Left the group", "A ieșit din grup"))
            GroupLine(m, who, if (m.fromId in known) FriendsSkiing.firstName(who.name) else who.name, mine, showName = !mine && starts, showPhoto = !mine && ends, freshAbove = fresh.takeIf { i == from && it > 0 })
        }
    }

    fun freshLine(n: Int, sp: Speech): String = if (n == 1) sp.t("1 new", "1 nou") else sp.t("$n new", "$n noi")

    /** The red number: 1 to 99, then "99+". */
    fun badge(n: Int): String = if (n > 99) "99+" else "$n"

    /** For screen readers. */
    fun unread(n: Int, sp: Speech): String = if (n == 1) sp.t("1 unread message", "1 mesaj necitit") else sp.t("$n unread messages", "$n mesaje necitite")

    /** Under a group's or a friend's name in the list: "Ioana: Lunch at Baita Rosa?", "You: Yes". */
    fun preview(m: QuickMessage, meId: String, name: String?, sp: Speech): String {
        val said = QuickMessages.text(m, sp)
        return when {
            m.fromId == meId -> sp.t("You: $said", "Tu: $said")
            m.groupId != null && !name.isNullOrBlank() -> "${FriendsSkiing.firstName(name)}: $said"
            else -> said
        }
    }

    /**
     * Everyone else in the group, those here first. [live] is who the map shows (the ski mode has filtered it already),
     * [iAmHere] whether I'm at a ski area: away from one nobody's place says anything.
     */
    fun people(group: SkiGroup, live: List<Seen>, graph: SocialGraph, mode: SkiGroup?, iAmHere: Boolean, meId: String, sp: Speech): List<GroupPerson> =
        group.members.filter { it.id != meId }.map { m ->
            val l = live.firstOrNull { it.id == m.id }
            val visible = mode?.id == group.id || graph.isFriend(m.id)
            GroupPerson(m, l?.here == true, when {
                !iAmHere || !visible -> null
                l == null -> sp.t("Not here", "Nu e aici")
                l.paused -> sp.t("Paused", "Pe pauză")
                else -> l.place
            })
        }.sortedByDescending { it.here }

    /** Someone the map shows right now. */
    data class Seen(val id: String, val here: Boolean, val paused: Boolean, val place: String?)

    fun seen(id: String, way: String?, activity: ActivityKind, updatedAt: Double, stale: Boolean, paused: Boolean, now: Double, sp: Speech): Seen =
        Seen(id, here = !stale && !paused, paused = paused,
            place = if (stale) FriendLive.ago(now - updatedAt, sp) else FriendCard.placeWords(way, activity, sp))

    /** Under the group's name: "4 of 5 here now", in friends mode "2 friends here now", away "5 members". */
    fun hereLine(people: List<GroupPerson>, group: SkiGroup, mode: SkiGroup?, iAmHere: Boolean, sp: Speech): String {
        val n = people.count { it.here }
        val all = group.memberIds.size
        return when {
            !iAmHere || n == 0 -> if (all == 1) sp.t("1 member", "1 membru") else sp.t("$all members", "$all membri")
            mode?.id == group.id -> sp.t("${n + 1} of $all here now", "${n + 1} din $all sunt aici")
            mode == null -> if (n == 1) sp.t("1 friend here now", "1 prieten aici acum") else sp.t("$n friends here now", "$n prieteni aici acum")
            else -> sp.t("$n here now", "$n aici acum")
        }
    }

    // Words.

    fun placeholder(sp: Speech) = sp.t("Message the group", "Mesaj pentru grup")
    /** The button in the chat's header, when the map doesn't show this group. */
    fun showOnMap(sp: Speech) = sp.t("Show group on map", "Arată grupul pe hartă")
    fun onTheMap(sp: Speech) = sp.t("On the map", "Pe hartă")
    /** Large text: the two likeliest answers show whole, the rest behind this. */
    const val LIKELIEST = 2
    fun moreReplies(sp: Speech) = sp.t("More replies", "Mai multe")
    fun fewerReplies(sp: Speech) = sp.t("Fewer replies", "Mai puține")
    fun membersButton(sp: Speech) = sp.t("Members", "Membri")
    fun members(n: Int, sp: Speech) = if (n == 1) sp.t("1 member", "1 membru") else sp.t("$n members", "$n membri")
    fun empty(sp: Speech) = sp.t("No messages yet", "Niciun mesaj încă")
    fun skiWithGroup(sp: Speech) = sp.t("Ski with this group", "Schiez cu grupul ăsta")
    fun meetUp(sp: Speech) = sp.t("Meet up", "Ne vedem")
    fun addFriends(sp: Speech) = sp.t("Add friends", "Adaugă prieteni")
    fun shareLink(sp: Speech) = sp.t("Share link", "Trimite linkul")
    fun you(sp: Speech) = sp.t("You", "Tu")
    fun madeIt(sp: Speech) = sp.t("Made the group", "A făcut grupul")
    fun leave(sp: Speech) = sp.t("Leave group", "Ieși din grup")
}
