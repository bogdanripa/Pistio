package app.pistio.core.social

import app.pistio.core.i18n.Lang
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64
import kotlin.uuid.Uuid

/**
 * An invitation to ski together. Whoever opens it becomes friends with the sender straight away,
 * with no request to accept, and joins the sender's group if there is one. Sending a link is
 * already the consent; the person opening it has chosen to join.
 */
@Serializable
data class Invite(
    val id: String,
    val fromId: String,
    val fromName: String,
    val groupId: String? = null,
    val groupName: String? = null,
    val groupExpiresAt: Double? = null,
    val resortId: String? = null,
    val createdAt: Double,
    val expiresAt: Double,
    /** A group's own link (shared on a WhatsApp group, say): opening it joins the group, no friendship. */
    val link: Boolean = false,
)

@Serializable
data class Friend(
    val id: String,
    val name: String,
    /** Epoch seconds since we've been friends. */
    val since: Double,
    /** The invite that made us friends, if any. */
    val viaInvite: String? = null,
    /** Their photo: an https URL (Google) or a server path like /api/photos/... (one they uploaded). */
    val picture: String? = null,
)

/**
 * People skiing together. A trip group can end on its own (Life360's "temporary circles"); friends
 * stay friends after it does.
 */
@Serializable
data class SkiGroup(
    val id: String,
    val name: String,
    val ownerId: String,
    val memberIds: List<String>,
    val createdAt: Double,
    val expiresAt: Double? = null,
    /** Everyone in it with their names (the server sends them: members needn't be my friends). */
    val members: List<GroupMember> = emptyList(),
    /** The group has a shareable link on the server. */
    val hasLink: Boolean = false,
    /** Made on this phone and not on the server yet (offline): sent on the next sync. */
    val pending: Boolean = false,
) {
    fun isActive(now: Double): Boolean = expiresAt == null || now < expiresAt
    fun isOwner(meId: String): Boolean = ownerId == meId
    fun withMembers(list: List<GroupMember>): SkiGroup = copy(members = list)
    fun nameOf(id: String): String? = members.firstOrNull { it.id == id }?.name
}

@Serializable
data class GroupMember(val id: String, val name: String, val picture: String? = null)

enum class AcceptOutcome {
    /** New friends (and group member, if the invite had a group). */
    JOINED,
    /** Already friends; group joined if it was new. */
    ALREADY_FRIENDS,
    /** Opened my own invite link. */
    OWN_INVITE,
    EXPIRED,
}

data class InviteResult(val graph: SocialGraph, val invite: Invite, val link: String)
data class AcceptResult(val graph: SocialGraph, val outcome: AcceptOutcome, val friend: Friend?, val group: SkiGroup?)

/** My friends, my groups and the invites I've sent, stored on the device (and later on the backend). */
@Serializable
data class SocialGraph(
    val friends: List<Friend> = emptyList(),
    val groups: List<SkiGroup> = emptyList(),
    val sentInvites: List<Invite> = emptyList(),
) {
    fun isFriend(id: String): Boolean = friends.any { it.id == id }

    fun activeGroups(now: Double): List<SkiGroup> = groups.filter { it.isActive(now) }

    /** Creates an invite link to send through any messaging app. */
    fun invite(meId: String, meName: String, group: SkiGroup?, resortId: String?, now: Double): InviteResult {
        val validUntil = minOf(now + Invites.VALID_FOR, group?.expiresAt ?: Double.MAX_VALUE)
        val inv = Invite(Uuid.random().toString(), meId, meName, group?.id, group?.name, group?.expiresAt, resortId, now, validUntil)
        return InviteResult(copy(sentInvites = sentInvites.filter { it.expiresAt > now } + inv), inv, Invites.link(inv))
    }

    /** I opened someone's invite: we're friends now, and I'm in their group. */
    fun accept(invite: Invite, meId: String, now: Double): AcceptResult {
        if (invite.fromId == meId) return AcceptResult(this, AcceptOutcome.OWN_INVITE, null, null)
        if (now > invite.expiresAt) return AcceptResult(this, AcceptOutcome.EXPIRED, null, null)
        if (invite.link && invite.groupId != null) {
            // A group's link: in the group, friends with nobody.
            val g = groups.firstOrNull { it.id == invite.groupId }
            val group = g?.copy(memberIds = (g.memberIds + meId).distinct())
                ?: SkiGroup(invite.groupId, invite.groupName ?: invite.fromName, invite.fromId, listOf(invite.fromId, meId), now)
            val outcome = if (g?.memberIds?.contains(meId) == true) AcceptOutcome.ALREADY_FRIENDS else AcceptOutcome.JOINED
            return AcceptResult(copy(groups = groups.filter { it.id != invite.groupId } + group), outcome, null, group)
        }
        val existing = friends.firstOrNull { it.id == invite.fromId }
        val friend = existing ?: Friend(invite.fromId, invite.fromName, now, invite.id)
        val newFriends = if (existing == null) friends + friend else friends
        var group: SkiGroup? = null
        val newGroups = if (invite.groupId != null) {
            val g = groups.firstOrNull { it.id == invite.groupId }
            group = if (g == null) {
                SkiGroup(invite.groupId, invite.groupName ?: invite.fromName, invite.fromId, listOf(invite.fromId, meId), now,
                    invite.groupExpiresAt)
            } else g.copy(memberIds = (g.memberIds + invite.fromId + meId).distinct())
            groups.filter { it.id != invite.groupId } + group
        } else groups
        val outcome = if (existing == null) AcceptOutcome.JOINED else AcceptOutcome.ALREADY_FRIENDS
        return AcceptResult(copy(friends = newFriends, groups = newGroups), outcome, friend, group)
    }

    /** The other side: someone opened my invite (delivered by the backend). */
    fun inviteeJoined(inviteId: String, friendId: String, friendName: String, now: Double): SocialGraph {
        val inv = sentInvites.firstOrNull { it.id == inviteId } ?: return this
        val newFriends = if (isFriend(friendId)) friends else friends + Friend(friendId, friendName, now, inviteId)
        val newGroups = groups.map { g -> if (g.id == inv.groupId) g.copy(memberIds = (g.memberIds + friendId).distinct()) else g }
        return copy(friends = newFriends, groups = newGroups)
    }

    fun newGroup(name: String, meId: String, now: Double, expiresAt: Double?): SocialGraph =
        copy(groups = groups + SkiGroup(Uuid.random().toString(), name, meId, listOf(meId), now, expiresAt, pending = true))

    /** Not friends any more (or blocked). They stay in the groups we share, as on the server. */
    fun removeFriend(id: String): SocialGraph = copy(friends = friends.filter { it.id != id })

    fun leaveGroup(id: String): SocialGraph = copy(groups = groups.filter { it.id != id })

    /**
     * Folds in what the friends server knows. The server is the truth for friends (an invite
     * accepted on another phone shows up here; someone who unfriended me goes away). Its groups
     * replace my copies with the same id; groups that only exist on this phone stay.
     */
    fun withServer(serverFriends: List<Friend>, serverGroups: List<SkiGroup>): SocialGraph {
        val ids = serverGroups.map { it.id }.toSet()
        // Only groups still waiting to reach the server stay; one I left or was removed from goes.
        return copy(friends = serverFriends, groups = groups.filter { it.id !in ids && it.pending } + serverGroups)
    }

    /** A lasting group made on this phone with [friendIds]; [pending] until the server has it. */
    fun createGroup(id: String, name: String, meId: String, meName: String, friendIds: List<String>, now: Double): SocialGraph {
        val picked = friends.filter { it.id in friendIds }
        val members = listOf(GroupMember(meId, meName)) + picked.map { GroupMember(it.id, it.name, it.picture) }
        return copy(groups = groups + SkiGroup(id, name, meId, members.map { it.id }, now, null, members, pending = true))
    }
}

/**
 * How often an open app asks the server for friends and groups. Nobody gets a push when someone opens my
 * invite, so right after I send one the app looks every [QUICK_S] to show the new friend within seconds.
 * Otherwise every [CALM_S]: requests and messages come by push, and coming back to the app syncs too.
 * (Build 41 found GET /api/social every 20 s all day, about 170 calls an hour with nothing waiting.)
 */
object SocialPoll {
    const val QUICK_S = 20.0
    const val CALM_S = 300.0
    /** How long after sending a personal invite the quick checks last. */
    const val AFTER_INVITE_S = 30 * 60.0

    fun intervalS(graph: SocialGraph, now: Double): Double =
        if (graph.sentInvites.any { !it.link && now - it.createdAt < AFTER_INVITE_S && now < it.expiresAt }) QUICK_S else CALM_S
}

object Invites {
    /** A week: long enough to plan a trip. Life360's invite codes last 72 hours. */
    const val VALID_FOR = 7 * 24 * 3600.0

    /**
     * Web host that opens the app (it serves assetlinks.json and apple-app-site-association) or,
     * without the app, a landing page with the store links. Must match the Android intent filter
     * and the iOS associated domain.
     */
    const val WEB = "https://pistioapp.com/i/"
    const val SCHEME = "pistio://invite/"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    fun link(invite: Invite): String = WEB + encode(invite)

    fun encode(invite: Invite): String =
        Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(json.encodeToString(Invite.serializer(), invite).encodeToByteArray())

    /** Reads an invite from a link (web or app scheme) or a bare payload; null if it isn't one. */
    fun parse(text: String): Invite? {
        val s = text.trim()
        val payload = when {
            s.startsWith(WEB) -> s.removePrefix(WEB)
            s.startsWith(SCHEME) -> s.removePrefix(SCHEME)
            s.contains("/i/") -> s.substringAfter("/i/")
            // The landing page the web link redirects to, if that's what got copied.
            s.contains("invite.html?d=") -> s.substringAfter("invite.html?d=")
            else -> s
        }.takeWhile { !it.isWhitespace() }.substringBefore('?').substringBefore('#').trimEnd('/')
        return runCatching {
            val bytes = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL).decode(payload)
            json.decodeFromString(Invite.serializer(), bytes.decodeToString())
        }.getOrNull()?.takeIf { it.fromId.isNotBlank() && it.fromName.isNotBlank() }
    }

    /**
     * The invite Google Play passed on from the invite page (site/invite.html puts `invite=<payload>` in the store link's
     * referrer), as a link to open; null if the install came from somewhere else.
     */
    fun fromInstall(referrer: String): String? =
        referrer.replace("%3D", "=", ignoreCase = true).replace("%26", "&").split('&')
            .firstOrNull { it.startsWith("invite=") }?.removePrefix("invite=")
            ?.let { WEB + it }?.takeIf { parse(it) != null }

    /** On the sign-in screen: the invite in [link] that signing in will accept; null if it isn't one. */
    fun waiting(link: String, lang: Lang): String? {
        val invite = parse(link) ?: return null
        val group = invite.groupName
        return if (invite.link && group != null) lang.texts.inviteWaitingGroup(group) else lang.texts.inviteWaiting(invite.fromName)
    }

    /** The text sent with the link. */
    fun message(invite: Invite, link: String, lang: Lang): String {
        val g = invite.groupName
        if (invite.link && g != null) {
            return lang.texts.joinOurSkiCrewOn(g = g, link = link)
        }
        val s = app.pistio.core.i18n.Speech.of(lang)
        val invited = if (g != null) s.texts.invitedYouToOnPistio(fromName = invite.fromName, g = g)
            else s.texts.invitedYouToSkiTogether(invite.fromName)
        return invited + s.texts.openTheLinkAndYoure(link)
    }

    /**
     * The invite opened on this phone but the server couldn't connect us (the link is from an older
     * app, expired, or the server is unreachable): what to tell the person instead.
     */
    fun notConnected(invite: Invite, error: String, lang: Lang): String {
        val name = invite.fromName
        return when (error) {
            "expired", "unknown_invite" -> if (invite.link) (lang.texts.thisGroupLinkNoLonger)
                else if (error == "expired") (lang.texts.thisInviteHasExpiredAsk(name))
                else lang.texts.couldntConfirmThisInviteAsk(name)
            else -> lang.texts.couldntReachPistioOpenThe
        }
    }

    /** What to show the person who just opened an invite. */
    fun welcome(result: AcceptResult, invite: Invite, lang: Lang): String {
        val name = invite.fromName
        if (invite.link && result.group != null && result.outcome != AcceptOutcome.EXPIRED) {
            val g = result.group.name
            return if (result.outcome == AcceptOutcome.ALREADY_FRIENDS || result.outcome == AcceptOutcome.OWN_INVITE) {
                lang.texts.youreAlreadyIn(g)
            } else lang.texts.youveJoinedYoullSeeEach(g)
        }
        return when (result.outcome) {
            AcceptOutcome.JOINED -> lang.texts.youAndAreNowFriends(name)
            AcceptOutcome.ALREADY_FRIENDS -> lang.texts.youAndAreAlreadyFriends(name)
            AcceptOutcome.OWN_INVITE -> lang.texts.thatsYourOwnInviteLink
            AcceptOutcome.EXPIRED -> lang.texts.thisInviteHasExpiredAsk(name)
        } + (result.group?.takeIf { result.outcome == AcceptOutcome.JOINED || result.outcome == AcceptOutcome.ALREADY_FRIENDS }
            ?.let { lang.texts.youveJoined(it.name) } ?: "")
    }
}
