package app.pistio.android.data

import app.pistio.core.social.startTrip

import app.pistio.core.PistioCore
import app.pistio.core.PistioJson
import app.pistio.core.Time
import app.pistio.core.i18n.Lang
import app.pistio.core.social.AcceptOutcome
import app.pistio.core.social.AcceptResult
import app.pistio.core.social.Alias
import app.pistio.core.social.AliasScope
import app.pistio.core.social.Invite
import app.pistio.core.social.InviteResult
import app.pistio.core.social.Invites
import app.pistio.core.social.SkiGroup
import app.pistio.core.social.SocialGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** What to tell someone who just opened an invite link. */
data class InviteWelcome(val invite: Invite, val result: AcceptResult, val text: String, val connected: Boolean = true)

/**
 * Friends, groups, sent invites and lift/slope nicknames, kept on the device and synced with the
 * friends server ([PistioServer]): invites I send are registered there, opening one makes us
 * friends on both phones, and the server's friend list wins on every sync.
 */
class SocialRepository(dir: File, private val server: PistioServer, private val scope: CoroutineScope) {
    private val graphFile = File(dir, "social.json")

    /** Called with friends who appeared in a sync (someone opened my invite on their phone). */
    var onNewFriends: (List<app.pistio.core.social.Friend>) -> Unit = {}
    private var synced = false
    private val aliasFile = File(dir, "aliases.json")

    private val _graph = MutableStateFlow(read(graphFile) { PistioJson.decodeSocial(it) } ?: SocialGraph())
    val graph: StateFlow<SocialGraph> = _graph.asStateFlow()

    private val _aliases = MutableStateFlow(read(aliasFile) { PistioJson.decodeAliases(it) } ?: emptyList())
    val aliases: StateFlow<List<Alias>> = _aliases.asStateFlow()

    /** Set when an invite link was opened; the UI shows it once and clears it. */
    val welcome = MutableStateFlow<InviteWelcome?>(null)

    fun activeGroupIds(): List<String> = _graph.value.activeGroups(Time.now()).map { it.id }

    fun createInvite(meId: String, meName: String, group: SkiGroup?, resortId: String?): InviteResult =
        _graph.value.invite(meId, meName, group, resortId, Time.now()).also { r ->
            save(r.graph)
            // Registered before the friend can open it (they need a moment to tap the link).
            scope.launch { runCatching { server.registerInvite(r.invite) } }
        }

    /** Handles a link opened from a message. Returns false if it isn't an invite. */
    fun open(link: String, meId: String, lang: Lang): Boolean {
        app.pistio.android.Diag.log("invite", "opened")
        val invite = Invites.parse(link) ?: return false
        val result = _graph.value.accept(invite, meId, Time.now())
        val local = result.outcome == AcceptOutcome.OWN_INVITE || result.outcome == AcceptOutcome.EXPIRED
        if (local || !server.hasSession) {
            // Nothing to ask the server (or no session yet, e.g. a guest): keep it on this phone.
            if (!local) save(result.graph)
            welcome.value = InviteWelcome(invite, result, Invites.welcome(result, invite, lang))
            return true
        }
        scope.launch {
            welcome.value = try {
                val st = server.accept(invite.id)
                save(_graph.value.withServer(st.friends, st.groups))
                InviteWelcome(invite, result, Invites.welcome(result, invite, lang))
            } catch (e: Exception) {
                InviteWelcome(invite, result, Invites.notConnected(invite, (e as? PistioServer.Error)?.code ?: "offline", lang), connected = false)
            }
        }
        return true
    }

    /**
     * Pulls friends and groups from the server and re-registers my open invites (in case one was
     * made offline). Cheap; called at launch, when the Friends tab opens and every few minutes.
     */
    suspend fun sync(meName: String?) {
        if (!server.hasSession) return
        runCatching {
            if (meName != null) server.setName(meName)
            val now = Time.now()
            for (i in _graph.value.sentInvites.filter { it.expiresAt > now }) runCatching { server.registerInvite(i) }
            val st = server.social()
            withContext(Dispatchers.Main) {
                val known = _graph.value.friends.map { it.id }.toSet()
                save(_graph.value.withServer(st.friends, st.groups))
                val fresh = st.friends.filter { it.id !in known }
                // The first sync after launch only catches up (no "new friend" for everyone already there).
                if (synced && fresh.isNotEmpty()) onNewFriends(fresh)
                synced = true
            }
        }
    }

    /** Friends and groups straight from a server reply (e.g. after shaking phones together). */
    fun apply(st: PistioServer.SocialState) = save(_graph.value.withServer(st.friends, st.groups))

    fun newGroup(name: String, meId: String, endOfToday: Boolean) {
        val now = Time.now()
        val until = if (endOfToday) java.time.LocalDate.now().plusDays(1).atStartOfDay(java.time.ZoneId.systemDefault()).toEpochSecond().toDouble() else null
        save(_graph.value.newGroup(name, meId, now, until))
    }

    fun removeFriend(id: String) {
        save(_graph.value.removeFriend(id))
        scope.launch { runCatching { server.removeFriend(id) } }
    }

    /** A trip crew with these friends (from "Ana and George are here too"). */
    fun startTrip(name: String, meId: String, friendIds: List<String>) =
        save(_graph.value.startTrip(name, meId, friendIds, Time.now()))

    /** Testing and demos only: make someone a friend directly. */
    fun addFriendForDemo(id: String, name: String) {
        if (!_graph.value.isFriend(id)) save(_graph.value.copy(friends = _graph.value.friends + app.pistio.core.social.Friend(id, name, Time.now())))
    }

    fun leaveGroup(id: String) {
        save(_graph.value.leaveGroup(id))
        scope.launch { runCatching { server.leaveGroup(id) } }
    }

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
