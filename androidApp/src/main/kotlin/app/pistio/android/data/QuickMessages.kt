package app.pistio.android.data

import app.pistio.android.Diag
import app.pistio.core.Time
import app.pistio.core.net.UploadOutcome
import app.pistio.core.net.UploadQueue
import app.pistio.core.social.QuickCode
import app.pistio.core.social.QuickInbox
import app.pistio.core.social.QuickMessage
import app.pistio.core.social.QuickMessages
import app.pistio.core.social.QuickPlaceKind
import app.pistio.core.social.QuickSuggestion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Messages with friends, one-tap and typed (Shared [QuickMessages] / [QuickInbox], server/messages.js).
 *
 * Battery first: nothing polls. A message I tap goes through the offline [UploadStore] right away when there's signal
 * (one POST), or waits there until there is. Theirs arrive by push (added from the push itself, no fetch), and the
 * conversation catches up with the /api/social sync the app already does when it opens.
 */
class QuickMessageRepository(dir: File, private val uploads: UploadStore, private val meId: () -> String, private val friendIds: () -> Set<String>) {
    private val file = File(dir, "messages.json")
    private val inbox = QuickInbox().apply { load(runCatching { file.readText() }.getOrNull()) }
    private val lock = Any()
    private val _version = MutableStateFlow(0)
    /** Bumped on every change, so screens reading threads redraw. */
    val version: StateFlow<Int> = _version.asStateFlow()

    init {
        uploads.onResult = { u, status ->
            if (u.kind == QuickInbox.KIND) QuickMessages.idOf(u.body)?.let { id ->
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

    /** One tap: shown at once (pending), sent now when online, otherwise when the connection is back. */
    fun send(s: QuickSuggestion, to: String) = send(s.message(QuickMessages.newId(), meId(), to, Time.now()), to)

    /** "Write your own". False when there was nothing to send. */
    fun sendText(text: String, to: String): Boolean {
        send(QuickMessages.typed(text, QuickMessages.newId(), meId(), to, Time.now()) ?: return false, to)
        return true
    }

    private fun send(m: QuickMessage, to: String) {
        change { inbox.add(m) }
        Diag.log("messages", "sent", mapOf("code" to m.code, "reply" to (m.replyTo != null), "online" to Connectivity.isOnline))
        if (to.startsWith("demo-")) { change { inbox.sent(m.id) }; return }
        uploads.add(QuickInbox.KIND, QuickMessages.body(m), urgent = true)
    }

    /** A `friend_message` push: into the thread without asking the server. */
    fun received(data: Map<String, String>): QuickMessage? {
        val m = QuickMessages.fromPush(data) ?: return null
        var added = false
        change { added = inbox.received(m) }
        if (added) Diag.log("messages", "received", mapOf("code" to m.code))
        return m
    }

    /** The messages in GET /api/social (the sync the app does when it opens). */
    fun merge(raw: String) {
        if (!raw.contains("\"messages\"")) return
        val server = QuickMessages.decodeServer(raw)
        change { inbox.merge(server, friendIds(), meId(), Time.now()) }
    }

    /** I blocked them: the conversation goes from this phone too. */
    fun forget(friendId: String) = change { inbox.forget(friendId, meId()) }

    fun clear() = change { inbox.load("[]") }

    private fun change(block: () -> Unit) {
        val text = synchronized(lock) { block(); inbox.encode() }
        _version.value += 1
        runCatching {
            val tmp = File(file.parentFile, "messages.json.tmp")
            tmp.writeText(text)
            tmp.renameTo(file)
        }
    }

    /** Emulator screenshots (adb shell setprop debug.pistio.quickthread 1): a short conversation with demo Mihai. */
    private fun seedDemo() {
        val now = Time.now()
        val me = meId()
        synchronized(lock) {
            inbox.load("[]")
            inbox.received(QuickMessage("demo-q1", me, "demo-1", QuickCode.LUNCH.wire, at = now - 1500))
            inbox.received(QuickMessage("demo-q2", "demo-1", me, QuickCode.NOT_YET.wire, replyTo = "demo-q1", at = now - 1440))
            inbox.received(QuickMessage("demo-q3", "demo-1", me, QuickCode.WAIT_FOR_ME.wire, place = "Fortini",
                placeKind = QuickPlaceKind.LIFT_BOTTOM, at = now - 140))
        }
    }
}
