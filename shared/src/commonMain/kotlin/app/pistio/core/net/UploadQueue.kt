package app.pistio.core.net

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.random.Random

/** One request waiting for the server: [body] goes to the endpoint the app maps [kind] to. */
@Serializable
data class Upload(
    val id: String,
    /** What it is ("queues", …): the app knows which endpoint each kind goes to. */
    val kind: String,
    val body: String,
    /** When it was queued (epoch s). Too old and the server would refuse it anyway, so it's dropped. */
    val createdAt: Double,
    /** Live data (a lift wait other skiers are routing with): sent as soon as there's a connection. */
    val urgent: Boolean = false,
)

/** What happened to one upload. */
enum class UploadOutcome {
    /** The server has it (2xx). */
    SENT,
    /** The server will never take it (400, 403, 404, 410…): dropped, the next one goes. */
    DROPPED,
    /** No answer, or the server is restarting or busy: kept, the batch stops and waits ([Backoff]). */
    RETRY_LATER,
    /** Signed out (401): kept for when the session is back; the batch stops. */
    SIGNED_OUT,
}

/**
 * Uploads that must never stop the app on the mountain: they wait here (and on disk, via [encode]/[load]) and go
 * up in batches. A batch goes when the oldest waiting upload has waited [intervalS] (about an hour), when the
 * skier finishes the day ([requestFlush]), or right away for [Upload.urgent] ones, and only when the phone is
 * online. A failed batch waits on a [Backoff] (1 min doubling to 30 min, with jitter) before the next try.
 *
 * Draining: [begin] returns what to send now (oldest first), the app sends them one by one and reports each with
 * [result] until it returns false, then calls [end]. Only one drain runs at a time ([due] is false meanwhile).
 * Write [encode] to disk after [add] and after [end], so nothing is lost or sent twice across a relaunch.
 *
 * Times are epoch seconds. Not thread-safe: use it from one place.
 */
class UploadQueue(
    val intervalS: Double = 3600.0,
    val maxItems: Int = 1000,
    /** The server refuses lift waits older than 12 h, so nothing older is worth keeping. */
    val maxAgeS: Double = 12 * 3600.0,
) {
    val backoff = Backoff(baseS = 60.0, maxS = 1800.0)

    private val items = ArrayDeque<Upload>()
    private var flushRequested = false
    private var draining = false
    private var roundFailed = false

    /** When a batch last went through completely (epoch s, 0 = never). */
    var lastFlushAt: Double = 0.0
        private set

    val size: Int get() = items.size
    fun isEmpty(): Boolean = items.isEmpty()
    fun count(kind: String): Int = items.count { it.kind == kind }

    /** The oldest upload still waiting (epoch s), for "3 uploads waiting since 10:42". */
    val oldestAt: Double? get() = items.minOfOrNull { it.createdAt }

    fun add(kind: String, body: String, now: Double, urgent: Boolean = false): Upload {
        val u = Upload(newId(), kind, body, now, urgent)
        items.addLast(u)
        while (items.size > maxItems) items.removeFirst()
        return u
    }

    /** Signed out: these [kinds] were the account's and must not go out under the next one. */
    fun drop(kinds: Set<String>) { items.removeAll { it.kind in kinds } }

    /** Still waiting? One dropped while a batch was going out must not be sent any more. */
    fun has(u: Upload): Boolean = items.any { it.id == u.id }

    /** "Finish day": send everything at the next chance, without waiting for the hour. */
    fun requestFlush() { flushRequested = true }

    /** Should a drain start now? */
    fun due(now: Double, online: Boolean): Boolean {
        if (!online || draining || items.isEmpty() || !backoff.ready(now)) return false
        if (flushRequested || items.any { it.urgent }) return true
        val oldest = oldestAt ?: return false
        return now - oldest >= intervalS
    }

    /** Starts a drain: drops what's too old, returns the rest, oldest first. */
    fun begin(now: Double): List<Upload> {
        items.removeAll { now - it.createdAt > if (it.kind == KIND_FOUND_RUNS) KEEP_FOUND_S else maxAgeS }
        draining = true
        roundFailed = false
        return items.toList()
    }

    /**
     * The server's answer to [u]: its HTTP status, 0 when there was none (offline, timeout).
     * Returns whether to go on with the next one.
     */
    fun result(u: Upload, status: Int, now: Double): Boolean = when (outcome(status)) {
        UploadOutcome.SENT, UploadOutcome.DROPPED -> { items.removeAll { it.id == u.id }; true }
        UploadOutcome.RETRY_LATER -> { roundFailed = true; backoff.failed(now); false }
        UploadOutcome.SIGNED_OUT -> { roundFailed = true; false }
    }

    /** The drain is over. A clean one resets the hour and clears [requestFlush] once nothing is left. */
    fun end(now: Double) {
        draining = false
        if (!roundFailed) {
            backoff.succeeded()
            lastFlushAt = now
            if (items.isEmpty()) flushRequested = false
        }
    }

    fun encode(): String = json.encodeToString(State.serializer(), State(items.toList(), lastFlushAt, flushRequested))

    fun load(s: String?) {
        val st = s?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(State.serializer(), it) }.getOrNull() } ?: return
        items.clear()
        st.items.takeLast(maxItems).forEach { items.addLast(it) }
        lastFlushAt = st.lastFlushAt
        flushRequested = st.flushRequested
    }

    @Serializable
    private data class State(val items: List<Upload> = emptyList(), val lastFlushAt: Double = 0.0, val flushRequested: Boolean = false)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Lift waits measured on the mountain → POST /api/queues. */
        const val KIND_QUEUES = "queues"
        /** Stretches skied off the map ([app.pistio.core.community.NewSlopes]) → POST /api/found-runs. Not live: they can wait. */
        const val KIND_FOUND_RUNS = "found-runs"
        private const val KEEP_FOUND_S = 30 * 86400.0

        fun outcome(status: Int): UploadOutcome = when {
            status in 200..299 -> UploadOutcome.SENT
            Backoff.isSignedOut(status) -> UploadOutcome.SIGNED_OUT
            Backoff.isTransient(status) -> UploadOutcome.RETRY_LATER
            else -> UploadOutcome.DROPPED
        }

        private fun newId(): String = Random.nextLong().toULong().toString(16).padStart(16, '0')
    }
}
