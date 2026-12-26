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
    /** Unique per event, so the server can drop one it already has (a retry after a lost reply, a relaunch). */
    val id: String? = null,
) {
    /**
     * As the serializer writes it, in a fraction of the time: that one tries every yes/no as a number first, and each
     * failed try is an exception.
     */
    internal fun json(): JsonObject = JsonObject(buildMap {
        put("ts", JsonPrimitive(ts)); put("level", JsonPrimitive(level)); put("category", JsonPrimitive(category)); put("event", JsonPrimitive(event))
        area?.let { put("area", JsonPrimitive(it)) }
        if (data.isNotEmpty()) put("data", JsonObject(data))
        id?.let { put("id", JsonPrimitive(it)) }
    })
}

/**
 * The apps' diagnostic log: events wait here (and on disk, via [encode]/[decode]) until a batch reaches the
 * server. Nothing is lost when offline or when the server isn't ready (404): the batch simply stays, and the
 * oldest events go first when the buffer is full.
 *
 * Sending: [claim] a batch, post it, then [sent] (2xx) or [failed]. Only one batch is out at a time, and
 * [sent] removes exactly the events of that batch (by id), even if the buffer overflowed meanwhile.
 * Callers should write [encode] to disk after every [sent], so a relaunch doesn't send them again.
 */
class LogBuffer(private val max: Int = 5000) {
    private val events = ArrayDeque<LogEvent>()
    private var inFlight: Set<String>? = null

    val size: Int get() = events.size

    fun add(e: LogEvent) {
        events.addLast(withId(e))
        while (events.size > max) events.removeFirst()
    }

    /** The next batch (not removed until [sent]). */
    fun batch(n: Int = 100): List<LogEvent> = events.take(n)

    /** The next batch to send, or empty when there's nothing to send or a batch is already out. */
    fun claim(n: Int = 100): List<LogEvent> {
        if (inFlight != null) return emptyList()
        // By size too: a batch the server finds too large would never go, and hold up everything after it.
        var size = 0
        val b = events.take(n).takeWhile { e -> (size == 0 || size + weight(e) <= MAX_BATCH).also { size += weight(e) } }
        if (b.isNotEmpty()) inFlight = b.mapNotNull { it.id }.toSet()
        return b
    }

    /** The server has [batch] (it answered 2xx): those events go. */
    fun sent(batch: List<LogEvent>) {
        val ids = batch.mapNotNull { it.id }.toSet()
        events.removeAll { it.id in ids }
        inFlight = null
    }

    /** Sending [batch] failed: it stays, to be sent later. */
    fun failed(@Suppress("UNUSED_PARAMETER") batch: List<LogEvent>) { inFlight = null }

    fun encode(): String = encode(snapshot())

    /** What's waiting now, to [encode] without holding up whoever logs next. */
    fun snapshot(): List<LogEvent> = events.toList()

    /** What an earlier run left goes before what was logged since: the apps read it off the main thread. */
    fun load(s: String?) {
        val list = s?.takeIf { it.isNotBlank() }?.let {
            runCatching { json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(LogEvent.serializer()), it) }.getOrNull()
        } ?: return
        putBefore(list)
    }

    /** [old] goes before what's here, the newest of it as far as there's room. */
    fun putBefore(old: List<LogEvent>) {
        old.takeLast((max - events.size).coerceAtLeast(0)).asReversed().forEach { events.addFirst(withId(it)) }
    }

    /** Roughly the event's length as JSON. */
    private fun weight(e: LogEvent): Int = 200 + e.data.entries.sumOf { (k, v) -> k.length + 4 + ((v as? JsonPrimitive)?.content?.length ?: 200) }

    private fun withId(e: LogEvent): LogEvent = if (e.id != null) e else e.copy(id = newId())

    companion object {
        /** Characters per batch, well under the server's 256 KB. */
        private const val MAX_BATCH = 100_000
        private val json = Json { ignoreUnknownKeys = true }

        fun encode(events: List<LogEvent>): String = JsonArray(events.map { it.json() }).toString()

        /**
         * While the app is on screen, logs go a few at a time with a rest in between: the phone is there for skiing
         * (Bogdan, 25 Dec 2026: "slowly, asynchronously", "w/o impacting the phone's performance").
         */
        const val SLOW_BATCH = 25
        const val SLOW_REST = 3 // seconds

        /** How long an event may wait before the buffer is written to disk (s): a long one, after hours offline, less often. */
        fun saveDelay(size: Int): Int = if (size > 500) 30 else 5

        /** 16 random hex digits. */
        fun newId(): String = kotlin.random.Random.nextLong().toULong().toString(16).padStart(16, '0')
    }
}

object Telemetry {
    private val json = Json { ignoreUnknownKeys = true }
    private val email = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val bearer = Regex("(?i)(bearer\\s+|token[=:\"\\s]+)[A-Za-z0-9._\\-]{12,}")

    /** A position rounded to about 100 m: enough to know which slope, not where exactly. */
    fun rounded(c: Coordinate?): String? = c?.let { "${round(it.latitude * 1000) / 1000},${round(it.longitude * 1000) / 1000}" }

    /** Strips anything that looks like an email address or a token from free text. */
    fun scrub(s: String): String = redact(s).take(500)

    internal fun redact(s: String): String = s.replace(email, "<email>").replace(bearer, "$1<redacted>")

    /** An event with [data] made safe: values become JSON, strings scrubbed. A crash keeps its whole `trace` or `stack`. */
    fun event(ts: Double, level: String, category: String, event: String, area: String?, data: Map<String, Any?>): LogEvent =
        // Where somebody dreams of skiing is theirs: a route preview says what happened, not at which resort.
        LogEvent(ts, level, category, event, area.takeIf { category != app.pistio.core.routing.RoutePreview.LOG }, data.mapValues { (k, v) ->
            if (category == "crash" && v is String && (k == "trace" || k == "stack")) JsonPrimitive(CrashTrace.clean(v)) else element(v)
        }, LogBuffer.newId())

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
        JsonObject(mapOf(
            "deviceId" to JsonPrimitive(deviceId), "platform" to JsonPrimitive(platform),
            "appVersion" to JsonPrimitive(appVersion), "build" to JsonPrimitive(build),
            "events" to JsonArray(events.map { it.json() }),
        )).toString()

    /** POST /api/queues body: the waits this phone measured, in this device's time zone. */
    fun queuesBody(area: String, queues: List<LiftQueue>): String = queuesBody(area, queues, emptyMap(), TimeZone.currentSystemDefault())

    /**
     * POST /api/queues body: the waits this phone measured, each with the ride (s, bottom to top) when known,
     * the lift's length (m) when known (the server checks the ride against it), the local half hour it was measured in (`slot`, 0–47) and whether that was a weekday or the weekend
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
                    it.liftLength?.takeIf { l -> l > 0 }?.let { l -> put("liftLength", JsonPrimitive(round(l))) }
                    it.alone?.let { a -> put("alone", JsonPrimitive(a)) }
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
