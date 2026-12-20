package app.pistio.core.conditions

import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import app.pistio.core.i18n.Lang
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/*
 * Conditions at a ski area: the one-line summary under the resort name on the Ski tab, the panel it opens, and
 * the resort page (also reached from Explore). Data: GET /api/conditions (server/conditions.js). Fetched only
 * when the panel or page opens or the app comes to the front, and kept [ConditionsCache.FRESH_S]: never polled.
 */

/** Weather now at one reference point. */
@Serializable
data class WeatherNow(
    val alt: Int? = null,
    val tempC: Double? = null,
    /** WMO weather code (Open-Meteo). */
    val code: Int? = null,
    val windKmh: Double? = null,
    /** Snowfall today so far plus what's forecast for the rest of today (cm). */
    val snowCm: Double? = null,
)

@Serializable
data class ForecastDay(
    /** yyyy-mm-dd, the area's local day. */
    val day: String,
    val code: Int? = null,
    val hiC: Double? = null,
    val loC: Double? = null,
    val snowCm: Double? = null,
    val windKmh: Double? = null,
)

@Serializable
data class ReportCount(val kind: String, val n: Int)

/** Skier reports from the last 3 hours, counted by kind, most first. Never names. */
@Serializable
data class SkierReports(val count: Int = 0, val lastAt: Double? = null, val kinds: List<ReportCount> = emptyList())

@Serializable
data class Webcam(
    val id: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val alt: Double? = null,
    /** A still picture, when the source has one. */
    val imageUrl: String? = null,
    /** The owner's page: opened in the in-app browser (the picture stays on their site). */
    val pageUrl: String? = null,
    val source: String? = null,
    /** Suggested by me, not approved yet (only I see it). */
    val pending: Boolean? = null,
)

/** GET /api/conditions. */
@Serializable
data class ResortConditions(
    val top: WeatherNow? = null,
    val base: WeatherNow? = null,
    val forecast: List<ForecastDay> = emptyList(),
    val reports: SkierReports = SkierReports(),
    val webcams: List<Webcam> = emptyList(),
    /** Pistio skiers here today: a count only. */
    val skiersToday: Int = 0,
)

/** What the sky is doing, for an icon and a word. From the WMO code Open-Meteo sends. */
enum class Sky {
    CLEAR, PARTLY_CLOUDY, CLOUDY, FOG, DRIZZLE, RAIN, SNOW, STORM;

    fun label(lang: Lang): String {
        val ro = lang == Lang.RO
        return when (this) {
            CLEAR -> if (ro) "Senin" else "Sunny"
            PARTLY_CLOUDY -> if (ro) "Parțial noros" else "Partly cloudy"
            CLOUDY -> if (ro) "Noros" else "Cloudy"
            FOG -> if (ro) "Ceață" else "Fog"
            DRIZZLE -> if (ro) "Burniță" else "Drizzle"
            RAIN -> if (ro) "Ploaie" else "Rain"
            SNOW -> if (ro) "Ninge" else "Snow"
            STORM -> if (ro) "Furtună" else "Thunderstorm"
        }
    }

    companion object {
        fun of(code: Int?): Sky? = when (code) {
            null -> null
            0 -> CLEAR
            1, 2 -> PARTLY_CLOUDY
            3 -> CLOUDY
            45, 48 -> FOG
            in 51..57 -> DRIZZLE
            in 61..67, in 80..82 -> RAIN
            in 71..77, 85, 86 -> SNOW
            in 95..99 -> STORM
            else -> CLOUDY
        }
    }
}

/** The kinds skiers report ("How is it?"), as the server names them. */
enum class ReportKind(val wire: String) {
    SUNNY("sunny"), CLOUDY("cloudy"), FOG("fog"), SNOWING("snowing"), RAINING("raining"), WINDY("windy"),
    ICY("icy"), POWDER("powder"), SLUSHY("slushy"), HARD_PACKED("hard_packed");

    fun label(lang: Lang): String {
        val ro = lang == Lang.RO
        return when (this) {
            SUNNY -> if (ro) "soare" else "sunny"
            CLOUDY -> if (ro) "înnorat" else "cloudy"
            FOG -> if (ro) "ceață" else "foggy"
            SNOWING -> if (ro) "ninge" else "snowing"
            RAINING -> if (ro) "plouă" else "raining"
            WINDY -> if (ro) "vânt" else "windy"
            ICY -> if (ro) "gheață" else "icy"
            POWDER -> if (ro) "zăpadă pufoasă" else "powder"
            SLUSHY -> if (ro) "zăpadă umedă" else "slushy"
            HARD_PACKED -> if (ro) "zăpadă tare" else "hard-packed"
        }
    }

    companion object {
        fun of(wire: String): ReportKind? = entries.firstOrNull { it.wire == wire }
    }
}

object ConditionsText {
    private const val MINUS = "\u2212"

    fun temp(c: Double): String {
        val r = c.roundToInt()
        return if (r < 0) "$MINUS${abs(r)}°" else "$r°"
    }

    /** 1980 -> "2,000" (EN) / "2.000" (RO): reference heights read better rounded to 100 m. */
    fun height(m: Int, lang: Lang): String {
        val h = ((m / 100.0).roundToLong() * 100).toString()
        val sep = if (lang == Lang.RO) "." else ","
        return if (h.length > 3) h.dropLast(3) + sep + h.takeLast(3) else h
    }

    /** "−6° at 2,000 m · 12 cm new · 4 cams" (parts with no data are left out); null when there's nothing. */
    fun line(c: ResortConditions, lang: Lang): String? {
        val ro = lang == Lang.RO
        val parts = mutableListOf<String>()
        c.top?.tempC?.let { t ->
            parts += temp(t) + (c.top.alt?.let { (if (ro) " la " else " at ") + height(it, lang) + " m" } ?: "")
        }
        val snow = c.top?.snowCm ?: c.forecast.firstOrNull()?.snowCm
        if (snow != null && snow >= 1.0) parts += "${snow.roundToInt()} cm " + (if (ro) "noi" else "new")
        val cams = c.webcams.size
        if (cams > 0) parts += "$cams " + when {
            ro -> if (cams == 1) "cameră" else "camere"
            else -> if (cams == 1) "cam" else "cams"
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** "Sunny · wind 25 km/h". */
    fun detail(w: WeatherNow, lang: Lang): String? {
        val parts = listOfNotNull(Sky.of(w.code)?.label(lang), w.windKmh?.let { (if (lang == Lang.RO) "vânt " else "wind ") + "${it.roundToInt()} km/h" })
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** "Skiers say: sunny, icy." + "3 reports, last 12 min ago"; null with no reports. */
    fun reports(r: SkierReports, now: Double, lang: Lang): Pair<String, String>? {
        if (r.count == 0) return null
        val ro = lang == Lang.RO
        val kinds = r.kinds.take(2).mapNotNull { ReportKind.of(it.kind)?.label(lang) }
        val head = (if (ro) "Schiorii spun: " else "Skiers say: ") + kinds.joinToString(", ") + "."
        val n = if (ro) (if (r.count == 1) "1 părere" else "${r.count} păreri") else (if (r.count == 1) "1 report" else "${r.count} reports")
        val ago = r.lastAt?.let { ago(now - it, lang) }
        return head to (if (ago != null) "$n, " + (if (ro) "ultima $ago" else "last $ago") else n)
    }

    /** "just now", "12 min ago", "2 h ago". */
    fun ago(seconds: Double, lang: Lang): String {
        val ro = lang == Lang.RO
        val m = (seconds / 60).toInt()
        return when {
            m < 1 -> if (ro) "acum" else "just now"
            m < 60 -> if (ro) "acum $m min" else "$m min ago"
            else -> if (ro) "acum ${m / 60} h" else "${m / 60} h ago"
        }
    }

    /** "Today", "Mon"… for the forecast strip ([weekday] 1 = Monday … 7 = Sunday). */
    fun dayName(index: Int, weekday: Int, lang: Lang): String {
        val ro = lang == Lang.RO
        if (index == 0) return if (ro) "Azi" else "Today"
        val en = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        val r = listOf("Lun", "Mar", "Mie", "Joi", "Vin", "Sâm", "Dum")
        return (if (ro) r else en)[(weekday - 1).coerceIn(0, 6)]
    }
}

/** One lift as the reference-point picker sees it: its two stations, with heights when the map has them. */
data class LiftEnds(val bottom: Coordinate, val bottomAlt: Double?, val top: Coordinate, val topAlt: Double?)

/** A point on the mountain with its height (m). */
data class RefPoint(val at: Coordinate, val alt: Double)

/**
 * The two places the weather is shown for: the top (highest lift station, e.g. the gondola top at ~2,000 m,
 * not the town) and the base (lowest lift station). Null when the map has no heights.
 */
object ReferencePoints {
    fun top(lifts: List<LiftEnds>): RefPoint? = lifts.mapNotNull { l -> l.topAlt?.let { RefPoint(l.top, it) } }.maxByOrNull { it.alt }
    fun base(lifts: List<LiftEnds>): RefPoint? = lifts.mapNotNull { l -> l.bottomAlt?.let { RefPoint(l.bottom, it) } }.minByOrNull { it.alt }
}

/** The ski area as a circle for the server: its middle and radius (1–20 km). */
data class AreaCircle(val center: Coordinate, val radiusM: Double) {
    companion object {
        fun of(box: BoundingBox): AreaCircle {
            val c = box.center
            val half = c.distanceTo(Coordinate(box.maxLatitude, box.maxLongitude))
            return AreaCircle(c, min(20_000.0, max(1_000.0, half)))
        }
    }
}

object ConditionsQuery {
    private fun f(v: Double) = ((v * 10_000).roundToLong() / 10_000.0).toString()
    private fun p(r: RefPoint) = "${f(r.at.latitude)},${f(r.at.longitude)},${r.alt.roundToInt()}"

    /** The path for GET /api/conditions. */
    fun path(area: AreaCircle, top: RefPoint?, base: RefPoint?): String = buildString {
        append("/api/conditions?lat=${f(area.center.latitude)}&lon=${f(area.center.longitude)}&r=${area.radiusM.roundToInt()}")
        top?.let { append("&top=${p(it)}") }
        base?.let { append("&base=${p(it)}") }
    }
}

/** No polling: fetch when the panel/page opens or the app comes to the front, and only if older than this. */
object ConditionsCache {
    const val FRESH_S = 20 * 60.0
    fun isFresh(fetchedAt: Double?, now: Double): Boolean = fetchedAt != null && now - fetchedAt in 0.0..FRESH_S
}
