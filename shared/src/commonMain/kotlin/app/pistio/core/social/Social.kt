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

    fun removeFriend(id: String): SocialGraph =
        copy(friends = friends.filter { it.id != id }, groups = groups.map { g -> g.copy(memberIds = g.memberIds - id) })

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

    /** Group members who aren't my friends (the group view offers "Add friend" for them). */
    fun notFriends(group: SkiGroup, meId: String): List<GroupMember> =
        group.members.filter { it.id != meId && !isFriend(it.id) }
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
        }.substringBefore('?').substringBefore('#').trimEnd('/')
        return runCatching {
            val bytes = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL).decode(payload)
            json.decodeFromString(Invite.serializer(), bytes.decodeToString())
        }.getOrNull()?.takeIf { it.fromId.isNotBlank() && it.fromName.isNotBlank() }
    }

    /** The text sent with the link. */
    fun message(invite: Invite, link: String, lang: Lang): String {
        val g = invite.groupName
        if (invite.link && g != null) {
            return if (lang == Lang.RO) "Intră în gașca noastră de schi „$g” pe Pistio: ne vedem pe hartă când suntem pe aceeași pârtie și ne regăsim ușor.\n$link"
            else "Join our ski crew \"$g\" on Pistio: we'll see each other on the map at the same ski area and regroup easily.\n$link"
        }
        return if (lang == Lang.RO) {
            (if (g != null) "${invite.fromName} te-a invitat în grupul „$g” pe Pistio." else "${invite.fromName} te-a invitat să schiați împreună pe Pistio.") +
                " Deschide linkul și sunteți prieteni pe loc: vă vedeți pe hartă și vă regăsiți ușor pe munte.\n$link"
        } else {
            (if (g != null) "${invite.fromName} invited you to \"$g\" on Pistio." else "${invite.fromName} invited you to ski together on Pistio.") +
                " Open the link and you're friends straight away: see each other on the map and regroup easily.\n$link"
        }
    }

    /**
     * The invite opened on this phone but the server couldn't connect us (the link is from an older
     * app, expired, or the server is unreachable): what to tell the person instead.
     */
    fun notConnected(invite: Invite, error: String, lang: Lang): String {
        val ro = lang == Lang.RO
        val name = invite.fromName
        return when (error) {
            "expired", "unknown_invite" -> if (invite.link) (if (ro) "Linkul grupului nu mai funcționează. Cere unul nou." else "This group link no longer works. Ask for a new one.")
                else if (error == "expired") (if (ro) "Invitația a expirat. Cere o invitație nouă de la $name." else "This invite has expired. Ask $name for a new one.")
                else if (ro) "Invitația nu a putut fi confirmată. Roagă-l pe $name să actualizeze Pistio și să-ți trimită un link nou."
                else "Couldn't confirm this invite. Ask $name to update Pistio and send you a new link."
            else -> if (ro) "Nu am putut ajunge la server. Deschide linkul din nou când ai semnal." else "Couldn't reach Pistio. Open the link again when you have signal."
        }
    }

    /** What to show the person who just opened an invite. */
    fun welcome(result: AcceptResult, invite: Invite, lang: Lang): String {
        val ro = lang == Lang.RO
        val name = invite.fromName
        if (invite.link && result.group != null && result.outcome != AcceptOutcome.EXPIRED) {
            val g = result.group.name
            return if (result.outcome == AcceptOutcome.ALREADY_FRIENDS || result.outcome == AcceptOutcome.OWN_INVITE) {
                if (ro) "Ești deja în grupul „$g”." else "You're already in \"$g\"."
            } else if (ro) "Ai intrat în grupul „$g”. Vă vedeți pe hartă când sunteți la aceeași stațiune."
            else "You've joined \"$g\". You'll see each other on the map at the same ski area."
        }
        return when (result.outcome) {
            AcceptOutcome.JOINED -> if (ro) "Tu și $name sunteți acum prieteni." else "You and $name are now friends."
            AcceptOutcome.ALREADY_FRIENDS -> if (ro) "Tu și $name erați deja prieteni." else "You and $name are already friends."
            AcceptOutcome.OWN_INVITE -> if (ro) "Acesta e linkul tău de invitație. Trimite-l unui prieten." else "That's your own invite link. Send it to a friend."
            AcceptOutcome.EXPIRED -> if (ro) "Invitația a expirat. Cere o invitație nouă de la $name." else "This invite has expired. Ask $name for a new one."
        } + (result.group?.takeIf { result.outcome == AcceptOutcome.JOINED || result.outcome == AcceptOutcome.ALREADY_FRIENDS }
            ?.let { if (ro) " Ai intrat în grupul „${it.name}”." else " You've joined \"${it.name}\"." } ?: "")
    }
}
