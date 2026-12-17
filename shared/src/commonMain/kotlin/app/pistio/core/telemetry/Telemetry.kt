package app.pistio.core.telemetry

import app.pistio.core.Coordinate
import app.pistio.core.activity.LiftQueue
import app.pistio.core.routing.LiftWaits
import app.pistio.core.routing.RoutingConditions
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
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

    /** POST /api/queues body: the waits this phone measured, in this device's time zone. */
    fun queuesBody(area: String, queues: List<LiftQueue>): String = queuesBody(area, queues, emptyMap(), TimeZone.currentSystemDefault())

    /**
     * POST /api/queues body: the waits this phone measured, each with the ride (s, bottom to top) when known,
     * the local half hour it was measured in (`slot`, 0–47) and whether that was a weekday or the weekend
     * (`dayType` "wd"/"we"), so the server can learn each lift's usual wait by time of day.
     * [rides] (lift id → s) fills in a ride the queue itself doesn't know.
     */
    fun queuesBody(area: String, queues: List<LiftQueue>, rides: Map<String, Double>, zone: TimeZone): String =
        json.encodeToString(JsonObject.serializer(), JsonObject(mapOf(
            "area" to JsonPrimitive(area),
            "samples" to JsonArray(queues.map {
                val ride = (it.rideEnd - it.boardedAt).takeIf { r -> r > 0 } ?: rides[it.liftId]
                val (day, slot) = LiftWaits.slot(it.boardedAt, zone)
                JsonObject(buildMap {
                    put("liftId", JsonPrimitive(it.liftId))
                    put("wait", JsonPrimitive(it.wait))
                    put("measuredAt", JsonPrimitive(it.boardedAt))
                    if (ride != null) put("ride", JsonPrimitive(ride))
                    put("slot", JsonPrimitive(slot))
                    put("dayType", JsonPrimitive(day))
                })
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

    /** GET /api/queues answer → when each live wait was last measured (epoch s), from `lifts[].latestAt`. */
    fun parseLiveWaitTimes(body: String): Map<String, Double> = runCatching {
        json.parseToJsonElement(body).jsonObject["lifts"]!!.jsonArray.mapNotNull { e ->
            val o = e.jsonObject
            val id = o["liftId"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val at = o["latestAt"]?.jsonPrimitive ?: return@mapNotNull null
            val t = at.doubleOrNull?.let { if (it > 1e11) it / 1000 else it } // ms or s
                ?: runCatching { Instant.parse(at.content).toEpochMilliseconds() / 1000.0 }.getOrNull()
                ?: return@mapNotNull null
            id to t
        }.toMap()
    }.getOrDefault(emptyMap())

    /** GET /api/queues answer → the crowd's median ride (s) per lift id, from `rides: {liftId: seconds}`. */
    fun parseLiftRides(body: String): Map<String, Double> = runCatching {
        json.parseToJsonElement(body).jsonObject["rides"]!!.jsonObject.mapNotNull { (id, v) ->
            v.jsonPrimitive.doubleOrNull?.takeIf { it > 0 }?.let { id to it }
        }.toMap()
    }.getOrDefault(emptyMap())

    /** GET /api/queues answer → usual wait (s) per lift id per slot key ("we-21"), from `typical`. */
    fun parseTypical(body: String): Map<String, Map<String, Double>> = runCatching {
        slotTable(json.parseToJsonElement(body).jsonObject["typical"]!!.jsonObject)
    }.getOrDefault(emptyMap())

    /** GET /api/queues answer → `today`: how busy today is against usual, and the forecast for the rest of it. */
    fun parseToday(body: String): TodayQueues = runCatching {
        val o = json.parseToJsonElement(body).jsonObject["today"]!!.jsonObject
        TodayQueues(
            factor = o["factor"]?.jsonPrimitive?.doubleOrNull?.takeIf { it > 0 },
            samples = o["samples"]?.jsonPrimitive?.intOrNull ?: 0,
            lifts = (o["lifts"] as? JsonObject)?.mapNotNull { (id, v) -> v.jsonPrimitive.doubleOrNull?.takeIf { it > 0 }?.let { id to it } }?.toMap() ?: emptyMap(),
            forecast = (o["forecast"] as? JsonObject)?.let { slotTable(it) } ?: emptyMap(),
        )
    }.getOrDefault(TodayQueues())

    private fun slotTable(o: JsonObject): Map<String, Map<String, Double>> = o.mapNotNull { (id, v) ->
        val slots = (v as? JsonObject)?.mapNotNull { (k, w) -> (w as? JsonPrimitive)?.doubleOrNull?.let { k to it } }?.toMap()
        slots?.takeIf { it.isNotEmpty() }?.let { id to it }
    }.toMap()
}

/** Today's adjustment from GET /api/queues `today`: area factor, per-lift factors, forecast per lift per slot. */
data class TodayQueues(
    val factor: Double? = null,
    val samples: Int = 0,
    val lifts: Map<String, Double> = emptyMap(),
    val forecast: Map<String, Map<String, Double>> = emptyMap(),
)

/**
 * [this] with everything GET /api/queues said: live waits (with when they were measured, older than
 * [LiftWaits.LIVE_HORIZON] dropped), the crowd's ride times and the usual waits by time of day.
 */
fun RoutingConditions.withServerQueues(body: String, now: Double): RoutingConditions {
    val at = Telemetry.parseLiveWaitTimes(body)
    val live = Telemetry.parseLiveWaits(body).filterKeys { id -> at[id]?.let { now - it < LiftWaits.LIVE_HORIZON } ?: true }
    return withLiveWaits(live).copy(
        liveWaitAt = liveWaitAt + at.filterKeys { it in live },
        liftRides = liftRides + Telemetry.parseLiftRides(body),
        typicalWaits = typicalWaits + Telemetry.parseTypical(body),
    ).let { c ->
        val today = Telemetry.parseToday(body)
        c.copy(todayFactor = today.factor ?: c.todayFactor, liftTodayFactors = c.liftTodayFactors + today.lifts,
            forecastWaits = c.forecastWaits + today.forecast)
    }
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
