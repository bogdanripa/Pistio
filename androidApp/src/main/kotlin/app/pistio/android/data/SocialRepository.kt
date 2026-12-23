package app.pistio.android.data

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
import app.pistio.core.social.GroupMember
import app.pistio.core.social.SkiMode
import app.pistio.core.social.SkiModeState
import app.pistio.core.social.SocialGraph
import app.pistio.core.social.FriendRequest
import app.pistio.core.social.FriendRequestPrompt
import app.pistio.core.social.FriendRequests
import app.pistio.core.social.RequestPerson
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
    /** Called with every GET /api/social reply (quick messages ride along with it). */
    var onSocialReply: (String) -> Unit = {}
    private var synced = false

    private val _blocked = MutableStateFlow<List<RequestPerson>>(emptyList())
    /** People I blocked, as the server last said (the Friends tab lists them, to unblock). */
    val blocked: StateFlow<List<RequestPerson>> = _blocked.asStateFlow()
    private val aliasFile = File(dir, "aliases.json")

    private val _graph = MutableStateFlow(read(graphFile) { PistioJson.decodeSocial(it) } ?: SocialGraph())
    val graph: StateFlow<SocialGraph> = _graph.asStateFlow()

    private val _aliases = MutableStateFlow(read(aliasFile) { PistioJson.decodeAliases(it) } ?: emptyList())
    val aliases: StateFlow<List<Alias>> = _aliases.asStateFlow()

    /** Set when an invite link was opened; the UI shows it once and clears it. */
    val welcome = MutableStateFlow<InviteWelcome?>(null)

    private val requestsFile = File(dir, "requests.json")
    private val _requests = MutableStateFlow(
        if (FakeRequests.on()) FakeRequests.requests(Time.now())
        else read(requestsFile) { PistioJson.decodeFriendRequests(it) } ?: FriendRequests())
    /** Friend requests waiting for an answer: ones I got (Accept / Decline) and ones I sent ("Waiting for Sergiu"). */
    val requests: StateFlow<FriendRequests> = _requests.asStateFlow()
    /** Requests answered "Later" since the app last came to the front. */
    val putOff = MutableStateFlow<Set<String>>(emptySet())
    /** A line to show after answering a request ("You and Bogdan are now friends."). */
    val requestNote = MutableStateFlow<String?>(null)

    private fun saveRequests(r: FriendRequests) {
        _requests.value = r
        runCatching { requestsFile.writeText(PistioJson.encodeFriendRequests(r)) }
    }

    /** Friends, groups and requests from a reply to accept / decline / cancel. */
    private fun applyReply(raw: String) {
        server.stateOrNull(raw)?.let { save(_graph.value.withServer(it.friends, it.groups)) }
        saveRequests(PistioJson.decodeFriendRequests(raw))
    }

    /** "Bogdan wants to be your friend" → Accept / Decline. */
    fun answer(r: FriendRequest, accept: Boolean, lang: Lang) {
        app.pistio.android.Usage.tap("friend_request_answer", mapOf("accept" to accept))
        val name = r.from?.name.orEmpty()
        saveRequests(_requests.value.withoutIncoming(r.id))
        app.pistio.android.Diag.log("friends", if (accept) "request_accepted" else "request_declined")
        if (FakeRequests.on()) { if (accept) requestNote.value = FriendRequestPrompt.accepted(name, lang); return }
        scope.launch {
            try {
                val raw = server.answerFriendRequest(r.id, accept)
                withContext(Dispatchers.Main.immediate) {
                    applyReply(raw)
                    if (accept) requestNote.value = FriendRequestPrompt.accepted(name, lang)
                }
            } catch (e: Exception) {
                app.pistio.android.Diag.log("friends", "request_answer_failed", mapOf("status" to PistioServer.status(e)), "warn")
                sync(null)
            }
        }
    }

    /** "Sergiu accepted your friend request" was shown: not again, on any of my phones. */
    /** "Filip started skiing" notes already shown here (kept on this phone; no call to the server). */
    private val dayPrefs = java.io.File(dir, "friend-days-seen.txt")
    private val _seenFriendDays = MutableStateFlow(runCatching { dayPrefs.readLines().filter { it.isNotBlank() }.toSet() }.getOrDefault(emptySet()))
    val seenFriendDays: StateFlow<Set<String>> = _seenFriendDays.asStateFlow()

    fun friendDaysSeen(list: List<app.pistio.core.social.FriendSkiing>) {
        var seen = _seenFriendDays.value + list.map { it.id }
        // Only recent ones matter (the server keeps them 12 hours); don't let the list grow forever.
        if (seen.size > 50) seen = seen intersect _requests.value.skiing.map { it.id }.toSet()
        _seenFriendDays.value = seen
        app.pistio.android.Diag.log("friends", "friend_day_seen", mapOf("count" to list.size))
        if (!FakeRequests.on()) runCatching { dayPrefs.writeText(seen.joinToString("\n")) }
    }

    fun acceptedSeen(r: FriendRequest) {
        saveRequests(_requests.value.withoutAccepted(r.id))
        app.pistio.android.Diag.log("friends", "accepted_seen")
        if (FakeRequests.on()) return
        scope.launch { runCatching { server.seenAcceptedRequest(r.id) } }
    }

    /** The sender takes a request back ("Waiting for Sergiu" → Cancel). */
    fun cancel(r: FriendRequest) {
        saveRequests(_requests.value.withoutOutgoing(r.id))
        app.pistio.android.Diag.log("friends", "request_cancelled")
        if (FakeRequests.on()) return
        scope.launch { runCatching { server.cancelFriendRequest(r.id) }.getOrNull()?.let { raw -> withContext(Dispatchers.Main.immediate) { applyReply(raw) } } }
    }

    /** Sends a request to someone from "people you skied near" or by exact email; returns (ok, what to tell the sender). */
    suspend fun sendRequest(toId: String?, email: String?, typed: String, lang: Lang): Pair<Boolean, String> = try {
        val (reply, raw) = server.sendFriendRequest(toId, email)
        app.pistio.android.Diag.log("friends", "request_sent", mapOf("via" to (if (email != null) "email" else "nearby"), "status" to reply.status))
        withContext(Dispatchers.Main.immediate) {
            reply.request?.takeIf { reply.status == "sent" }?.let { saveRequests(_requests.value.withOutgoing(it)) }
            if (reply.status == "accepted") applyReply(raw)
        }
        (reply.status != "no_match") to FriendRequestPrompt.sendResult(reply, typed, lang)
    } catch (e: Exception) {
        val status = PistioServer.status(e)
        app.pistio.android.Diag.log("friends", "request_send_failed", mapOf("status" to status), "warn")
        false to if (status == 429) (lang.texts.tooManyRequestsTryAgain)
            else (lang.texts.couldntReachPistioTryAgain)
    }

    fun activeGroupIds(): List<String> = _graph.value.activeGroups(Time.now()).map { it.id }

    fun createInvite(meId: String, meName: String, group: SkiGroup?, resortId: String?): InviteResult =
        app.pistio.android.Usage.tap("invite_create", mapOf("group" to (group != null))).let { createInviteNow(meId, meName, group, resortId) }

    private fun createInviteNow(meId: String, meName: String, group: SkiGroup?, resortId: String?): InviteResult =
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
            for (i in _graph.value.sentInvites.filter { it.expiresAt > now }) if (i in _graph.value.sentInvites) runCatching { server.registerInvite(i) }
            for (g in _graph.value.groups.filter { it.pending }) pushGroup(g.id)
            val (st, reqs, raw) = server.socialAndRequests()
            withContext(Dispatchers.Main.immediate) {
                val known = _graph.value.friends.map { it.id }.toSet()
                save(_graph.value.withServer(st.friends, st.groups))
                if (!FakeRequests.on()) {
                    val newIn = reqs.incoming.filter { r -> _requests.value.incoming.none { it.id == r.id } }
                    if (synced && newIn.isNotEmpty()) app.pistio.android.Diag.log("friends", "request_received", mapOf("count" to newIn.size))
                    saveRequests(reqs)
                }
                // Friends from an accepted request get "Sergiu accepted your friend request" in the app instead.
                val fresh = st.friends.filter { it.id !in known && it.viaInvite != "request" }
                // The first sync after launch only catches up (no "new friend" for everyone already there).
                if (synced && fresh.isNotEmpty()) onNewFriends(fresh)
                synced = true
                PistioJson.decodeBlocked(raw)?.let { _blocked.value = it }
                onSocialReply(raw)
            }
        }
    }

    /**
     * Signed out: friends, groups, invites and requests go from this phone (the server has them for the next sign-in).
     * Lift and slope nicknames stay: only this phone has them, and they work only for the account that made them.
     */
    fun clear() {
        _graph.value = SocialGraph()
        if (!FakeRequests.on()) _requests.value = FriendRequests()
        _blocked.value = emptyList()
        _seenFriendDays.value = emptySet()
        _mode.value = SkiModeState()
        putOff.value = emptySet()
        welcome.value = null
        requestNote.value = null
        groupNote.value = null
        synced = false
        listOf(graphFile, requestsFile, dayPrefs, modeFile).forEach { it.delete() }
    }

    /** Friends and groups straight from a server reply (e.g. after shaking phones together). */
    fun apply(st: PistioServer.SocialState) = save(_graph.value.withServer(st.friends, st.groups))

    // Groups

    private val modeFile = File(dir, "skimode.txt")
    private val _mode = MutableStateFlow(readMode())
    /** Friends mode or one group (see SkiMode), kept on this phone across days. */
    val mode: StateFlow<SkiModeState> = _mode.asStateFlow()
    /** What a group action last said ("Couldn't reach Pistio…"). */
    val groupNote = MutableStateFlow<String?>(null)

    private fun readMode(): SkiModeState = runCatching {
        val (id, at) = modeFile.readText().split('\n')
        SkiModeState(id.ifBlank { null }, at.toDouble())
    }.getOrDefault(SkiModeState())

    private fun saveMode(m: SkiModeState) {
        _mode.value = m
        runCatching { modeFile.writeText("${m.groupId.orEmpty()}\n${m.lastActiveAt}") }
    }

    /** The group I'm skiing with (group mode), or null for friends mode. */
    fun skiGroup(): SkiGroup? = SkiMode.group(_graph.value, _mode.value, Time.now())

    /** "Friends nearby" (null) or a group. */
    fun choose(groupId: String?) {
        app.pistio.android.Diag.log("friends", "mode", mapOf("group" to (groupId != null)))
        saveMode(SkiMode.choose(groupId, Time.now()))
    }

    /** Recording: group mode stays on (three days without skiing turn it off). */
    fun skied() {
        val now = Time.now()
        val current = SkiMode.current(_graph.value, _mode.value, now)
        if (current.groupId != null && now - current.lastActiveAt <= 600) return
        if (current != _mode.value || current.groupId != null) saveMode(SkiMode.skied(current, now))
    }

    /** Everyone I can message: friends, and people in a group with me. */
    fun linkedIds(): Set<String> =
        _graph.value.friends.map { it.id }.toSet() + _graph.value.activeGroups(Time.now()).flatMap { it.memberIds }

    /** A friend or someone in one of my groups, with their name and photo. */
    fun person(id: String): GroupMember? {
        _graph.value.friends.firstOrNull { it.id == id }?.let { return GroupMember(it.id, it.name, it.picture) }
        return _graph.value.groups.firstNotNullOfOrNull { g -> g.members.firstOrNull { it.id == id } }
    }

    /** A lasting group with some of my friends. Made on the phone first, so it works offline. */
    fun createGroup(name: String, friendIds: List<String>, meId: String, meName: String, activate: Boolean = false): String {
        app.pistio.android.Usage.tap("group_create", mapOf("members" to friendIds.size, "activate" to activate))
        val id = java.util.UUID.randomUUID().toString()
        save(_graph.value.createGroup(id, name, meId, meName, friendIds, Time.now()))
        if (activate) choose(id)
        app.pistio.android.Diag.log("friends", "group_created", mapOf("members" to friendIds.size))
        scope.launch { pushGroup(id) }
        return id
    }

    private suspend fun pushGroup(id: String) {
        val g = _graph.value.groups.firstOrNull { it.id == id }?.takeIf { it.pending } ?: return
        if (!server.hasSession) return
        runCatching { server.createGroup(g.id, g.name, g.memberIds) }.onSuccess { st ->
            withContext(Dispatchers.Main.immediate) { save(_graph.value.withServer(st.friends, st.groups)) }
        }
    }

    private fun groupCall(lang: Lang, block: suspend () -> PistioServer.SocialState) {
        scope.launch {
            runCatching { block() }.onSuccess { st -> withContext(Dispatchers.Main.immediate) { save(_graph.value.withServer(st.friends, st.groups)) } }
                .onFailure { groupNote.value = offline(lang) }
        }
    }

    fun addMembers(group: SkiGroup, friendIds: List<String>, lang: Lang) {
        if (friendIds.isNotEmpty()) groupCall(lang) { server.addGroupMembers(group.id, friendIds) }
    }

    fun removeMember(group: SkiGroup, userId: String, lang: Lang) = groupCall(lang) { server.removeGroupMember(group.id, userId) }

    fun rename(group: SkiGroup, name: String, lang: Lang) = groupCall(lang) { server.renameGroup(group.id, name) }

    /** The text to share (a WhatsApp group, say): the group's link with a line about it. Null offline. */
    suspend fun groupLinkMessage(group: SkiGroup, reset: Boolean = false, lang: Lang): String? {
        if (group.pending) pushGroup(group.id)
        return runCatching { server.groupLink(group.id, reset) }.map { inv ->
            app.pistio.android.Diag.log("friends", if (reset) "group_link_reset" else "group_link_shared")
            Invites.message(inv, Invites.link(inv), lang)
        }.getOrElse { groupNote.value = offline(lang); null }
    }

    fun turnOffLink(group: SkiGroup, lang: Lang) {
        scope.launch {
            groupNote.value = runCatching { server.turnOffGroupLink(group.id) }
                .fold({ lang.texts.theGroupLinkIsOff }, { offline(lang) })
        }
    }

    /** Screenshots, debug builds only (`setprop debug.pistio.demogroup 1`): a group with a member who isn't a friend. Never sent. */
    fun debugGroup(meId: String, meName: String) {
        if (!app.pistio.android.BuildConfig.DEBUG) return
        val t = Time.now()
        // `setprop debug.pistio.longnames 1` (LongNamesTest): the longest names people really have, to catch cut-off text.
        val long = runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "debug.pistio.longnames") as String == "1"
        }.getOrDefault(false)
        val ana = if (long) "Alexandru-Constantin Popescu-Ionescu" else "Ana"
        val mihai = if (long) "Maria-Magdalena Constantinescu-Dumitrescu" else "Mihai"
        val george = if (long) "Hans-Christoph Oberhollenzer-Kirchmair" else "George"
        val members = listOf(GroupMember(meId, meName), GroupMember("demo-ana", ana), GroupMember("demo-mihai", mihai), GroupMember("demo-george", george))
        _graph.value = SocialGraph(
            friends = listOf(app.pistio.core.social.Friend("demo-ana", ana, t - 40 * 86400), app.pistio.core.social.Friend("demo-mihai", mihai, t - 300 * 86400)),
            groups = listOf(SkiGroup("demo-group", if (long) "Mayrhofen Hippach Freeride Crew 2026" else "Madonna crew", meId, members.map { it.id },
                t - 3 * 86400, null, members, hasLink = true)))
        _mode.value = SkiModeState("demo-group", t)
        _blocked.value = listOf(RequestPerson("demo-blocked", "Vlad"))
    }

    private fun offline(lang: Lang) =
        lang.texts.couldntReachPistioTryAgain

    fun removeFriend(id: String) {
        app.pistio.android.Usage.tap("friend_remove", emptyMap())
        save(_graph.value.removeFriend(id))
        scope.launch { runCatching { server.removeFriend(id) } }
    }

    /** Block [person] on the server, then here. False when the server couldn't be reached (nothing changes then). */
    suspend fun block(person: RequestPerson): Boolean = blockCall("block", person) { server.block(person.id) }.also { ok ->
        if (ok) withContext(Dispatchers.Main.immediate) { save(_graph.value.removeFriend(person.id)) }
    }

    /** Takes the block back. It doesn't make us friends again. */
    suspend fun unblock(person: RequestPerson): Boolean = blockCall("unblock", person) { server.unblock(person.id) }

    private suspend fun blockCall(what: String, person: RequestPerson, call: suspend () -> String): Boolean {
        app.pistio.android.Usage.tap("friend_$what")
        // Demo friends live on this phone only.
        if (person.id.startsWith("demo-")) {
            _blocked.value = _blocked.value.filter { it.id != person.id } + (if (what == "block") listOf(person) else emptyList())
            return true
        }
        return try {
            PistioJson.decodeBlocked(call())?.let { _blocked.value = it }
            app.pistio.android.Diag.log("friends", "${what}ed")
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            app.pistio.android.Diag.log("friends", "${what}_failed", mapOf("status" to PistioServer.status(e)), "warn")
            false
        }
    }

    /** Report what [userId] typed to me. False when the server couldn't be reached. */
    suspend fun reportMessages(userId: String): Boolean {
        app.pistio.android.Usage.tap("friend_report")
        if (userId.startsWith("demo-")) return true
        return try {
            server.reportMessages(app.pistio.core.social.QuickMessages.newId(), userId)
            app.pistio.android.Diag.log("messages", "reported")
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            app.pistio.android.Diag.log("messages", "report_failed", mapOf("status" to PistioServer.status(e)), "warn")
            false
        }
    }

    /** Testing and demos only: make someone a friend directly. */
    fun addFriendForDemo(id: String, name: String) {
        if (!_graph.value.isFriend(id)) save(_graph.value.copy(friends = _graph.value.friends + app.pistio.core.social.Friend(id, name, Time.now())))
    }

    fun leaveGroup(id: String) {
        app.pistio.android.Usage.tap("group_leave", emptyMap())
        if (_mode.value.groupId == id) choose(null)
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

/**
 * Debug builds only, for screenshots: `adb shell setprop debug.pistio.fakerequests 1` shows one request
 * in ("Bogdan") and one out ("Sergiu") without the server. Never in release builds.
 */
object FakeRequests {
    fun on(): Boolean = app.pistio.android.BuildConfig.DEBUG && runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
            .invoke(null, "debug.pistio.fakerequests") as String == "1"
    }.getOrDefault(false)

    fun requests(now: Double) = FriendRequests(
        incoming = listOf(FriendRequest("fake-in", from = RequestPerson("fake:bogdan", "Bogdan"), createdAt = now - 600)),
        outgoing = listOf(FriendRequest("fake-out", to = RequestPerson("fake:sergiu", "Sergiu"), createdAt = now - 300)),
        accepted = listOf(FriendRequest("fake-ok", to = RequestPerson("fake:ana", "Ana"), createdAt = now - 60)),
        skiing = listOf(
            app.pistio.core.social.FriendSkiing("fake-day1", "fake:filip", "Filip", "Madonna di Campiglio", now - 120),
            app.pistio.core.social.FriendSkiing("fake-day2", "fake:daniel", "Daniel", "Madonna di Campiglio", now - 60)),
    )
}
