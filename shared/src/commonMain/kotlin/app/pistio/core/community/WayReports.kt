package app.pistio.core.community

import app.pistio.core.map.ResortMap
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Only this payload crosses the network. The authenticated session identifies the voter. */
@Serializable
data class WayVote(val area: String, val wayId: String, val kind: ContributionKind, val vote: String, val observedAt: Double) {
    fun body(): String = Json.encodeToString(serializer(), this)
}

@Serializable
data class WayEvidence(val confirmations: Int, val disputes: Int, val required: Int, val refreshAt: Double, val confirmed: Boolean)

@Serializable
internal data class WaySnapshot(val area: String, val required: Int, val reports: List<WayObservation>)

@Serializable
internal data class WayObservation(
    val wayId: String, val kind: String, val confirmations: Int, val disputes: Int,
    val observedAt: Double, val refreshAt: Double, val confirmed: Boolean, val mine: String? = null,
    /** Its own, where it isn't the area's. */
    val required: Int? = null,
) {
    fun contribution(map: ResortMap, user: String, areaRequired: Int): Contribution? {
        val type = ContributionKind.entries.find { it.name == kind && it.isShared } ?: return null
        val geometry = map.ways[wayId]?.geometry ?: return null
        val point = geometry.getOrNull(geometry.size / 2) ?: return null
        return Contribution(
            id = "community/${map.id}/$kind/$wayId", kind = type, resortId = map.id, wayId = wayId,
            coordinate = point, value = "", createdAt = observedAt, syncedAt = observedAt,
            authorId = if (mine == "confirm") user else "",
            confirmations = if (mine == "confirm") setOf(user) else emptySet(),
            disputes = if (mine == "dispute") setOf(user) else emptySet(),
            evidence = WayEvidence(confirmations, disputes, required ?: areaRequired, refreshAt, confirmed),
        )
    }
}

private val wire = Json { ignoreUnknownKeys = true }

internal fun decodeWayReports(body: String): WaySnapshot? =
    runCatching { wire.decodeFromString(WaySnapshot.serializer(), body) }.getOrNull()

/** One shared event vocabulary for the two Diag clients. */
data class ReportEvent(val event: String, val data: Map<String, String>, val level: String)

class ReportDiagnostics {
    private val pending = mutableListOf<ReportEvent>()
    private val attempts = mutableMapOf<String, Int>()
    private var lastSnapshot: String? = null

    fun drain(): List<ReportEvent> = pending.toList().also { pending.clear() }

    private fun emit(event: String, data: Map<String, String>, level: String = "info") {
        pending.add(ReportEvent(event, data, level))
    }

    private fun fields(vote: WayVote?) = if (vote == null) mapOf("action" to "fetch")
        else mapOf("action" to vote.vote, "kind" to vote.kind.name, "way" to vote.wayId)

    fun failed(vote: WayVote?, status: Int, reason: String, elapsedMs: Int) {
        val key = vote?.vote ?: "fetch"
        val count = (attempts[key] ?: 0) + 1
        attempts[key] = count
        if (count <= 2 || count % 20 == 0) emit("sync_failed", fields(vote) + mapOf(
            "status" to status.toString(), "reason" to reason.take(64), "attempt" to count.toString(),
            "elapsedMs" to elapsedMs.toString()), if (status >= 500) "error" else "warn")
    }

    internal fun merged(vote: WayVote?, snapshot: WaySnapshot, changed: Boolean, elapsedMs: Int) {
        val failures = attempts.remove(vote?.vote ?: "fetch") ?: 0
        val key = "${snapshot.area}/${snapshot.required}"
        if (vote == null && !changed && key == lastSnapshot && failures == 0) return
        lastSnapshot = key
        emit(if (failures > 0) "sync_recovered" else "synced", fields(vote) + mapOf(
            "failures" to failures.toString(), "reports" to snapshot.reports.size.toString(),
            "required" to snapshot.required.toString(), "elapsedMs" to elapsedMs.toString()))
    }

    /** Compare persisted states so expiry and removal are logged even when a poll failed. */
    fun transitions(before: List<Contribution>, after: List<Contribution>) {
        fun index(list: List<Contribution>) = list.filter { it.kind.isShared }
            .associateBy { Triple(it.resortId, it.wayId ?: it.id, it.kind) }
        val old = index(before)
        val fresh = index(after)
        for (key in old.keys + fresh.keys) {
            val a = old[key]
            val b = fresh[key]
            if (a == b) continue
            val c = b ?: a ?: continue
            val evidence = c.evidence
            val data = mapOf("kind" to c.kind.name, "way" to (c.wayId ?: "spot"),
                "state" to (b?.status?.name ?: "REMOVED"),
                "confirmations" to (evidence?.confirmations ?: 0).toString(),
                "disputes" to (evidence?.disputes ?: 0).toString(),
                "required" to (evidence?.required ?: 0).toString())
            if (b?.queuedVote != null && a?.queuedVote != b.queuedVote)
                emit("queued", data + fields(b.queuedVote))
            else emit("report_changed", data)
            if (c.kind == ContributionKind.CLOSURE && (a?.status == ContributionStatus.VERIFIED) !=
                (b?.status == ContributionStatus.VERIFIED)) {
                emit("routing_changed", data + ("avoid" to (b?.status == ContributionStatus.VERIFIED).toString()))
            }
        }
    }
}

/**
 * When to talk to the server about reports. It rides on the friends' location poll (same moment, same radio
 * wake-up; that poll already stops offline and backs off when the server is down), never on a timer of its own.
 */
class ReportPacer {
    private var area: String? = null
    private var fetchedAt = 0.0

    /** Fetch the resort's reports now? Only while someone is looking: at once for another resort, then once a minute. */
    fun fetchDue(area: String, foreground: Boolean, now: Double): Boolean =
        foreground && (area != this.area || now - fetchedAt >= FETCH_EVERY - 1)

    /** Asked at [now], answered or not. */
    fun asked(area: String, now: Double) { this.area = area; fetchedAt = now }

    companion object { const val FETCH_EVERY = 60.0 }
}
