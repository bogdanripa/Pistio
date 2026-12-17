package app.pistio.core.telemetry

import app.pistio.core.Coordinate
import app.pistio.core.activity.LiftQueue
import app.pistio.core.routing.RoutingConditions
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.round

/** One diagnostic event. [data] values are short strings, numbers or booleans: never tracks, tokens or emails. */
@Serializable
data class LogEvent(
    val ts: Double,
    val level: String,
    val category: String,
    val event: String,
    val area: String? = null,
    val data: Map<String, JsonElement> = emptyMap(),
)

/**
 * The apps' diagnostic log: events wait here (and on disk, via [encode]/[decode]) until a batch reaches the
 * server. Nothing is lost when offline or when the server isn't ready (404): the batch simply stays, and the
 * oldest events go first when the buffer is full.
 */
class LogBuffer(private val max: Int = 5000) {
    private val events = ArrayDeque<LogEvent>()

    val size: Int get() = events.size

    fun add(e: LogEvent) {
        events.addLast(e)
        while (events.size > max) events.removeFirst()
    }

    /** The next batch to send (not removed until [sent]). */
    fun batch(n: Int = 100): List<LogEvent> = events.take(n)

    /** The server has the first [n] events. */
    fun sent(n: Int) { repeat(minOf(n, events.size)) { events.removeFirst() } }

    fun encode(): String = json.encodeToString(kotlinx.serialization.builtins.ListSerializer(LogEvent.serializer()), events.toList())

    fun load(s: String?) {
        val list = s?.takeIf { it.isNotBlank() }?.let {
            runCatching { json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(LogEvent.serializer()), it) }.getOrNull()
        } ?: return
        events.clear(); list.takeLast(max).forEach { events.addLast(it) }
    }

    companion object { private val json = Json { ignoreUnknownKeys = true } }
}

object Telemetry {
    private val json = Json { ignoreUnknownKeys = true }
    private val email = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val bearer = Regex("(?i)(bearer\\s+|token[=:\"\\s]+)[A-Za-z0-9._\\-]{12,}")

    /** A position rounded to about 100 m: enough to know which slope, not where exactly. */
    fun rounded(c: Coordinate?): String? = c?.let { "${round(it.latitude * 1000) / 1000},${round(it.longitude * 1000) / 1000}" }

    /** Strips anything that looks like an email address or a token from free text. */
    fun scrub(s: String): String = s.replace(email, "<email>").replace(bearer, "$1<redacted>").take(500)

    /** An event with [data] made safe: values become JSON, strings scrubbed. */
    fun event(ts: Double, level: String, category: String, event: String, area: String?, data: Map<String, Any?>): LogEvent =
        LogEvent(ts, level, category, event, area, data.mapValues { (_, v) -> element(v) })

    private fun element(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is Boolean -> JsonPrimitive(v)
        is Int -> JsonPrimitive(v)
        is Long -> JsonPrimitive(v)
        is Double -> JsonPrimitive(if (v.isFinite()) round(v * 100) / 100 else null)
        is Float -> element(v.toDouble())
        is Number -> JsonPrimitive(v.toDouble())
        is Coordinate -> JsonPrimitive(rounded(v))
        is List<*> -> JsonArray(v.take(30).map { element(it) })
        else -> JsonPrimitive(scrub(v.toString()))
    }

    /** POST /api/logs body. */
    fun logsBody(events: List<LogEvent>, deviceId: String, platform: String, appVersion: String, build: String): String =
        json.encodeToString(JsonObject.serializer(), JsonObject(mapOf(
            "deviceId" to JsonPrimitive(deviceId), "platform" to JsonPrimitive(platform),
            "appVersion" to JsonPrimitive(appVersion), "build" to JsonPrimitive(build),
            "events" to JsonArray(events.map { json.encodeToJsonElement(LogEvent.serializer(), it) }),
        )))

    /** POST /api/queues body: the waits this phone measured. */
    fun queuesBody(area: String, queues: List<LiftQueue>): String =
        json.encodeToString(JsonObject.serializer(), JsonObject(mapOf(
            "area" to JsonPrimitive(area),
            "samples" to JsonArray(queues.map {
                JsonObject(mapOf("liftId" to JsonPrimitive(it.liftId), "wait" to JsonPrimitive(it.wait), "measuredAt" to JsonPrimitive(it.boardedAt)))
            }),
        )))

    /** GET /api/queues answer → live wait (s) per lift id. Low-confidence single samples count too. */
    fun parseLiveWaits(body: String): Map<String, Double> = runCatching {
        json.parseToJsonElement(body).jsonObject["lifts"]!!.jsonArray.mapNotNull { e ->
            val o = e.jsonObject
            val id = o["liftId"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val wait = o["wait"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            id to wait
        }.toMap()
    }.getOrDefault(emptyMap())
}

/**
 * [this] with what skiers are measuring now: a live wait replaces a report-based guess for that lift
 * (the longer of the two wins) and marks the lift live, so the itinerary says "~6 min wait · live".
 */
fun RoutingConditions.withLiveWaits(waits: Map<String, Double>): RoutingConditions {
    if (waits.isEmpty()) return this
    val q = queueDelay.toMutableMap()
    for ((id, w) in waits) q[id] = maxOf(q[id] ?: 0.0, w)
    return copy(queueDelay = q, liveQueues = liveQueues + waits.keys)
}
