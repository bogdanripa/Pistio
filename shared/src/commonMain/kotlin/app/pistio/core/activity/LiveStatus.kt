package app.pistio.core.activity

import app.pistio.core.Coordinate
import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortMap
import kotlin.math.roundToInt

/**
 * The one status line of the live drawer: "Recording · Skiing", "Recording · On Chairlift 56 Miramonti",
 * "Recording · Paused", or "Recording · Starting…" while there isn't enough data to tell (null activity).
 */
object LiveStatus {
    fun line(activity: ActivityKind?, map: ResortMap?, at: Coordinate?, sp: Speech): String =
        sp.t("Recording", "Înregistrez") + " · " + what(activity, map, at, sp)

    /** The status line while the recording is paused: "Paused · resumes when you move" (auto) or "Paused" (by hand). */
    fun paused(reason: PauseReason?, sp: Speech): String =
        if (reason == PauseReason.AUTO) sp.t("Paused · resumes when you move", "Pauză · repornește când te miști")
        else sp.t("Paused", "Pauză")

    fun what(activity: ActivityKind?, map: ResortMap?, at: Coordinate?, sp: Speech): String {
        val near = if (map != null && at != null) map.nearestWay(at, 50.0) else null
        return when (activity) {
            null -> sp.t("Starting…", "Pornesc…")
            ActivityKind.LIFT -> near?.takeIf { it.isLift }?.let { sp.t("On ", "Pe ") + sp.shortName(it) } ?: sp.t("On a lift", "Pe lift")
            ActivityKind.SKIING -> near?.takeIf { !it.isLift && it.isNamed }?.let { sp.t("Skiing ", "Schiez pe ") + sp.shortName(it) }
                ?: sp.t("Skiing", "Schiez")
            ActivityKind.STOPPED -> if (map != null && at != null && map.nearestWay(at, 150.0) == null) sp.t("In the village", "În stațiune")
                else sp.t("Paused", "Pauză")
        }
    }

    /** "▲ 1,842 m", or null without an altitude. */
    fun altitude(metres: Double?): String? = metres?.let {
        val m = it.roundToInt()
        val s = if (m >= 1000) "${m / 1000},${(m % 1000).toString().padStart(3, '0')}" else "$m"
        "▲ $s m"
    }
}
