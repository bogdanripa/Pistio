package app.pistio.core.routing

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * The median Pistio skier: what "1×" means in Settings > Your pace. Worked out by the server about once a week from
 * the speeds the phones send ([PaceSync]), each skier counting once. Only for showing: the router never uses it.
 */
@Serializable
data class PaceReference(
    /** m/s per slope colour ([PaceBook.KEYS]) and [PaceBook.FLAT], counted like [PaceBook.speeds]. */
    val speeds: Map<String, Double> = emptyMap(),
    /** How many skiers are behind it. */
    val skiers: Int = 0,
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Until the server has enough skiers, and with no signal on a new phone: the median of the first five people
         * who skied with Pistio (Madonna di Campiglio, December 18–19, 2026; blues, reds, blacks and the flat).
         */
        val FIRST = PaceReference(mapOf("easy" to 3.95, "intermediate" to 5.15, "advanced" to 4.6, PaceBook.FLAT to 1.87), 5)

        /** The answer of POST /api/pace; [FIRST] stands in for a colour too few have skied. Null when it isn't one. */
        fun parse(body: String): PaceReference? {
            val r = runCatching { json.decodeFromString(serializer(), body) }.getOrNull() ?: return null
            val known = r.speeds.filterValues { it > 0 }
            return PaceReference(FIRST.speeds + known, if (known.isEmpty()) FIRST.skiers else r.skiers)
        }

        /** What this phone kept of the last answer. */
        fun decode(body: String?): PaceReference = body?.let { parse(it) } ?: FIRST
    }
}

/** Your pace to the server and the median skier back, in one small request: once a day, or when what it says changed. */
object PaceSync {
    const val EVERY_S = 24 * 3600.0

    /**
     * POST /api/pace. With [share] off, or after a reset, an empty pace: the server deletes what it had. A phone that
     * hasn't learned anything yet sends none, so it doesn't wipe what the same person's other phone sent.
     */
    fun body(book: PaceBook, base: SkierProfile, share: Boolean): String {
        val speeds = if (share) book.speeds(base) else emptyMap()
        val nothingYet = share && speeds.isEmpty() && book.learnedDays.isEmpty()
        return buildJsonObject {
            if (!nothingYet) putJsonObject("pace") {
                for ((k, v) in speeds) putJsonObject(k) {
                    put("speed", v)
                    put("seconds", (if (k == PaceBook.FLAT) book.walk else book.slopes.getValue(k)).seconds)
                }
            }
        }.let { json.encodeToString(JsonObject.serializer(), it) }
    }

    fun due(body: String, lastBody: String?, lastAt: Double, now: Double): Boolean =
        body != lastBody || now - lastAt >= EVERY_S || lastAt > now

    private val json = Json
}
