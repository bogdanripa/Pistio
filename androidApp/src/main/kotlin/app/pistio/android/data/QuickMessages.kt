package app.pistio.android.data

import app.pistio.android.Diag
import app.pistio.core.Time
import app.pistio.core.net.UploadOutcome
import app.pistio.core.net.UploadQueue
import app.pistio.core.social.ChatKey
import app.pistio.core.social.QuickCode
import app.pistio.core.social.QuickInbox
import app.pistio.core.social.QuickMessage
import app.pistio.core.social.QuickMessages
import app.pistio.core.social.QuickPlaceKind
import app.pistio.core.social.QuickSuggestion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Messages with friends and in groups, one-tap and typed (Shared [QuickMessages] / [QuickInbox], server/messages.js).
 *
 * Battery first: nothing polls. A message I tap goes through the offline [UploadStore] right away when there's signal
 * (one POST), or waits there until there is. Theirs arrive by push (added from the push itself, no fetch), and the
 * conversation catches up with the /api/social sync the app already does when it opens. What I've read is one small
 * POST when I open a chat with something new in it. How far mine have got (the checkmarks) comes with that sync and,
 * while their chat is open, from a few checks further and further apart ([watchReceipts]).
 */
class QuickMessageRepository(dir: File, private val uploads: UploadStore, private val server: PistioServer, private val meId: () -> String, private val friendIds: () -> Set<String>,
                             private val groupIds: () -> Set<String>) {
    private val file = File(dir, "messages.json")
    private val inbox = QuickInbox().apply { load(runCatching { file.readText() }.getOrNull()) }
    private val lock = Any()
    private val _version = MutableStateFlow(0)
    /** Bumped on every change, so screens reading threads redraw. */
    val version: StateFlow<Int> = _version.asStateFlow()

    /** Called with the chats that still have something unread, after I read one (here or on another phone). */
    var onRead: (Set<String>) -> Unit = {}

    init {
        uploads.onResult = { u, status ->
            if (u.kind == QuickInbox.KIND || u.kind == QuickInbox.GROUP_KIND) QuickMessages.idOf(u.body)?.let { id ->
                when (UploadQueue.outcome(status)) {
                    UploadOutcome.SENT -> change { inbox.sent(id) }
                    UploadOutcome.DROPPED -> change { inbox.failed(id, status) }
                    else -> {}
                }
            }
        }
    }

    @Volatile private var seedPending = DemoSwitch.fakeQuickThread

    fun thread(friendId: String): List<QuickMessage> {
        if (seedPending) { seedPending = false; seedDemo() }
        return synchronized(lock) { inbox.thread(friendId, meId(), 30) }
    }

    /** What was written in the group. */
    fun groupThread(groupId: String): List<QuickMessage> = synchronized(lock) { inbox.groupThread(groupId) }

    /** [ChatKey] to how many messages I haven't seen. */
    fun unread(): Map<String, Int> = synchronized(lock) { inbox.unread(meId()) }

    /** The first message of [chat] I haven't seen, and how many there are. */
    fun fresh(chat: String): Pair<String?, Int> = synchronized(lock) { inbox.firstUnread(chat, meId()) to (inbox.unread(meId())[chat] ?: 0) }

    /** The newest message of [chat] that isn't waiting for signal. */
    fun last(chat: String): String? = synchronized(lock) { inbox.all.filter { it.chat(meId()) == chat && !it.isPending }.maxByOrNull { it.at }?.id }

    /** I'm looking at [chat]: its red number goes, here and (through the server) on the app icon and my other phones. */
    fun read(chat: String) {
        val upTo = synchronized(lock) { inbox.read(chat, meId()) } ?: return
        change {}
        onRead(unread().keys)
        if (!chat.contains(":demo-")) uploads.add(QuickInbox.READ_KIND, ChatKey.readBody(chat, upTo), urgent = true)
    }

    /** Did they type something, to me or in a group, that I could report? */
    fun canReport(userId: String): Boolean = synchronized(lock) { app.pistio.core.social.FriendCard.canReport(inbox.all, userId) }

    /** One tap: shown at once (pending), sent now when online, otherwise when the connection is back. */
    fun send(s: QuickSuggestion, to: String) = send(s.message(QuickMessages.newId(), meId(), to, Time.now()), to)

    /** "Write your own". False when there was nothing to send. */
    fun sendText(text: String, to: String): Boolean {
        send(QuickMessages.typed(text, QuickMessages.newId(), meId(), to, Time.now()) ?: return false, to)
        return true
    }

    /** The same to everyone in a group. */
    fun sendGroup(s: QuickSuggestion, groupId: String) = send(s.message(QuickMessages.newId(), meId(), "", Time.now()).toGroup(groupId), groupId)

    fun sendGroupText(text: String, groupId: String): Boolean {
        send((QuickMessages.typed(text, QuickMessages.newId(), meId(), "", Time.now()) ?: return false).toGroup(groupId), groupId)
        return true
    }

    private fun send(m: QuickMessage, to: String) {
        change { inbox.add(m) }
        Diag.log("messages", "sent", mapOf("code" to m.code, "reply" to (m.replyTo != null), "group" to (m.groupId != null), "online" to Connectivity.isOnline))
        if (to.startsWith("demo-")) { change { inbox.sent(m.id) }; return }
        uploads.add(if (m.groupId != null) QuickInbox.GROUP_KIND else QuickInbox.KIND, QuickMessages.body(m), urgent = true)
    }

    /** A `friend_message` or `group_message` push: into the thread without asking the server. */
    fun received(data: Map<String, String>): QuickMessage? {
        val m = QuickMessages.fromPush(data) ?: return null
        var added = false
        change { added = inbox.received(m) }
        if (added) {
            Diag.log("messages", "received", mapOf("code" to m.code))
            // The sender's second checkmark.
            uploads.add(QuickInbox.RECEIVED_KIND, QuickMessages.receivedBody(m.id), urgent = true)
        }
        return m
    }

    /**
     * [chat] is on screen: how far my messages there have got, asked at growing intervals ([QuickMessages.RECEIPT_WAITS_S])
     * while one isn't read yet. The caller cancels it when the chat closes and starts it over with every new message.
     */
    suspend fun watchReceipts(chat: String) {
        if (chat.contains(":demo-")) return
        var checks = 0
        var changed = 0
        var failed = 0
        try {
            for (s in QuickMessages.RECEIPT_WAITS_S) {
                if (!synchronized(lock) { inbox.awaitsReceipt(chat, meId(), Time.now()) }) break
                delay(s * 1000L)
                if (!Connectivity.isOnline) continue
                checks++
                val raw = try { server.messageReceipts(chat) } catch (e: CancellationException) { throw e } catch (_: Exception) { failed++; continue }
                val n = synchronized(lock) { inbox.receipts(raw) }
                if (n > 0) { changed += n; change {} }
            }
        } finally {
            if (checks > 0) Diag.log("messages", "receipts", mapOf("group" to chat.startsWith("g:"), "checks" to checks, "changed" to changed, "failed" to failed))
        }
    }

    /** The messages in GET /api/social (the sync the app does when it opens). */
    fun merge(raw: String) {
        if (!raw.contains("\"messages\"")) return
        change { inbox.merge(raw, friendIds(), groupIds(), meId(), Time.now()) }
        onRead(unread().keys)
    }

    /** I blocked them: the conversation goes from this phone too. */
    fun forget(friendId: String) = change { inbox.forget(friendId, meId()) }

    /** Signed out: no conversation stays on the phone, and nothing still waiting to be sent goes out later. */
    fun clear() {
        uploads.drop(QuickInbox.KINDS)
        change { inbox.load("[]") }
    }

    private fun change(block: () -> Unit) {
        val text = synchronized(lock) { block(); inbox.encode() }
        _version.value += 1
        runCatching {
            val tmp = File(file.parentFile, "messages.json.tmp")
            tmp.writeText(text)
            tmp.renameTo(file)
        }
    }

    /** Ad pictures only ([DemoSwitch.reel]): these conversations, all read. */
    @androidx.annotation.VisibleForTesting
    fun showForPictures(said: List<QuickMessage>) {
        if (!DemoSwitch.reel) return
        change {
            inbox.load("[]")
            said.forEach { if (it.fromId == meId()) inbox.add(it) else inbox.received(it) }
            said.map { it.chat(meId()) }.distinct().forEach { inbox.read(it, meId()) }
        }
    }

    private var demoSeeded = false

    /** Screenshots and UI tests, debug builds only (`setprop debug.pistio.demogroup 1`): the demo group's conversation, 3 unread. */
    fun seedDemoGroup() {
        // The first time after the app starts: without what the last run wrote and read there.
        if (!demoSeeded) { demoSeeded = true; inbox.forgetGroup("demo-group"); inbox.forget("demo-ana", meId()) }
        if (groupThread("demo-group").isNotEmpty()) return
        val now = Time.now()
        val me = meId()
        fun m(id: String, from: String, code: QuickCode, ago: Int, place: String? = null, kind: String? = null, text: String? = null) =
            QuickMessage("demo-g$id", from, "", code.wire, place, kind, at = now - ago, state = QuickMessage.SENT, text = text, groupId = "demo-group", createdAt = now - ago)
        change {
            inbox.merge("{\"messages\":[],\"unreadFrom\":${now - 500}}", friendIds(), setOf("demo-group"), me, now)
            listOf(m("1", me, QuickCode.WHERE, 900).copy(state = QuickMessage.READ), m("2", "demo-mihai", QuickCode.HERE, 840, "Fortini"),
                m("3", "demo-george", QuickCode.WAIT_FOR_ME, 300, "Fortini", QuickPlaceKind.LIFT_BOTTOM),
                m("4", "demo-george", QuickCode.TEXT, 240, text = "Lost a glove on the lift"),
                m("5", "demo-ana", QuickCode.LUNCH, 60, "Baita Rosa", "hut")).forEach { if (it.fromId == me) inbox.add(it) else inbox.received(it) }
            if (DemoSwitch.demoMine) seedMine(me, now)
        }
    }

    /**
     * `setprop debug.pistio.demomine 1`, with the demo group: it and the chat with Ana end with messages of mine, one per
     * checkmark: sent, delivered, read, "Need help" both ways, and one still waiting for signal.
     */
    private fun seedMine(me: String, now: Double) {
        fun add(id: String, code: QuickCode, ago: Int, state: String, text: String? = null, group: String? = null) =
            inbox.add(QuickMessage("demo-m$id", me, if (group == null) "demo-ana" else "", code.wire, at = now - ago, state = state, text = text,
                groupId = group, createdAt = if (group == null) null else now - ago))
        val long = "I'm at the hut by the top of the blue lift, table on the terrace"
        add("1", QuickCode.TEXT, 40, QuickMessage.SENT, long, "demo-group")
        add("2", QuickCode.NEED_HELP, 30, QuickMessage.DELIVERED, group = "demo-group")
        add("3", QuickCode.TEXT, 20, QuickMessage.PENDING, "Skis are by the door", "demo-group")
        add("4", QuickCode.LUNCH, 400, QuickMessage.READ)
        inbox.received(QuickMessage("demo-m5", "demo-ana", me, QuickCode.NOT_YET.wire, replyTo = "demo-m4", at = now - 340))
        add("6", QuickCode.TEXT, 60, QuickMessage.DELIVERED, long)
        add("7", QuickCode.NEED_HELP, 50, QuickMessage.READ)
        add("8", QuickCode.TEXT, 20, QuickMessage.PENDING, "Skis are by the door")
    }

    /** Emulator screenshots (adb shell setprop debug.pistio.quickthread 1): a short conversation with demo Mihai. */
    private fun seedDemo() {
        val now = Time.now()
        val me = meId()
        synchronized(lock) {
            inbox.load("[]")
            inbox.add(QuickMessage("demo-q1", me, "demo-1", QuickCode.LUNCH.wire, at = now - 1500, state = QuickMessage.READ))
            inbox.received(QuickMessage("demo-q2", "demo-1", me, QuickCode.NOT_YET.wire, replyTo = "demo-q1", at = now - 1440))
            inbox.received(QuickMessage("demo-q3", "demo-1", me, QuickCode.WAIT_FOR_ME.wire, place = "Fortini",
                placeKind = QuickPlaceKind.LIFT_BOTTOM, at = now - 140))
        }
    }
}
