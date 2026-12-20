package app.pistio.core.conditions

import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import app.pistio.core.i18n.Speech
import app.pistio.core.map.OperatingStatus
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Conditions at a ski area (server/conditions.js, GET /api/conditions): weather at the top and the base, the
 * 7-day forecast at the top, what skiers on the mountain say, webcams and how many Pistio skiers are there today
 * (a count, never names). Fetched only when the Conditions panel or a resort page opens, or the app comes to the
 * front at a ski area; kept on the phone ([fetchedAt]) and never polled.
 */
@Serializable
data class Conditions(
    val top: WeatherNow? = null,
    val base: WeatherNow? = null,
    val forecast: List<ForecastDay> = emptyList(),
    val reports: Reports = Reports(),
    val webcams: List<Webcam> = emptyList(),
    val skiersToday: Int = 0,
    /** When this phone fetched it (epoch s); 0 straight from the server. */
    val fetchedAt: Double = 0.0,
) {
    /** Fresh enough to show without asking again (20 minutes, as the server caches the weather). */
    fun isFresh(now: Double): Boolean = now - fetchedAt < FRESH_S

    companion object {
        const val FRESH_S = 20 * 60.0
    }
}

@Serializable
data class WeatherNow(val alt: Int? = null, val tempC: Double? = null, val code: Int? = null, val windKmh: Double? = null, val snowCm: Double? = null)

@Serializable
data class ForecastDay(val day: String, val code: Int? = null, val hiC: Double? = null, val loC: Double? = null,
                       val snowCm: Double? = null, val windKmh: Double? = null)

@Serializable
data class ReportCount(val kind: String, val n: Int)

@Serializable
data class Reports(val count: Int = 0, val lastAt: Double? = null, val kinds: List<ReportCount> = emptyList())

@Serializable
data class Webcam(
    val id: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val alt: Double? = null,
    val imageUrl: String? = null,
    val pageUrl: String? = null,
    val source: String? = null,
    /** Suggested by me, not approved yet: only I see it. */
    val pending: Boolean? = null,
) {
    /** What opens in the in-app browser: the page, else the picture itself. */
    val openUrl: String? get() = pageUrl ?: imageUrl
}

/** "How is it?": what a skier on the mountain can say (POST /api/conditions/reports). */
enum class ReportKind(val key: String, val en: String, val ro: String) {
    SUNNY("sunny", "Sunny", "Soare"),
    CLOUDY("cloudy", "Cloudy", "Înnorat"),
    FOG("fog", "Fog", "Ceață"),
    SNOWING("snowing", "Snowing", "Ninge"),
    RAINING("raining", "Raining", "Plouă"),
    WINDY("windy", "Windy", "Vânt"),
    ICY("icy", "Icy", "Gheață"),
    POWDER("powder", "Powder", "Zăpadă pufoasă"),
    SLUSHY("slushy", "Slushy", "Zăpadă umedă"),
    HARD_PACKED("hard_packed", "Hard-packed", "Zăpadă tare");

    fun label(s: Speech): String = s.t(en, ro)

    companion object {
        fun of(key: String): ReportKind? = entries.firstOrNull { it.key == key }
    }
}

/** Webcam problems people can report (POST /api/webcams/:id/report). */
enum class WebcamProblem(val key: String, val en: String, val ro: String) {
    BROKEN("broken", "It doesn't work", "Nu merge"),
    WRONG_PLACE("wrong_place", "Wrong place", "Alt loc"),
    PRIVATE("private", "Shows private property", "Arată o proprietate privată"),
    OTHER("other", "Something else", "Altceva");

    fun label(s: Speech): String = s.t(en, ro)
}

/**
 * Where to ask about: the area's middle and radius (from its box), and the top and base reference points from
 * its map: the highest lift top station and the lowest lift bottom station, with their heights when known.
 */
data class ConditionsQuery(val center: Coordinate, val radius: Double, val top: RefPoint?, val base: RefPoint?) {
    data class RefPoint(val c: Coordinate, val alt: Double?)

    /** `lat=…&lon=…&r=…&top=lat,lon,alt&base=lat,lon,alt` */
    val queryString: String
        get() {
            fun f(v: Double, d: Int) = fmt(v, d)
            fun p(r: RefPoint) = "${f(r.c.latitude, 5)},${f(r.c.longitude, 5)}" + (r.alt?.let { ",${it.roundToInt()}" } ?: "")
            return buildString {
                append("lat=${f(center.latitude, 5)}&lon=${f(center.longitude, 5)}&r=${radius.roundToInt()}")
                top?.let { append("&top=${p(it)}") }
                base?.let { append("&base=${p(it)}") }
            }
        }

    /** The cache key: one per area. */
    val key: String get() = "${fmt(center.latitude, 3)},${fmt(center.longitude, 3)}"

    companion object {
        fun of(info: ResortInfo, map: ResortMap?): ConditionsQuery {
            val box = map?.boundingBox ?: info.box
            val c = box.center
            val corner = Coordinate(box.maxLatitude, box.maxLongitude)
            val radius = (c.distanceTo(corner)).coerceIn(1_000.0, 20_000.0)
            if (map == null) return ConditionsQuery(c, radius, null, null)
            val lifts = map.ways.values.filter { it.type == WayType.LIFT }.map { it.id }.toSet()
            val nodes = HashSet<Int>()
            for (e in map.edges) if (e.wayId in lifts) { nodes += e.from; nodes += e.to }
            val elevation = runCatching { map.elevation }.getOrNull()
            val known = nodes.mapNotNull { n -> elevation?.height(n)?.let { n to it } }
            val top = known.maxByOrNull { it.second }?.let { RefPoint(map.nodes[it.first], it.second) }
            val base = known.minByOrNull { it.second }?.let { RefPoint(map.nodes[it.first], it.second) }
            // Too close in height to tell apart (a single drag lift): only the top.
            val useBase = top != null && base != null && (top.alt ?: 0.0) - (base.alt ?: 0.0) >= 150
            return ConditionsQuery(c, radius, top, if (useBase) base else null)
        }

        fun of(info: ResortInfo): ConditionsQuery = of(info, null)

        fun fmt(v: Double, decimals: Int): String {
            var m = 1.0
            repeat(decimals) { m *= 10 }
            val r = kotlin.math.round(v * m) / m
            val s = r.toString()
            return if (s.contains('E')) r.toString() else s
        }
    }
}

/** Slope and lift counts for the resort page and the Ski tab: "18/24 slopes · 9/11 lifts" when the map knows what's open. */
data class AreaCounts(val slopes: Int, val slopesOpen: Int?, val lifts: Int, val liftsOpen: Int?) {
    fun label(s: Speech): String {
        val sl = if (slopesOpen != null) "$slopesOpen/$slopes" else "$slopes"
        val li = if (liftsOpen != null) "$liftsOpen/$lifts" else "$lifts"
        return s.t("$sl slopes · $li lifts", "$sl pârtii · $li instalații")
    }

    companion object {
        /** Slopes counted by name (a named slope drawn in several pieces is one), lifts one by one. */
        fun of(map: ResortMap): AreaCounts {
            val pistes = map.ways.values.filter { it.type == WayType.PISTE }
            val groups = pistes.groupBy { w -> if (w.isNamed) "n:${w.ref.orEmpty()}|${w.name.orEmpty()}" else "w:${w.id}" }
                .filter { (k, ws) -> k.startsWith("n:") || ws.sumOf { it.length } >= 300 }
            val lifts = map.ways.values.filter { it.type == WayType.LIFT }
            val statusKnown = map.ways.values.any { it.status != OperatingStatus.UNKNOWN }
            return AreaCounts(
                groups.size, if (statusKnown) groups.count { (_, ws) -> ws.any { it.status == OperatingStatus.OPEN } } else null,
                lifts.size, if (statusKnown) lifts.count { it.status == OperatingStatus.OPEN } else null,
            )
        }
    }
}

/** Every sentence the Conditions line, panel and resort page show, in both languages. */
object ConditionsText {
    /** "−6°" (a real minus sign). */
    fun temp(c: Double?): String {
        if (c == null) return "–"
        val r = c.roundToInt()
        return if (r < 0) "−${abs(r)}°" else "$r°"
    }

    /** "1,980 m" exactly, for a tile. */
    fun metres(m: Int?): String = m?.let { "${grouped(it)} m" } ?: ""

    /** "2,000 m": rounded to 100 m, for the line and the forecast heading. */
    fun roundMetres(m: Int?): String = m?.let { "${grouped(((it + 50) / 100) * 100)} m" } ?: ""

    private fun grouped(n: Int): String {
        val s = abs(n).toString()
        val out = StringBuilder()
        s.forEachIndexed { i, ch -> if (i > 0 && (s.length - i) % 3 == 0) out.append(','); out.append(ch) }
        return (if (n < 0) "-" else "") + out
    }

    /** Snow worth saying ("12 cm new"): a centimetre or more today. */
    fun newSnowCm(c: Conditions): Int? = (c.top?.snowCm ?: c.forecast.firstOrNull()?.snowCm)?.roundToInt()?.takeIf { it >= 1 }

    /** The Ski tab's line: "−6° at 2,000 m · 12 cm new · 4 cams". Null when there is nothing to say. */
    fun line(c: Conditions, s: Speech): String? {
        val parts = ArrayList<String>()
        c.top?.let { t -> if (t.tempC != null) parts += if (t.alt != null) s.t("${temp(t.tempC)} at ${roundMetres(t.alt)}", "${temp(t.tempC)} la ${roundMetres(t.alt)}") else temp(t.tempC) }
        newSnowCm(c)?.let { parts += s.t("$it cm new", "$it cm noi") }
        if (c.webcams.isNotEmpty()) parts += camCount(c.webcams.size, s)
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    fun camCount(n: Int, s: Speech): String = when (n) {
        1 -> s.t("1 cam", "1 cameră")
        else -> s.t("$n cams", "$n camere")
    }

    /** WMO weather code (Open-Meteo) in words: "Sunny", "Fog", "Snow showers". */
    fun weather(code: Int?, s: Speech): String = when (code) {
        null -> ""
        0 -> s.t("Sunny", "Senin")
        1 -> s.t("Mostly sunny", "Mai mult senin")
        2 -> s.t("Partly cloudy", "Parțial noros")
        3 -> s.t("Cloudy", "Înnorat")
        45, 48 -> s.t("Fog", "Ceață")
        in 51..57 -> s.t("Drizzle", "Burniță")
        in 61..67 -> s.t("Rain", "Ploaie")
        in 71..75, 77 -> s.t("Snow", "Ninsoare")
        in 80..82 -> s.t("Rain showers", "Averse")
        85, 86 -> s.t("Snow showers", "Averse de ninsoare")
        in 95..99 -> s.t("Thunderstorms", "Furtună")
        else -> ""
    }

    /** One symbol family for both apps: sun, partly, cloud, fog, rain, snow, storm. */
    fun symbol(code: Int?): String = when (code) {
        0, 1 -> "sun"
        2 -> "partly"
        3 -> "cloud"
        45, 48 -> "fog"
        in 51..67, in 80..82 -> "rain"
        in 71..77, 85, 86 -> "snow"
        in 95..99 -> "storm"
        else -> "cloud"
    }

    /** "Sunny · wind 25 km/h" under a tile's temperature. */
    fun tileDetail(w: WeatherNow, s: Speech): String {
        val words = weather(w.code, s)
        val wind = w.windKmh?.roundToInt()?.takeIf { it >= 10 }?.let { s.t("wind $it km/h", "vânt $it km/h") }
        return listOf(words, wind).filter { !it.isNullOrEmpty() }.joinToString(" · ")
    }

    /** Tile headings: "TOP · 1,980 m", "BASE · 1,400 m". */
    fun topTitle(w: WeatherNow, s: Speech): String = listOf(s.t("TOP", "SUS"), metres(w.alt)).filter { it.isNotEmpty() }.joinToString(" · ")
    fun baseTitle(w: WeatherNow, s: Speech): String = listOf(s.t("BASE", "JOS"), metres(w.alt)).filter { it.isNotEmpty() }.joinToString(" · ")

    /** "NEXT 7 DAYS AT 2,000 m". */
    fun forecastTitle(c: Conditions, days: Int, s: Speech): String {
        val at = c.top?.alt?.let { roundMetres(it) }
        return if (at != null) s.t("NEXT $days DAYS AT $at", "URMĂTOARELE $days ZILE LA $at") else s.t("NEXT $days DAYS", "URMĂTOARELE $days ZILE")
    }

    /** "Today", "Mon", "Tue" … from "2026-12-21". */
    fun dayLabel(day: String, index: Int, s: Speech): String {
        if (index == 0) return s.t("Today", "Azi")
        val dow = dayOfWeek(day) ?: return day.takeLast(5)
        val en = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        val ro = listOf("Lun", "Mar", "Mie", "Joi", "Vin", "Sâm", "Dum")
        return s.t(en[dow], ro[dow])
    }

    /** 0 = Monday. */
    fun dayOfWeek(day: String): Int? {
        val p = day.split('-').mapNotNull { it.toIntOrNull() }
        if (p.size != 3) return null
        return runCatching { kotlinx.datetime.LocalDate(p[0], p[1], p[2]).dayOfWeek.ordinal }.getOrNull()
    }

    /** "18 cm" for a forecast day with snow, "–" otherwise. */
    fun daySnow(d: ForecastDay): String = d.snowCm?.roundToInt()?.takeIf { it >= 1 }?.let { "$it cm" } ?: "–"

    /** "Skiers say: sunny, icy." or null when nobody said anything in the last 3 hours. */
    fun reportsLine(r: Reports, s: Speech): String? {
        val kinds = r.kinds.mapNotNull { ReportKind.of(it.kind) }.take(3)
        if (kinds.isEmpty()) return null
        val words = kinds.joinToString(", ") { it.label(s).lowercase() }
        return s.t("Skiers say: $words.", "Schiorii spun: $words.")
    }

    /** "3 reports, last 12 min ago" / "No reports in the last 3 hours". */
    fun reportsDetail(r: Reports, now: Double, s: Speech): String {
        if (r.count == 0 || r.lastAt == null) return s.t("No reports from the mountain in the last 3 hours", "Niciun raport de pe munte în ultimele 3 ore")
        val n = if (r.count == 1) s.t("1 report", "1 raport") else s.t("${r.count} reports", "${r.count} rapoarte")
        return "$n, " + ago(now - r.lastAt, s)
    }

    fun ago(seconds: Double, s: Speech): String {
        val m = (seconds / 60).roundToInt().coerceAtLeast(0)
        return when {
            m < 1 -> s.t("just now", "chiar acum")
            m < 60 -> s.t("last $m min ago", "ultimul acum $m min")
            else -> s.t("last ${m / 60} h ago", "ultimul acum ${m / 60} h")
        }
    }

    /** "23 Pistio skiers today" (a count only). */
    fun skiersToday(n: Int, s: Speech): String =
        if (n == 1) s.t("1 Pistio skier today", "1 schior Pistio azi") else s.t("$n Pistio skiers today", "$n schiori Pistio azi")
}

/**
 * The fresh-snow push (kind=snow) arrives silent with the area's place and a radius: the phone shows it only when
 * its last known position is that close. No position known: nothing shown (the server never knows where we are).
 */
object SnowPush {
    fun shouldShow(last: Coordinate?, lat: Double?, lon: Double?, radiusKm: Double?): Boolean {
        if (last == null || lat == null || lon == null) return false
        val r = (radiusKm ?: 250.0) * 1000
        return last.distanceTo(Coordinate(lat, lon)) <= r
    }

    fun shouldShow(last: Coordinate?, data: Map<String, String>): Boolean =
        shouldShow(last, data["lat"]?.toDoubleOrNull(), data["lon"]?.toDoubleOrNull(), data["radiusKm"]?.toDoubleOrNull())
}

/** The Conditions area for a position-free ski area box ("area near you"): its box middle and size. */
fun BoundingBox.conditionsQuery(): ConditionsQuery =
    ConditionsQuery(center, center.distanceTo(Coordinate(maxLatitude, maxLongitude)).coerceIn(1_000.0, 20_000.0), null, null)
