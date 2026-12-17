package app.pistio.android.data

import app.pistio.core.social.startTrip

import app.pistio.core.PistioCore
import app.pistio.core.PistioJson
import app.pistio.core.Time
import app.pistio.core.i18n.Lang
import app.pistio.core.social.AcceptResult
import app.pistio.core.social.Alias
import app.pistio.core.social.AliasScope
import app.pistio.core.social.Invite
import app.pistio.core.social.InviteResult
import app.pistio.core.social.Invites
import app.pistio.core.social.SkiGroup
import app.pistio.core.social.SocialGraph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** What to tell someone who just opened an invite link. */
data class InviteWelcome(val invite: Invite, val result: AcceptResult, val text: String)

/**
 * Friends, groups, sent invites and lift/slope nicknames, kept on the device. A backend will deliver
 * the other side of an invite (the inviter learning that someone joined) and share group nicknames.
 */
class SocialRepository(dir: File) {
    private val graphFile = File(dir, "social.json")
    private val aliasFile = File(dir, "aliases.json")

    private val _graph = MutableStateFlow(read(graphFile) { PistioJson.decodeSocial(it) } ?: SocialGraph())
    val graph: StateFlow<SocialGraph> = _graph.asStateFlow()

    private val _aliases = MutableStateFlow(read(aliasFile) { PistioJson.decodeAliases(it) } ?: emptyList())
    val aliases: StateFlow<List<Alias>> = _aliases.asStateFlow()

    /** Set when an invite link was opened; the UI shows it once and clears it. */
    val welcome = MutableStateFlow<InviteWelcome?>(null)

    fun activeGroupIds(): List<String> = _graph.value.activeGroups(Time.now()).map { it.id }

    fun createInvite(meId: String, meName: String, group: SkiGroup?, resortId: String?): InviteResult =
        _graph.value.invite(meId, meName, group, resortId, Time.now()).also { save(it.graph) }

    /** Handles a link opened from a message. Returns false if it isn't an invite. */
    fun open(link: String, meId: String, lang: Lang): Boolean {
        val invite = Invites.parse(link) ?: return false
        val result = _graph.value.accept(invite, meId, Time.now())
        save(result.graph)
        welcome.value = InviteWelcome(invite, result, Invites.welcome(result, invite, lang))
        return true
    }

    fun newGroup(name: String, meId: String, endOfToday: Boolean) {
        val now = Time.now()
        val until = if (endOfToday) java.time.LocalDate.now().plusDays(1).atStartOfDay(java.time.ZoneId.systemDefault()).toEpochSecond().toDouble() else null
        save(_graph.value.newGroup(name, meId, now, until))
    }

    fun removeFriend(id: String) = save(_graph.value.removeFriend(id))

    /** A trip crew with these friends (from "Ana and George are here too"). */
    fun startTrip(name: String, meId: String, friendIds: List<String>) =
        save(_graph.value.startTrip(name, meId, friendIds, Time.now()))

    /** Testing and demos only: make someone a friend directly. */
    fun addFriendForDemo(id: String, name: String) {
        if (!_graph.value.isFriend(id)) save(_graph.value.copy(friends = _graph.value.friends + app.pistio.core.social.Friend(id, name, Time.now())))
    }

    fun leaveGroup(id: String) = save(_graph.value.leaveGroup(id))

    fun addAlias(resortId: String, wayId: String, phrase: String, scope: AliasScope, groupId: String?, meId: String, meName: String): Alias {
        val a = PistioCore.alias(resortId, wayId, phrase, scope, groupId, meId, meName, Time.now())
        val list = PistioCore.addAlias(_aliases.value, a)
        _aliases.value = list
        aliasFile.writeText(PistioJson.encodeAliases(list))
        return a
    }

    fun removeAlias(id: String) {
        val list = _aliases.value.filter { it.id != id }
        _aliases.value = list
        aliasFile.writeText(PistioJson.encodeAliases(list))
    }

    private fun save(g: SocialGraph) {
        _graph.value = g
        graphFile.writeText(PistioJson.encodeSocial(g))
    }

    private fun <T> read(f: File, decode: (String) -> T): T? =
        if (f.exists()) runCatching { decode(f.readText()) }.getOrNull() else null
}
