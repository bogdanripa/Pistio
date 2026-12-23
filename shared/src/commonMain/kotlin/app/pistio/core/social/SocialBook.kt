package app.pistio.core.social

import app.pistio.core.PistioJson

/**
 * My friends, groups, friend requests, blocks and the group I ski with, as this phone knows them: every change to
 * them, for both phones. The phones do the server calls, the files and the screens.
 *
 * A server call takes [account] when it starts and hands it back with the answer: after a sign-out the answer is
 * dropped, so nobody's friends come back to a phone that forgot them. Not thread-safe: main thread only.
 */
class SocialBook(
    graph: String?,
    requests: String?,
    seenDays: Set<String>,
    mode: SkiModeState,
    /** Made-up requests for screenshots: shown, never saved and never replaced by the server's. */
    private val madeUp: FriendRequests?,
    /** Called after each change, to save that part and show it. */
    private val changed: (Part) -> Unit,
) {
    enum class Part { GRAPH, REQUESTS, SEEN_DAYS, MODE, BLOCKED }

    /** What a sync brought: [newFriends] to tell the skier about, and how many new requests (for the log). */
    data class Synced(val newFriends: List<Friend>, val newRequests: Int)

    var graph: SocialGraph = graph?.let { runCatching { PistioJson.decodeSocial(it) }.getOrNull() } ?: SocialGraph()
        private set
    var requests: FriendRequests = madeUp ?: requests?.let { PistioJson.decodeFriendRequests(it) } ?: FriendRequests()
        private set
    /** "Filip started skiing" notes already shown on this phone. */
    var seenDays: Set<String> = if (madeUp != null) emptySet() else seenDays
        private set
    var mode: SkiModeState = mode
        private set
    /** People I blocked, as the server last said. */
    var blocked: List<RequestPerson> = emptyList()
        private set

    /** What to keep in the files. Null: nothing, the file goes. */
    val graphJson: String? get() = graph.takeIf { it != SocialGraph() }?.let { PistioJson.encodeSocial(it) }
    val requestsJson: String? get() = requests.takeIf { madeUp == null && it != FriendRequests() }?.let { PistioJson.encodeFriendRequests(it) }

    /** Goes up at each sign-out. */
    var account: Int = 0
        private set
    private var synced = false

    // ---------------------------------------------------------------- what the server said

    /** Friends and groups from any answer that carries them. */
    fun server(friends: List<Friend>, groups: List<SkiGroup>, account: Int) {
        if (account == this.account) set(graph.withServer(friends, groups))
    }

    /** The answer to accepting, declining or cancelling a request: the requests left, and friends and groups if it has them. */
    fun reply(raw: String, account: Int) {
        if (account != this.account) return
        if ("\"friends\"" in raw) runCatching { PistioJson.decodeServerSocial(raw) }.getOrNull()?.let { set(graph.withServer(it.friends, it.groups)) }
        set(PistioJson.decodeFriendRequests(raw))
    }

    /** GET /api/social. Null when it can't be read, or it's from before a sign-out. */
    fun sync(raw: String, account: Int): Synced? {
        if (account != this.account) return null
        val said = runCatching { PistioJson.decodeServerSocial(raw) }.getOrNull() ?: return null
        val known = graph.friends.map { it.id }.toSet()
        set(graph.withServer(said.friends, said.groups))
        val asked = PistioJson.decodeFriendRequests(raw)
        val had = requests.incoming.map { it.id }.toSet()
        if (madeUp == null) set(asked)
        blockedReply(raw, account)
        // The first sync after launch only catches up: no "new friend" for everyone already there. And friends from an
        // accepted request get "Sergiu accepted your friend request" in the app instead.
        val first = !synced
        synced = true
        if (first) return Synced(emptyList(), 0)
        return Synced(said.friends.filter { it.id !in known && it.viaInvite != "request" },
            if (madeUp == null) asked.incoming.count { it.id !in had } else 0)
    }

    /** Who's blocked, from an answer that says so. */
    fun blockedReply(raw: String, account: Int) {
        if (account == this.account) PistioJson.decodeBlocked(raw)?.let { setBlocked(it) }
    }

    /** My request went out ([SendRequestReply.status] says how it ended). */
    fun sent(reply: SendRequestReply, raw: String, account: Int) {
        if (account != this.account) return
        if (reply.status == "sent") reply.request?.let { set(requests.withOutgoing(it)) }
        if (reply.status == "accepted") reply(raw, account)
    }

    // ---------------------------------------------------------------- what I did

    fun answered(r: FriendRequest) = set(requests.withoutIncoming(r.id))
    fun acceptedSeen(r: FriendRequest) = set(requests.withoutAccepted(r.id))
    fun cancelled(r: FriendRequest) = set(requests.withoutOutgoing(r.id))

    fun daysSeen(list: List<FriendSkiing>) {
        val all = seenDays + list.map { it.id }
        // Only recent ones matter (the server keeps them 12 hours): the list doesn't grow forever.
        seenDays = if (all.size > MAX_SEEN) all intersect requests.skiing.map { it.id }.toSet() else all
        changed(Part.SEEN_DAYS)
    }

    fun invite(meId: String, meName: String, group: SkiGroup?, resortId: String?, now: Double): InviteResult =
        graph.invite(meId, meName, group, resortId, now).also { set(it.graph) }

    /** Opened a link with no server to ask (a guest): kept on this phone. */
    fun acceptedHere(result: AcceptResult) = set(result.graph)

    fun createGroup(id: String, name: String, meId: String, meName: String, friendIds: List<String>, now: Double) =
        set(graph.createGroup(id, name, meId, meName, friendIds, now))

    /** The group [id], if the server doesn't have it yet. */
    fun pendingGroup(id: String): SkiGroup? = graph.groups.firstOrNull { it.id == id && it.pending }
    val pendingGroups: List<SkiGroup> get() = graph.groups.filter { it.pending }
    fun openInvites(now: Double): List<Invite> = graph.sentInvites.filter { it.expiresAt > now }

    fun removeFriend(id: String) = set(graph.removeFriend(id))

    fun leaveGroup(id: String, now: Double) {
        if (mode.groupId == id) choose(null, now)
        set(graph.leaveGroup(id))
    }

    /** Demo friends live on this phone only: blocked and unblocked here. */
    fun isDemo(id: String): Boolean = id.startsWith("demo-")
    fun blockDemo(person: RequestPerson, block: Boolean) =
        setBlocked(blocked.filter { it.id != person.id } + if (block) listOf(person) else emptyList())

    // ---------------------------------------------------------------- who I ski with

    fun activeGroups(now: Double): List<SkiGroup> = graph.activeGroups(now)

    /** The group I'm skiing with (group mode), or null for friends mode. */
    fun skiGroup(now: Double): SkiGroup? = SkiMode.group(graph, mode, now)

    /** "Friends nearby" (null) or a group. */
    fun choose(groupId: String?, now: Double) = set(SkiMode.choose(groupId, now))

    /** Recording: group mode stays on (three days without skiing turn it off). Called on every fix, saved now and then. */
    fun skied(now: Double) {
        val current = SkiMode.current(graph, mode, now)
        if (current.groupId == null) { if (mode.groupId != null) set(current); return }
        if (now - current.lastActiveAt > SKIED_EVERY_S) set(SkiMode.skied(current, now))
    }

    /** Everyone I can message: friends, and people in a group with me. */
    fun linkedIds(now: Double): Set<String> =
        graph.friends.map { it.id }.toSet() + graph.activeGroups(now).flatMap { it.memberIds }

    /** A friend or someone in one of my groups, with their name and photo. */
    fun person(id: String): GroupMember? =
        graph.friends.firstOrNull { it.id == id }?.let { GroupMember(it.id, it.name, it.picture) }
            ?: graph.groups.firstNotNullOfOrNull { g -> g.members.firstOrNull { it.id == id } }

    // ---------------------------------------------------------------- the account

    /** Signed out: all of it goes from this phone (the server has it for the next sign-in). */
    fun clear() {
        account++
        synced = false
        set(SocialGraph())
        if (madeUp == null) set(FriendRequests())
        seenDays = emptySet()
        changed(Part.SEEN_DAYS)
        set(SkiModeState())
        setBlocked(emptyList())
    }

    /** Screenshots and demos only: shown, never saved. */
    fun demo(graph: SocialGraph, mode: SkiModeState, blocked: List<RequestPerson>) {
        this.graph = graph
        this.mode = mode
        this.blocked = blocked
    }

    private fun set(g: SocialGraph) {
        graph = g
        changed(Part.GRAPH)
    }

    private fun set(r: FriendRequests) {
        requests = r
        changed(Part.REQUESTS)
    }

    private fun set(m: SkiModeState) {
        mode = m
        changed(Part.MODE)
    }

    private fun setBlocked(list: List<RequestPerson>) {
        blocked = list
        changed(Part.BLOCKED)
    }

    private companion object {
        const val MAX_SEEN = 50
        const val SKIED_EVERY_S = 600.0
    }
}
