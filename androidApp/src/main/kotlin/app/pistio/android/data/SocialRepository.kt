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
import app.pistio.core.social.SkiModeState
import app.pistio.core.social.SocialBook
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
 * friends on both phones, and the server's friend list wins on every sync. What changes and when is
 * decided in the shared [SocialBook]; here are the files, the calls and what the screens watch. Main thread.
 */
class SocialRepository(dir: File, private val server: PistioServer, private val scope: CoroutineScope) {
    private val graphFile = File(dir, "social.json")
    private val requestsFile = File(dir, "requests.json")
    private val dayPrefs = File(dir, "friend-days-seen.txt")
    private val modeFile = File(dir, "skimode.txt")

    private val book: SocialBook = SocialBook(text(graphFile), text(requestsFile),
        text(dayPrefs)?.lines()?.filter { it.isNotBlank() }?.toSet().orEmpty(), readMode(),
        if (FakeRequests.on()) FakeRequests.requests(Time.now()) else null) { changed(it) }

    /** Saved and shown. */
    private fun changed(part: SocialBook.Part) {
        when (part) {
            SocialBook.Part.GRAPH -> { _graph.value = book.graph; write(graphFile, book.graphJson) }
            SocialBook.Part.REQUESTS -> { _requests.value = book.requests; write(requestsFile, book.requestsJson) }
            SocialBook.Part.SEEN_DAYS -> {
                _seenFriendDays.value = book.seenDays
                if (!FakeRequests.on()) write(dayPrefs, book.seenDays.takeIf { it.isNotEmpty() }?.joinToString("\n"))
            }
            SocialBook.Part.MODE -> { _mode.value = book.mode; write(modeFile, "${book.mode.groupId.orEmpty()}\n${book.mode.lastActiveAt}") }
            SocialBook.Part.BLOCKED -> _blocked.value = book.blocked
        }
    }

    private fun text(f: File): String? = if (f.exists()) runCatching { f.readText() }.getOrNull() else null

    private fun write(f: File, text: String?) {
        runCatching { if (text == null) f.delete() else f.writeText(text) }
            .onFailure { app.pistio.android.Diag.error("friends", "save_failed", it, mapOf("file" to f.name)) }
    }

    /** Called with friends who appeared in a sync (someone opened my invite on their phone). */
    var onNewFriends: (List<app.pistio.core.social.Friend>) -> Unit = {}
    /** Called with every GET /api/social reply (quick messages ride along with it). */
    var onSocialReply: (String) -> Unit = {}

    private val _blocked = MutableStateFlow<List<RequestPerson>>(emptyList())
    /** People I blocked, as the server last said (the Friends tab lists them, to unblock). */
    val blocked: StateFlow<List<RequestPerson>> = _blocked.asStateFlow()
    private val aliasFile = File(dir, "aliases.json")

    private val _graph = MutableStateFlow(book.graph)
    val graph: StateFlow<SocialGraph> = _graph.asStateFlow()

    private val _aliases = MutableStateFlow(
        text(aliasFile)?.let { runCatching { PistioJson.decodeAliases(it) }.getOrNull() } ?: emptyList())
    val aliases: StateFlow<List<Alias>> = _aliases.asStateFlow()

    /** Set when an invite link was opened; the UI shows it once and clears it. */
    val welcome = MutableStateFlow<InviteWelcome?>(null)

    private val _requests = MutableStateFlow(book.requests)
    /** Friend requests waiting for an answer: ones I got (Accept / Decline) and ones I sent ("Waiting for Sergiu"). */
    val requests: StateFlow<FriendRequests> = _requests.asStateFlow()
    /** Requests answered "Later" since the app last came to the front. */
    val putOff = MutableStateFlow<Set<String>>(emptySet())
    /** A line to show after answering a request ("You and Bogdan are now friends."). */
    val requestNote = MutableStateFlow<String?>(null)

    /** "Bogdan wants to be your friend" → Accept / Decline. */
    fun answer(r: FriendRequest, accept: Boolean, lang: Lang) {
        app.pistio.android.Usage.tap("friend_request_answer", mapOf("accept" to accept))
        val name = r.from?.name.orEmpty()
        book.answered(r)
        app.pistio.android.Diag.log("friends", if (accept) "request_accepted" else "request_declined")
        if (FakeRequests.on()) { if (accept) requestNote.value = FriendRequestPrompt.accepted(name, lang); return }
        val account = book.account
        scope.launch {
            try {
                book.reply(server.answerFriendRequest(r.id, accept), account)
                if (accept && account == book.account) requestNote.value = FriendRequestPrompt.accepted(name, lang)
            } catch (e: Exception) {
                app.pistio.android.Diag.log("friends", "request_answer_failed", mapOf("status" to PistioServer.status(e)), "warn")
                sync(null)
            }
        }
    }

    /** "Filip started skiing" notes already shown here (kept on this phone; no call to the server). */
    private val _seenFriendDays = MutableStateFlow(book.seenDays)
    val seenFriendDays: StateFlow<Set<String>> = _seenFriendDays.asStateFlow()

    fun friendDaysSeen(list: List<app.pistio.core.social.FriendSkiing>) {
        book.daysSeen(list)
        app.pistio.android.Diag.log("friends", "friend_day_seen", mapOf("count" to list.size))
    }

    /** "Sergiu accepted your friend request" was shown: not again, on any of my phones. */
    fun acceptedSeen(r: FriendRequest) {
        book.acceptedSeen(r)
        app.pistio.android.Diag.log("friends", "accepted_seen")
        if (FakeRequests.on()) return
        scope.launch { runCatching { server.seenAcceptedRequest(r.id) } }
    }

    /** The sender takes a request back ("Waiting for Sergiu" → Cancel). */
    fun cancel(r: FriendRequest) {
        book.cancelled(r)
        app.pistio.android.Diag.log("friends", "request_cancelled")
        if (FakeRequests.on()) return
        val account = book.account
        scope.launch { runCatching { server.cancelFriendRequest(r.id) }.getOrNull()?.let { book.reply(it, account) } }
    }

    /** Sends a request to someone from "people you skied near" or by exact email; returns (ok, what to tell the sender). */
    suspend fun sendRequest(toId: String?, email: String?, typed: String, lang: Lang): Pair<Boolean, String> = try {
        val account = book.account
        val (reply, raw) = server.sendFriendRequest(toId, email)
        app.pistio.android.Diag.log("friends", "request_sent", mapOf("via" to (if (email != null) "email" else "nearby"), "status" to reply.status))
        withContext(Dispatchers.Main.immediate) { book.sent(reply, raw, account) }
        (reply.status != "no_match") to FriendRequestPrompt.sendResult(reply, typed, lang)
    } catch (e: Exception) {
        val status = PistioServer.status(e)
        app.pistio.android.Diag.log("friends", "request_send_failed", mapOf("status" to status), "warn")
        false to if (status == 429) (lang.texts.tooManyRequestsTryAgain)
            else (lang.texts.couldntReachPistioTryAgain)
    }

    fun activeGroupIds(): List<String> = book.activeGroups(Time.now()).map { it.id }

    fun createInvite(meId: String, meName: String, group: SkiGroup?, resortId: String?): InviteResult =
        app.pistio.android.Usage.tap("invite_create", mapOf("group" to (group != null))).let { createInviteNow(meId, meName, group, resortId) }

    private fun createInviteNow(meId: String, meName: String, group: SkiGroup?, resortId: String?): InviteResult =
        book.invite(meId, meName, group, resortId, Time.now()).also { r ->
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
            if (!local) book.acceptedHere(result)
            welcome.value = InviteWelcome(invite, result, Invites.welcome(result, invite, lang))
            return true
        }
        val account = book.account
        scope.launch {
            val said = try {
                val st = server.accept(invite.id)
                book.server(st.friends, st.groups, account)
                InviteWelcome(invite, result, Invites.welcome(result, invite, lang))
            } catch (e: Exception) {
                InviteWelcome(invite, result, Invites.notConnected(invite, (e as? PistioServer.Error)?.code ?: "offline", lang), connected = false)
            }
            if (account == book.account) welcome.value = said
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
            for (i in book.openInvites(Time.now())) if (i in book.graph.sentInvites) runCatching { server.registerInvite(i) }
            for (g in book.pendingGroups) pushGroup(g.id)
            val account = book.account
            val raw = server.socialSync()
            withContext(Dispatchers.Main.immediate) {
                val got = book.sync(raw, account) ?: return@withContext
                if (got.newRequests > 0) app.pistio.android.Diag.log("friends", "request_received", mapOf("count" to got.newRequests))
                if (got.newFriends.isNotEmpty()) onNewFriends(got.newFriends)
                onSocialReply(raw)
            }
        }
    }

    /**
     * Signed out: friends, groups, invites and requests go from this phone (the server has them for the next sign-in).
     * Lift and slope nicknames stay: only this phone has them, and they work only for the account that made them.
     */
    fun clear() {
        book.clear()
        putOff.value = emptySet()
        welcome.value = null
        requestNote.value = null
        groupNote.value = null
    }

    /** Friends and groups straight from a server reply (e.g. after shaking phones together). */
    fun apply(st: SocialGraph) = book.server(st.friends, st.groups, book.account)

    // Groups

    private val _mode = MutableStateFlow(book.mode)
    /** Friends mode or one group (see SkiMode), kept on this phone across days. */
    val mode: StateFlow<SkiModeState> = _mode.asStateFlow()
    /** What a group action last said ("Couldn't reach Pistio…"). */
    val groupNote = MutableStateFlow<String?>(null)

    private fun readMode(): SkiModeState = runCatching {
        val (id, at) = modeFile.readText().split('\n')
        SkiModeState(id.ifBlank { null }, at.toDouble())
    }.getOrDefault(SkiModeState())

    /** The group I'm skiing with (group mode), or null for friends mode. */
    fun skiGroup(): SkiGroup? = book.skiGroup(Time.now())

    /** "Friends nearby" (null) or a group. */
    fun choose(groupId: String?) {
        app.pistio.android.Diag.log("friends", "mode", mapOf("group" to (groupId != null)))
        book.choose(groupId, Time.now())
    }

    /** Recording: group mode stays on (three days without skiing turn it off). */
    fun skied() = book.skied(Time.now())

    /** Everyone I can message: friends, and people in a group with me. */
    fun linkedIds(): Set<String> = book.linkedIds(Time.now())

    /** A friend or someone in one of my groups, with their name and photo. */
    fun person(id: String): GroupMember? = book.person(id)

    /** A lasting group with some of my friends. Made on the phone first, so it works offline. */
    fun createGroup(name: String, friendIds: List<String>, meId: String, meName: String, activate: Boolean = false): String {
        app.pistio.android.Usage.tap("group_create", mapOf("members" to friendIds.size, "activate" to activate))
        val id = java.util.UUID.randomUUID().toString()
        book.createGroup(id, name, meId, meName, friendIds, Time.now())
        if (activate) choose(id)
        app.pistio.android.Diag.log("friends", "group_created", mapOf("members" to friendIds.size))
        scope.launch { pushGroup(id) }
        return id
    }

    private suspend fun pushGroup(id: String) {
        val g = book.pendingGroup(id) ?: return
        if (!server.hasSession) return
        val account = book.account
        runCatching { server.createGroup(g.id, g.name, g.memberIds) }.onSuccess { st ->
            withContext(Dispatchers.Main.immediate) { book.server(st.friends, st.groups, account) }
        }
    }

    private fun groupCall(lang: Lang, block: suspend () -> SocialGraph) {
        val account = book.account
        scope.launch {
            runCatching { block() }.onSuccess { st -> book.server(st.friends, st.groups, account) }
                .onFailure { if (account == book.account) groupNote.value = offline(lang) }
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

    /** Ad pictures only ([DemoSwitch.reel]): these friends and their crew. Never sent. */
    @androidx.annotation.VisibleForTesting
    fun showForPictures(graph: SocialGraph, mode: SkiModeState) {
        if (!DemoSwitch.reel) return
        book.demo(graph, mode, emptyList())
        _graph.value = book.graph
        _mode.value = book.mode
        _blocked.value = book.blocked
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
        book.demo(SocialGraph(
            friends = listOf(app.pistio.core.social.Friend("demo-ana", ana, t - 40 * 86400), app.pistio.core.social.Friend("demo-mihai", mihai, t - 300 * 86400)),
            groups = listOf(SkiGroup("demo-group", if (long) "Mayrhofen Hippach Freeride Crew 2026" else "Madonna crew", meId, members.map { it.id },
                t - 3 * 86400, null, members, hasLink = true))), SkiModeState("demo-group", t), listOf(RequestPerson("demo-blocked", "Vlad")))
        _graph.value = book.graph
        _mode.value = book.mode
        _blocked.value = book.blocked
    }

    private fun offline(lang: Lang) =
        lang.texts.couldntReachPistioTryAgain

    fun removeFriend(id: String) {
        app.pistio.android.Usage.tap("friend_remove", emptyMap())
        book.removeFriend(id)
        scope.launch { runCatching { server.removeFriend(id) } }
    }

    /** Block [person] on the server, then here. False when the server couldn't be reached (nothing changes then). */
    suspend fun block(person: RequestPerson): Boolean = blockCall("block", person) { server.block(person.id) }.also { ok ->
        if (ok) withContext(Dispatchers.Main.immediate) { book.removeFriend(person.id) }
    }

    /** Takes the block back. It doesn't make us friends again. */
    suspend fun unblock(person: RequestPerson): Boolean = blockCall("unblock", person) { server.unblock(person.id) }

    private suspend fun blockCall(what: String, person: RequestPerson, call: suspend () -> String): Boolean {
        app.pistio.android.Usage.tap("friend_$what")
        // Demo friends live on this phone only.
        if (book.isDemo(person.id)) {
            book.blockDemo(person, what == "block")
            return true
        }
        val account = book.account
        return try {
            val raw = call()
            withContext(Dispatchers.Main.immediate) { book.blockedReply(raw, account) }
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
        if (book.isDemo(userId)) return true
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
        if (!book.graph.isFriend(id)) book.server(book.graph.friends + app.pistio.core.social.Friend(id, name, Time.now()), book.graph.groups, book.account)
    }

    fun leaveGroup(id: String) {
        app.pistio.android.Usage.tap("group_leave", emptyMap())
        book.leaveGroup(id, Time.now())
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

    fun requests(now: Double) = if (DemoSwitch.reel) FriendRequests(skiing = listOf("Emma" to 120, "Jack" to 60).map { (name, ago) ->
        // Ad pictures: nobody asks anything, two of the crew have just started skiing.
        app.pistio.core.social.FriendSkiing("reel-$name", "demo-${name.lowercase()}", name, DemoSwitch.reelTown, now - ago)
    }) else FriendRequests(
        incoming = listOf(FriendRequest("fake-in", from = RequestPerson("fake:bogdan", "Bogdan"), createdAt = now - 600)),
        outgoing = listOf(FriendRequest("fake-out", to = RequestPerson("fake:sergiu", "Sergiu"), createdAt = now - 300)),
        accepted = listOf(FriendRequest("fake-ok", to = RequestPerson("fake:ana", "Ana"), createdAt = now - 60)),
        skiing = listOf(
            app.pistio.core.social.FriendSkiing("fake-day1", "fake:filip", "Filip", "Madonna di Campiglio", now - 120),
            app.pistio.core.social.FriendSkiing("fake-day2", "fake:daniel", "Daniel", "Madonna di Campiglio", now - 60)),
    )
}
