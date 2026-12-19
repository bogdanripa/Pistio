package app.pistio.core.social

import app.pistio.core.Coordinate
import app.pistio.core.i18n.Speech
import app.pistio.core.net.Backoff
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Where a skier is heading while navigating: the destination and when they should get there (epoch s, from their
 * own route on their own phone). Field names match the server's `heading` (PUT /api/location, GET /api/locations).
 */
@Serializable
data class HeadingTo(
    val name: String,
    val lat: Double,
    val lon: Double,
    /** "slope", "lift_bottom", "lift_top", "poi", "friend" or "place", as in [ShareDestination]. */
    val kind: String? = null,
    /** The slope, lift or hut id, so a friend's phone can match it on its own map. */
    val ref: String? = null,
    /** Expected arrival (epoch s). Absolute, so it stays right however late the fix reaches a friend. */
    val etaAt: Double? = null,
) {
    val coordinate: Coordinate get() = Coordinate(lat, lon)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** The server's `heading` object (as JSON text), or null when it's missing or unusable. */
        fun decode(s: String?): HeadingTo? = s?.takeIf { it.isNotBlank() && it != "null" }?.let {
            runCatching { json.decodeFromString(serializer(), it) }.getOrNull()
        }?.takeIf { it.name.isNotBlank() && !(it.lat == 0.0 && it.lon == 0.0) }
    }
}

/** My latest position for friends, as taken (epoch s [at]: when the fix was taken, not when it was sent). */
data class LiveFix(
    val lat: Double,
    val lon: Double,
    val alt: Double? = null,
    /** ActivityKind name: "SKIING", "LIFT", "STOPPED". */
    val activity: String,
    val way: String? = null,
    val battery: Int? = null,
    val area: String? = null,
    val at: Double,
    val heading: HeadingTo? = null,
    /** The phone is plugged in (a power bank on the lift), when known. */
    val charging: Boolean? = null,
    /** When today's recording started (epoch s): the server tells friends at the same area once. */
    val dayStart: Double? = null,
    /** The ski area's name, for that notice. */
    val areaName: String? = null,
) {
    val coordinate: Coordinate get() = Coordinate(lat, lon)
}

/**
 * The live channel: my position and where I'm heading, for friends at the same ski area. Small and frequent when
 * online, nothing when not:
 *
 * - Only the latest fix matters: [offer] replaces whatever is waiting, so a phone that was offline for an hour sends
 *   one position when it's back, not sixty.
 * - Battery first: at most one send every [movingIntervalS] (30 s) while moving, every [idleIntervalS] (5 min) while
 *   standing still or on the same spot. A new destination, or a change between skiing, lift and stopped, goes at the
 *   next [movingIntervalS] even when standing still, so friends see it.
 * - A failed send keeps the fix (unless a newer one came) and waits on a [Backoff] (15 s doubling to 5 min).
 *
 * The app calls [next] when it has a fix and on its regular tick (and when the connection comes back), sends what it
 * returns ([body] is the PUT /api/location JSON), then [sent] or [failed]. Times are epoch seconds. Not thread-safe.
 */
class LiveChannel(
    val movingIntervalS: Double = 30.0,
    val idleIntervalS: Double = 300.0,
    /** Moving less than this since the last sent fix is "the same spot". */
    val sameSpotM: Double = 25.0,
    /** The server hands out nothing older than 12 h. */
    val maxAgeS: Double = 12 * 3600.0,
) {
    val backoff = Backoff(baseS = 15.0, maxS = 300.0)

    /** The fix waiting to go (latest wins); null when friends already have my latest. */
    var pending: LiveFix? = null
        private set

    /** The last fix the server took. */
    var lastSent: LiveFix? = null
        private set
    private var lastSentAt = 0.0
    private var inFlight: LiveFix? = null

    fun offer(fix: LiveFix) {
        if (pending?.let { it.at > fix.at } == true) return
        pending = fix
    }

    /** What to send now, or null (nothing new, offline, too soon, or backing off). */
    fun next(now: Double, online: Boolean): LiveFix? {
        val p = pending ?: return null
        if (now - p.at > maxAgeS) { pending = null; return null }
        if (!online || inFlight != null || !backoff.ready(now)) return null
        if (now - lastSentAt < interval(p)) return null
        inFlight = p
        return p
    }

    /** How long to wait after the last send before [fix] may go. */
    fun interval(fix: LiveFix): Double {
        val last = lastSent ?: return 0.0
        if (fix.heading?.name != last.heading?.name || fix.activity != last.activity) return movingIntervalS
        val moved = fix.coordinate.distanceTo(last.coordinate) >= sameSpotM
        return if (moved && fix.activity != "STOPPED") movingIntervalS else idleIntervalS
    }

    fun sent(fix: LiveFix, now: Double) {
        inFlight = null
        lastSent = fix
        lastSentAt = now
        if (pending === fix || (pending?.at ?: Double.MAX_VALUE) <= fix.at) pending = null
        backoff.succeeded()
    }

    /** Sending [fix] failed with [status] (0: no answer). True when it's the first failure of a streak (log it). */
    fun failed(fix: LiveFix, status: Int, now: Double): Boolean {
        inFlight = null
        if (Backoff.isTransient(status)) return backoff.failed(now)
        // A real error (400) won't change by retrying this fix; a newer one may still go.
        if (pending === fix) pending = null
        return false
    }

    /** Signed out, sharing turned off: nothing waiting goes. */
    fun clear() { pending = null; inFlight = null }

    companion object {
        private val json = Json { explicitNulls = false }

        /** PUT /api/location body. `heading: null` clears a destination friends saw before. */
        fun body(fix: LiveFix): String = json.encodeToString(JsonObject.serializer(), buildJsonObject {
            put("lat", fix.lat)
            put("lon", fix.lon)
            fix.alt?.let { put("alt", it) }
            put("activity", fix.activity)
            fix.way?.let { put("way", it) }
            fix.battery?.let { put("battery", it) }
            fix.charging?.let { put("charging", it) }
            fix.dayStart?.let { put("dayStart", it) }
            fix.areaName?.let { put("areaName", it) }
            fix.area?.let { put("area", it) }
            put("at", fix.at)
            put("heading", fix.heading?.let { h -> json.encodeToJsonElement(HeadingTo.serializer(), h) } ?: kotlinx.serialization.json.JsonNull)
        })
    }
}

/** How a friend's battery reading is drawn: fill to the real %, colour by level, grey when it's old news. */
object BatteryGauge {
    enum class Tone { GOOD, LOW, CRITICAL, STALE }

    /** A reading older than this is greyed out and shows its age. */
    const val STALE_AFTER_S = 600.0

    fun level(percent: Int): Double = percent.coerceIn(0, 100) / 100.0

    fun isStale(updatedAt: Double, now: Double): Boolean = now - updatedAt > STALE_AFTER_S

    /** Green above 50, amber 20–50, red below 20; grey when stale. */
    fun tone(percent: Int, updatedAt: Double, now: Double): Tone = when {
        isStale(updatedAt, now) -> Tone.STALE
        percent > 50 -> Tone.GOOD
        percent >= 20 -> Tone.LOW
        else -> Tone.CRITICAL
    }

    /** "64%", or "64% · 25 min ago" when stale. */
    fun label(percent: Int, updatedAt: Double, now: Double, sp: Speech): String {
        val p = "${percent.coerceIn(0, 100)}%"
        return if (isStale(updatedAt, now)) "$p · ${FriendLive.ago(now - updatedAt, sp)}" else p
    }
}

/** The words for a friend's live state: how old it is, and where they're heading. */
object FriendLive {
    /** "just now", "3 min ago", "2 h ago" / "acum", "acum 3 min", "acum 2 h". */
    fun ago(seconds: Double, sp: Speech): String {
        val m = (seconds / 60).toInt()
        return when {
            m < 1 -> sp.t("just now", "acum")
            m < 60 -> sp.t("$m min ago", "acum $m min")
            else -> sp.t("${m / 60} h ago", "acum ${m / 60} h")
        }
    }

    /** "Heading to Rifugio Graffer" / "Merge spre Rifugio Graffer". */
    fun headingTitle(h: HeadingTo, sp: Speech): String = sp.t("Heading to ${h.name}", "Merge spre ${h.name}")

    /**
     * "ETA ~6 min", "arriving now", or "was due 10 min ago" (their phone hasn't said more since) / Romanian.
     * Null without an ETA.
     */
    fun etaText(h: HeadingTo, now: Double, sp: Speech): String? {
        val eta = h.etaAt ?: return null
        val left = eta - now
        return when {
            left >= 60 -> {
                val m = max(1, (left / 60).roundToInt())
                if (m < 60) sp.t("ETA ~$m min", "ajunge în ~$m min") else sp.t("ETA ~${m / 60} h ${m % 60} min", "ajunge în ~${m / 60} h ${m % 60} min")
            }
            left > -120 -> sp.t("arriving now", "ajunge acum")
            else -> sp.t("was due ${ago(-left, sp).removeSuffix(" ago")} ago", "trebuia să ajungă ${ago(-left, sp)}")
        }
    }

    /** "Heading to Rifugio Graffer · ETA ~6 min". */
    fun headingLine(h: HeadingTo, now: Double, sp: Speech): String =
        listOfNotNull(headingTitle(h, sp), etaText(h, now, sp)).joinToString(" · ")

    /** A destination is worth showing only while it can still be true: within an hour past its ETA, or of the fix. */
    fun headingCurrent(h: HeadingTo?, fixAt: Double, now: Double): Boolean {
        if (h == null) return false
        val until = (h.etaAt ?: fixAt) + 3600
        return now < until
    }

    /** "Live data from 14 min ago" for cached server data (lift waits) shown while offline / Romanian. */
    fun dataAge(seconds: Double, sp: Speech): String = sp.t("Updated ${ago(seconds, sp)}", "Actualizat ${ago(seconds, sp)}")
}

/** The state shown on the map's "Available offline" badge. */
enum class OfflineState {
    /** The area's slopes and lifts are on the phone: routing, guidance and recording work without signal. */
    AVAILABLE_OFFLINE,
    /** No connection right now, but the area is on the phone: everything on the mountain still works. */
    OFFLINE_READY,
    /** No connection and the area isn't on the phone. */
    OFFLINE_MISSING,
    /** Online, area still downloading. */
    DOWNLOADING;

    companion object {
        fun of(online: Boolean, areaSaved: Boolean): OfflineState = when {
            areaSaved && online -> AVAILABLE_OFFLINE
            areaSaved -> OFFLINE_READY
            online -> DOWNLOADING
            else -> OFFLINE_MISSING
        }
    }

    /** Badge text. [pending]: uploads waiting for a connection. */
    fun label(sp: Speech, pending: Int = 0): String = when (this) {
        AVAILABLE_OFFLINE -> sp.t("Available offline", "Disponibil offline")
        OFFLINE_READY -> sp.t("Offline · map on phone", "Offline · hartă pe telefon") +
            (if (pending > 0) sp.t(" · $pending to sync", " · $pending de trimis") else "")
        OFFLINE_MISSING -> sp.t("Offline · map not saved", "Offline · harta nu e salvată")
        DOWNLOADING -> sp.t("Saving for offline…", "Se salvează pentru offline…")
    }
}
