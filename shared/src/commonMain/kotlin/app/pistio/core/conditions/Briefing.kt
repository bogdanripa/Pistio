package app.pistio.core.conditions

import app.pistio.core.i18n.Speech
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

/*
 * Today's skiing hours next to yesterday's: what the 7 AM briefing (server/briefing.js) opens, first on the resort
 * page. Same hours (9 to 16) and same height on both days. Yesterday is a weather-model estimate and says so; a
 * number we don't have is left out, never guessed.
 */

/** One day's skiing hours: average temperatures, the sky most of the time, hours of actual sunshine. */
@Serializable
data class SkiHours(val tempC: Double? = null, val feelsC: Double? = null, val code: Int? = null, val sunH: Double? = null)

/** The `compare` part of GET /api/conditions. */
@Serializable
data class DayCompare(
    /** The ski area's local day (yyyy-mm-dd) [today] is about. */
    val day: String,
    val utcOffsetS: Int = 0,
    val alt: Int? = null,
    val today: SkiHours,
    val yesterday: SkiHours? = null,
) {
    /** False for a copy kept from another day: "today" would be wrong. */
    fun isCurrent(now: Double): Boolean =
        (Instant.fromEpochMilliseconds((now * 1000).toLong()) + utcOffsetS.seconds).toLocalDateTime(TimeZone.UTC).date.toString() == day
}

/** One line of the comparison. [change] is null without yesterday, or for the sky (it has no difference to show). */
data class CompareRow(val key: String, val label: String, val today: String, val yesterday: String?, val change: String?, val up: Boolean)

object BriefingWords {
    /** °F where people use it; everywhere else °C. [country]: ISO code of the phone's region. */
    fun usesFahrenheit(country: String?): Boolean = country?.uppercase() in
        setOf("US", "PR", "GU", "VI", "AS", "MP", "BS", "BZ", "KY", "PW", "LR", "FM", "MH")

    private fun deg(c: Double, f: Boolean) = (if (f) c * 1.8 + 32 else c).roundToInt()
    private fun num(v: Int) = if (v < 0) "\u2212${abs(v)}" else "$v"
    private fun diff(v: Int, unit: String, s: Speech) = if (v == 0) s.t("same", "la fel") else (if (v > 0) "+" else "\u2212") + "${abs(v)}$unit"

    /** "Warmer and sunnier"; "Much like yesterday"; null when there is nothing to compare with. */
    fun headline(c: DayCompare, f: Boolean, s: Speech): String? {
        val y = c.yesterday ?: return null
        val dt = if (c.today.tempC != null && y.tempC != null) deg(c.today.tempC, f) - deg(y.tempC, f) else null
        val ds = if (c.today.sunH != null && y.sunH != null) c.today.sunH.roundToInt() - y.sunH.roundToInt() else null
        val words = listOfNotNull(
            dt?.takeIf { it != 0 }?.let { if (it > 0) s.t("warmer", "mai cald") else s.t("colder", "mai frig") },
            ds?.takeIf { it != 0 }?.let { if (it > 0) s.t("sunnier", "mai mult soare") else s.t("cloudier", "mai mulți nori") },
        )
        if (words.isEmpty()) return if (dt == 0 && ds == 0) s.t("Much like yesterday", "Cam ca ieri") else null
        return words.joinToString(s.t(" and ", " și ")).replaceFirstChar { it.uppercase() }
    }

    fun rows(c: DayCompare, f: Boolean, s: Speech): List<CompareRow> {
        val t = c.today
        val y = c.yesterday
        val unit = if (f) "°F" else "°C"
        fun temp(key: String, label: String, a: Double?, b: Double?) = a?.let {
            val d = b?.let { deg(a, f) - deg(b, f) }
            CompareRow(key, label, num(deg(a, f)) + unit, b?.let { num(deg(it, f)) + unit }, d?.let { diff(it, "°", s) }, (d ?: 0) > 0)
        }
        return listOfNotNull(
            temp("temp", s.t("Temperature", "Temperatură"), t.tempC, y?.tempC),
            temp("feels", s.t("Feels like", "Se simte ca"), t.feelsC, y?.feelsC),
            t.code?.let { CompareRow("sky", s.t("Sky", "Cer"), ConditionsWords.weather(it, s), y?.code?.let { b -> ConditionsWords.weather(b, s) }, null, false) },
            t.sunH?.let { a ->
                val d = y?.sunH?.let { a.roundToInt() - it.roundToInt() }
                CompareRow("sun", s.t("Sunshine", "Soare"), "${a.roundToInt()}\u00A0h", y?.sunH?.let { "${it.roundToInt()}\u00A0h" }, d?.let { diff(it, "\u00A0h", s) }, (d ?: 0) > 0)
            },
        )
    }

    /** "TODAY VS YESTERDAY · 2,500 m". */
    fun title(c: DayCompare, s: Speech): String = listOfNotNull(
        if (c.yesterday != null) s.t("TODAY VS YESTERDAY", "AZI FAȚĂ DE IERI") else s.t("TODAY ON THE SLOPES", "AZI PE PÂRTIE"),
        c.alt?.let { ConditionsText.height(it, s.lang) + "\u00A0m" },
    ).joinToString(" · ")

    fun todayTitle(s: Speech) = s.t("Today, forecast", "Azi, prognoză")
    fun yesterdayTitle(s: Speech) = s.t("Yesterday, estimated", "Ieri, estimat")

    fun note(c: DayCompare, s: Speech): String = if (c.yesterday != null)
        s.t("Average for 9:00 to 16:00. Yesterday is estimated from weather models.", "Media între 9:00 și 16:00. Ziua de ieri e estimată din modele meteo.")
    else s.t("Average for 9:00 to 16:00. Yesterday's weather isn't available.", "Media între 9:00 și 16:00. Vremea de ieri nu e disponibilă.")
}
