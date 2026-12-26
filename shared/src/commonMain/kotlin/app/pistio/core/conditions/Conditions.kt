package app.pistio.core.conditions

import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.live.LiveBoard
import app.pistio.core.map.MapWay
import app.pistio.core.map.OperatingStatus
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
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
    /** Hours of sun while people ski, 9 to 16. Null from an older server or a kept copy. */
    val sunH: Double? = null,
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
    /** Where most slopes and lifts are: the line, the list and the forecast. Null for an area the server has no map of. */
    val mid: WeatherNow? = null,
    /** The highest and lowest lift stations. */
    val top: WeatherNow? = null,
    val base: WeatherNow? = null,
    val forecast: List<ForecastDay> = emptyList(),
    val reports: SkierReports = SkierReports(),
    val webcams: List<Webcam> = emptyList(),
    /** Pistio skiers here today: a count only. */
    val skiersToday: Int = 0,
    /** Today's skiing hours next to yesterday's (an older server sends none). */
    val compare: DayCompare? = null,
) {
    /** The one to show when there's room for one. */
    val main: WeatherNow? get() = mid ?: top
}

/** What the sky is doing, for an icon and a word. From the WMO code Open-Meteo sends. */
enum class Sky {
    CLEAR, PARTLY_CLOUDY, CLOUDY, FOG, DRIZZLE, RAIN, SNOW, STORM;

    fun label(lang: Lang): String {
        return when (this) {
            CLEAR -> lang.texts.sunny
            PARTLY_CLOUDY -> lang.texts.partlyCloudy
            CLOUDY -> lang.texts.cloudy
            FOG -> lang.texts.fog
            DRIZZLE -> lang.texts.drizzle
            RAIN -> lang.texts.rain
            SNOW -> lang.texts.snow
            STORM -> lang.texts.thunderstorm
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
        return when (this) {
            SUNNY -> lang.texts.sunnyLower
            CLOUDY -> lang.texts.cloudyLower
            FOG -> lang.texts.foggy
            SNOWING -> lang.texts.snowing
            RAINING -> lang.texts.raining
            WINDY -> lang.texts.windy
            ICY -> lang.texts.icyLower
            POWDER -> lang.texts.powder
            SLUSHY -> lang.texts.slushy
            HARD_PACKED -> lang.texts.hardPacked
        }
    }

    companion object {
        fun of(wire: String): ReportKind? = entries.firstOrNull { it.wire == wire }
    }
}

object ConditionsText {
    private const val MINUS = "\u2212"

    /** Always °C, wherever the phone is from: the whole app is metric (m, km/h, cm), so weather is too. */
    fun temp(c: Double): String {
        val r = c.roundToInt()
        return if (r < 0) "$MINUS${abs(r)}°" else "$r°"
    }

    /** 1980 -> "2,000" (EN) / "2.000" (RO): reference heights read better rounded to 100 m. */
    fun height(m: Int, lang: Lang): String {
        val h = ((m / 100.0).roundToLong() * 100).toString()
        return if (h.length > 3) h.dropLast(3) + lang.texts.thousandsSeparator + h.takeLast(3) else h
    }

    /** "−6°C at 2,000 m · 12 cm new · 4 cams" (parts with no data are left out); null when there's nothing. */
    fun line(c: ResortConditions, lang: Lang): String? {
        val parts = mutableListOf<String>()
        val w = c.main
        w?.tempC?.let { t ->
            parts += temp(t) + "C" + (w.alt?.let { (lang.texts.at) + height(it, lang) + " m" } ?: "")
        }
        val snow = w?.snowCm ?: c.forecast.firstOrNull()?.snowCm
        if (snow != null && snow >= 1.0) parts += "${snow.roundToInt()} cm " + (lang.texts.aNew)
        val cams = c.webcams.size
        if (cams > 0) parts += ConditionsWords.camCount(cams, Speech.of(lang))
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** "Sunny · wind 25 km/h". */
    fun detail(w: WeatherNow, lang: Lang): String? {
        val parts = listOfNotNull(Sky.of(w.code)?.label(lang), w.windKmh?.let { (lang.texts.wind) + "${it.roundToInt()}\u00A0km\u2060/\u2060h" })
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** "Skiers say: sunny, icy." + "3 reports, last 12 min ago"; null with no reports. */
    fun reports(r: SkierReports, now: Double, lang: Lang): Pair<String, String>? {
        if (r.count == 0) return null
        val kinds = r.kinds.take(2).mapNotNull { ReportKind.of(it.kind)?.label(lang) }
        val head = (lang.texts.skiersSay) + kinds.joinToString(", ") + "."
        val s = Speech.of(lang)
        val n = if (r.count == 1) s.texts.n1Report else s.texts.reports(r.count)
        val ago = r.lastAt?.let { ago(now - it, lang) }
        return head to (if (ago != null) "$n, " + (lang.texts.last(ago)) else n)
    }

    /** "just now", "12 min ago", "2 h ago". */
    fun ago(seconds: Double, lang: Lang): String {
        val m = (seconds / 60).toInt()
        return when {
            m < 1 -> lang.texts.justNow
            m < 60 -> lang.texts.minAgo(m)
            else -> lang.texts.hAgo(m / 60)
        }
    }

    /** "Today", "Mon"… for the forecast strip ([weekday] 1 = Monday … 7 = Sunday). */
    fun dayName(index: Int, weekday: Int, lang: Lang): String {
        val s = Speech.of(lang)
        if (index == 0) return s.texts.today
        return listOf(s.texts.mon, s.texts.tue, s.texts.wed, s.texts.thu, s.texts.fri, s.texts.sat,
            s.texts.sun)[(weekday - 1).coerceIn(0, 6)]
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
    fun path(area: AreaCircle, top: RefPoint?, base: RefPoint?, areaId: String? = null): String = buildString {
        append("/api/conditions?lat=${f(area.center.latitude)}&lon=${f(area.center.longitude)}&r=${area.radiusM.roundToInt()}")
        top?.let { append("&top=${p(it)}") }
        base?.let { append("&base=${p(it)}") }
        // The server knows the points of catalog areas better than the phone: it asks for them by id.
        areaId?.takeIf { id -> id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' } }?.let { append("&area=$it") }
    }
}

/** No polling: fetch when the panel/page opens or the app comes to the front, and only if older than this. */
object ConditionsCache {
    const val FRESH_S = 20 * 60.0
    fun isFresh(fetchedAt: Double?, now: Double): Boolean = fetchedAt != null && now - fetchedAt in 0.0..FRESH_S
}

// ---- Build 28 app side: what the screens need on top of the shared logic above. ----

/** What opens in the in-app browser: the owner's page, else the picture itself. */
val Webcam.openUrl: String? get() = pageUrl ?: imageUrl

/** A [ResortConditions] as kept on the phone, with when it was fetched (epoch s). */
@Serializable
data class CachedConditions(val c: ResortConditions, val fetchedAt: Double) {
    fun isFresh(now: Double): Boolean = ConditionsCache.isFresh(fetchedAt, now)
}

/** Which conditions to ask for: the area's circle plus its top and base reference points (see [ReferencePoints]). */
data class ConditionsAsk(val area: AreaCircle, val top: RefPoint?, val base: RefPoint?, val areaId: String? = null) {
    /** The GET path ([ConditionsQuery.path]). */
    val path: String get() = ConditionsQuery.path(area, top, base, areaId)

    /** One cache entry per area. */
    val key: String get() = "${(area.center.latitude * 1000).roundToLong()},${(area.center.longitude * 1000).roundToLong()}"

    companion object {
        fun of(box: BoundingBox): ConditionsAsk = ConditionsAsk(AreaCircle.of(box), null, null)
        fun of(info: ResortInfo): ConditionsAsk = of(info.box).copy(areaId = info.id)

        /** With the map: the highest lift top and the lowest lift bottom, with their heights. */
        fun of(info: ResortInfo, map: ResortMap?): ConditionsAsk {
            if (map == null) return of(info)
            val lifts = map.liftEnds
            val top = ReferencePoints.top(lifts)
            val base = ReferencePoints.base(lifts)?.takeIf { b -> top != null && top.alt - b.alt >= 150 }
            return ConditionsAsk(AreaCircle.of(map.boundingBox ?: info.box), top, base, info.id)
        }
    }
}

/**
 * Slope and lift counts for the resort page: plain totals, or "18/24 slopes · 9/11 lifts" when we know the status
 * of every one. OpenStreetMap only ever says "closed", for a few: that is not enough to say how many are open.
 */
data class AreaCounts(val slopes: Int, val slopesOpen: Int?, val lifts: Int, val liftsOpen: Int?) {
    fun label(s: Speech): String {
        val sl = if (slopesOpen != null) "$slopesOpen/$slopes" else "$slopes"
        val li = if (liftsOpen != null) "$liftsOpen/$lifts" else "$lifts"
        return s.texts.slopesLifts(sl = sl, li = li)
    }

    companion object {
        /** Slopes counted by name (a named slope drawn in several pieces is one), lifts one by one. */
        fun of(map: ResortMap): AreaCounts = of(map, null, 0.0)

        /** With what the resort says is open at [now], when it says so: its own counts, of its own list. */
        fun of(map: ResortMap, board: LiveBoard?, now: Double): AreaCounts {
            val mine = board?.takeIf { it.area == map.id }
            val slopes = mine?.count(lifts = false, now = now)
            val lifts = mine?.count(lifts = true, now = now)
            val c = drawn(map)
            return AreaCounts(slopes?.second ?: c.slopes, slopes?.first ?: c.slopesOpen, lifts?.second ?: c.lifts, lifts?.first ?: c.liftsOpen)
        }

        /** The same for a ski area whose map isn't on the phone: only what the resort says. Null when neither is there. */
        fun known(map: ResortMap?, board: LiveBoard?, now: Double): AreaCounts? {
            if (map != null) return of(map, board, now)
            if (board?.saysSomething(now) != true) return null
            return AreaCounts(board.total(lifts = false), board.count(lifts = false, now = now)?.first, board.total(lifts = true), board.count(lifts = true, now = now)?.first)
        }

        private fun drawn(map: ResortMap): AreaCounts {
            val pistes = map.ways.values.filter { it.type == WayType.PISTE && !it.closedForGood }
            val groups = pistes.groupBy { w -> if (w.isNamed) "n:${w.ref.orEmpty()}|${w.name.orEmpty()}" else "w:${w.id}" }
                .filter { (k, ws) -> k.startsWith("n:") || ws.sumOf { it.length } >= 300 }
            val lifts = map.ways.values.filter { it.type == WayType.LIFT && !it.closedForGood }
            fun known(ways: List<MapWay>) = ways.isNotEmpty() && ways.none { it.status == OperatingStatus.UNKNOWN }
            return AreaCounts(
                groups.size, if (known(groups.values.flatten())) groups.count { (_, ws) -> ws.any { it.status == OperatingStatus.OPEN } } else null,
                lifts.size, if (known(lifts)) lifts.count { it.status == OperatingStatus.OPEN } else null,
            )
        }
    }
}

/** Webcam problems people can report (POST /api/webcams/:id/report). */
enum class WebcamProblem(val key: String) {
    BROKEN("broken"),
    WRONG_PLACE("wrong_place"),
    PRIVATE("private"),
    OTHER("other");

    fun label(s: Speech): String = when (this) {
        BROKEN -> s.texts.itDoesntWork
        WRONG_PLACE -> s.texts.wrongPlace
        PRIVATE -> s.texts.showsPrivateProperty
        OTHER -> s.texts.somethingElse
    }
}

/** A day's temperatures within the week's, both 0 to 1 (see [ConditionsWords.tempBar]). */
data class TempBar(val from: Double, val to: Double)

/** The panel's and resort page's words, built on [ConditionsText] and [Sky]. */
object ConditionsWords {
    fun temp(c: Double?): String = c?.let { ConditionsText.temp(it) } ?: "–"
    fun line(c: ResortConditions, s: Speech): String? = ConditionsText.line(c, s.lang)
    fun weather(code: Int?, s: Speech): String = Sky.of(code)?.label(s.lang) ?: ""

    /** One symbol family for both apps: sun, partly, cloud, fog, rain, snow, storm. */
    fun symbol(code: Int?): String = when (Sky.of(code)) {
        Sky.CLEAR -> "sun"; Sky.PARTLY_CLOUDY -> "partly"; Sky.FOG -> "fog"; Sky.DRIZZLE, Sky.RAIN -> "rain"
        Sky.SNOW -> "snow"; Sky.STORM -> "storm"; else -> "cloud"
    }

    fun tileDetail(w: WeatherNow, s: Speech): String = ConditionsText.detail(w, s.lang) ?: ""
    /** Tile headings with the exact height: "TOP · 1,980 m". */
    fun topTitle(w: WeatherNow, s: Speech): String = listOfNotNull(s.texts.topCaps, w.alt?.let { exact(it, s) }).joinToString(" · ")
    fun baseTitle(w: WeatherNow, s: Speech): String = listOfNotNull(s.texts.base, w.alt?.let { exact(it, s) }).joinToString(" · ")

    private fun exact(m: Int, s: Speech): String {
        val h = m.toString()
        val sep = s.texts.thousandsSeparator
        return (if (h.length > 3) h.dropLast(3) + sep + h.takeLast(3) else h) + " m"
    }

    /** "NEXT 7 DAYS AT 2,000 m". */
    fun forecastTitle(c: ResortConditions, days: Int, s: Speech): String {
        val at = c.main?.alt?.let { ConditionsText.height(it, s.lang) + " m" }
        return if (at != null) s.texts.nextDaysAt(days = days, at = at) else s.texts.nextDays(days)
    }

    /** "Today", "Mon" … from "2026-12-21". */
    fun dayLabel(day: String, index: Int, s: Speech): String {
        val p = day.split('-').mapNotNull { it.toIntOrNull() }
        val weekday = if (p.size == 3) runCatching { kotlinx.datetime.LocalDate(p[0], p[1], p[2]).dayOfWeek.ordinal + 1 }.getOrNull() else null
        if (weekday == null && index > 0) return day.takeLast(5)
        return ConditionsText.dayName(index, weekday ?: 1, s.lang)
    }

    /** "3 cm"; "<1 cm" on a day that says it snows but brings next to nothing; null with no snow. */
    fun daySnowOrNull(d: ForecastDay): String? {
        val cm = d.snowCm?.roundToInt() ?: return null
        return if (cm >= 1) "$cm\u00A0cm" else if (Sky.of(d.code) == Sky.SNOW) "<1\u00A0cm" else null
    }
    /** The same where every day has a line for it: "–" with no snow. */
    fun daySnow(d: ForecastDay): String = daySnowOrNull(d) ?: "–"

    /** Where [d]'s low and high sit between the coldest and the warmest of the first [days] days, 0 to 1: the bar between the two. */
    fun tempBar(c: ResortConditions, d: ForecastDay, days: Int): TempBar? {
        val shown = c.forecast.take(days)
        val lo = shown.mapNotNull { it.loC }.minOrNull() ?: return null
        val hi = shown.mapNotNull { it.hiC }.maxOrNull() ?: return null
        val from = d.loC ?: return null
        val to = d.hiC ?: return null
        return if (hi > lo && to >= from) TempBar((from - lo) / (hi - lo), (to - lo) / (hi - lo)) else null
    }

    /** "5 h", next to a small sun; null when we don't know. */
    fun daySun(d: ForecastDay): String? = d.sunH?.let { "${it.roundToInt()}\u00A0h" }
    /** The same for a screen reader: "5 h of sun". */
    fun daySunSpoken(d: ForecastDay, s: Speech): String? = d.sunH?.let { s.texts.hoursOfSun(it.roundToInt()) }
    /** "Hours of sun between 9:00 and 16:00", under the forecast; null when no day has them. */
    fun sunNote(c: ResortConditions, s: Speech): String? = s.texts.hoursOfSunNote.takeIf { c.forecast.any { it.sunH != null } }

    fun reportsLine(r: SkierReports, now: Double, s: Speech): String? = ConditionsText.reports(r, now, s.lang)?.first
    fun reportsDetail(r: SkierReports, now: Double, s: Speech): String = ConditionsText.reports(r, now, s.lang)?.second
        ?: s.texts.noReportsFromTheMountain

    fun camCount(n: Int, s: Speech): String = s.texts.camsCount(n)

    /** "23 Pistio skiers today" (a count only, never names). */
    fun skiersToday(n: Int, s: Speech): String =
        s.texts.pistioSkiersTodayCount(n)
}
