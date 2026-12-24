package app.pistio.core.community

import app.pistio.core.PistioJson
import app.pistio.core.net.UploadOutcome
import app.pistio.core.net.UploadQueue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Problem reports waiting for the server (POST /api/problems). They never go stale: a report written on the mountain,
 * or before signing in, goes whenever there's a connection and a session, and leaves the phone once the server has it.
 *
 * The app sends [next] and passes the answer to [answered] until that returns false, writing [encode] to disk after
 * each change. Not thread-safe: use it from one place.
 */
class ProblemOutbox(saved: String?) {
    private val items = saved?.takeIf { it.isNotBlank() }
        ?.let { runCatching { PistioJson.decodeProblems(it) }.getOrNull() }.orEmpty().toMutableList()

    val size: Int get() = items.size

    fun add(r: ProblemReport) { items += r }

    /** What was said in [contributionId] no longer stands. False when the server may have it already. */
    fun takeBack(contributionId: String): Boolean = items.removeAll { it.contributionId == contributionId }

    /** The oldest one waiting. */
    fun next(): ProblemReport? = items.firstOrNull()

    /** The server's answer to [id] (HTTP status, 0 for none). True to go on with the next one. */
    fun answered(id: String, status: Int): Boolean {
        // 404: a server from before problem reports. Kept, like any other answer that may change.
        val done = status != 404 && UploadQueue.outcome(status).let { it == UploadOutcome.SENT || it == UploadOutcome.DROPPED }
        if (done) items.removeAll { it.id == id }
        return done
    }

    fun encode(): String = PistioJson.encodeProblems(items)

    companion object {
        const val PATH = "/api/problems"

        /** What the server gets. Who wrote it comes from the session. */
        fun body(r: ProblemReport): String = Json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), buildJsonObject {
            put("id", r.id)
            put("kind", r.kind.name)
            put("text", r.text)
            put("at", r.createdAt)
            r.resortId?.let { put("area", it) }
            r.wayId?.let { put("wayId", it) }
            r.poiId?.let { put("poiId", it) }
            r.contributionId?.let { put("contributionId", it) }
            r.coordinate?.let { put("lat", JsonPrimitive(it.latitude)); put("lon", JsonPrimitive(it.longitude)) }
            r.client?.let { put("client", it) }
            r.place?.let { p -> put("place", buildJsonObject {
                put("kind", p.kind.name)
                if (p.name.isNotEmpty()) put("name", p.name)
                p.toilets?.let { put("toilets", it.name) }
            }) }
            if (r.takenBack) put("takenBack", true)
            r.line?.let { l -> put("line", kotlinx.serialization.json.JsonArray(l.map { kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(it.latitude), JsonPrimitive(it.longitude))) })) }
        })
    }
}
