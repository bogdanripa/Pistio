package app.pistio.core.routing

import app.pistio.core.i18n.Speech
import app.pistio.core.map.WayType
import kotlin.math.max
import kotlin.math.roundToInt

/** The numbers shown before "Go" and while guiding, and when a different way has become clearly faster. */
object RouteAdvice {
    /** Lifts to ride on [route]. */
    fun lifts(route: Route): Int = route.steps.count { it.type == WayType.LIFT }

    /** "≈ 18 min" (rounded up to a minute). */
    fun about(seconds: Double): String {
        val m = max(1, (seconds / 60).roundToInt())
        return if (m < 60) "≈ $m min" else "≈ ${m / 60} h ${(m % 60).toString().padStart(2, '0')}"
    }

    /** "≈ 18 min · arrive 14:32" ([clock] is the arrival time, formatted by the app). */
    fun etaLine(seconds: Double, clock: String, sp: Speech): String = about(seconds) + " · " + sp.t("arrive ", "ajungi la ") + clock

    /** "3.2 km · 2 lifts". */
    fun detailLine(route: Route, sp: Speech): String {
        val km = if (route.distance >= 1000) "${(route.distance / 100).roundToInt() / 10.0} km" else "${route.distance.roundToInt()} m"
        val n = lifts(route)
        val l = when (n) { 0 -> sp.t("no lifts", "fără lift"); 1 -> sp.t("1 lift", "1 lift"); else -> sp.t("$n lifts", "$n lifturi") }
        return "$km · $l"
    }

    /**
     * Seconds saved by switching to [alternative] when the current way still needs [remaining] seconds, or null when
     * it isn't worth bothering the skier (at least 3 min and 15% faster, and really a different way).
     */
    fun savings(remaining: Double, current: Route, alternative: Route): Double? {
        val saved = remaining - alternative.duration
        if (saved < max(180.0, remaining * 0.15)) return null
        val now = current.steps.map { it.wayId }.toSet()
        if (alternative.steps.filter { it.type != WayType.CONNECTOR }.all { it.wayId in now }) return null
        return saved
    }

    /** What makes the alternative different: its first lift or run not on the current route ("Chairlift 38 Spinale"). */
    fun via(current: Route, alternative: Route): String? {
        val now = current.steps.map { it.wayId }.toSet()
        return alternative.steps.firstOrNull { it.type != WayType.CONNECTOR && it.wayId !in now }?.title
    }

    /** "Faster route via Chairlift 38, saves 6 min". */
    fun fasterLine(saved: Double, via: String?, sp: Speech): String {
        val m = max(1, (saved / 60).roundToInt())
        return sp.t("Faster route", "Traseu mai rapid") + (via?.let { sp.t(" via ", " prin ") + it } ?: "") + sp.t(", saves $m min", ", câștigi $m min")
    }
}
