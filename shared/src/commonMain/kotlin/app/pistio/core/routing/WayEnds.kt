package app.pistio.core.routing

import app.pistio.core.Coordinate
import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay
import app.pistio.core.map.ResortMap

/** Which end of a slope or lift to go to. */
enum class WayEnd { TOP, BOTTOM }

/** One end to offer: where it is, what to call it, and how long it takes to get there. */
data class EndOption(val end: WayEnd, val coordinate: Coordinate, val label: String, val name: String, val route: Route?)

/**
 * "Take me to red 77": top or bottom? A slope starts at its top and ends at its bottom; a lift is boarded at
 * its bottom station and reaching its top means riding it.
 */
object WayEnds {
    fun coordinate(way: MapWay, end: WayEnd): Coordinate = when {
        way.isLift -> if (end == WayEnd.TOP) way.geometry.last() else way.geometry.first()
        else -> if (end == WayEnd.TOP) way.geometry.first() else way.geometry.last()
    }

    /** The button: "Top of red 77" / "Bottom station". */
    fun label(way: MapWay, end: WayEnd, sp: Speech): String = when {
        way.isLift && end == WayEnd.TOP -> sp.t("Top station", "Stația de sus")
        way.isLift -> sp.t("Bottom station", "Stația de jos")
        end == WayEnd.TOP -> sp.t("Top of ${sp.shortName(way)}", "Sus pe ${sp.shortName(way)}")
        else -> sp.t("Bottom of ${sp.shortName(way)}", "Jos la ${sp.shortName(way)}")
    }

    /** The destination's name in guidance and the route card. */
    fun name(way: MapWay, end: WayEnd, sp: Speech): String {
        val n = sp.nickname(way) ?: sp.shortName(way)
        return when (end) {
            WayEnd.TOP -> sp.t("the top of $n", "$n, sus")
            WayEnd.BOTTOM -> if (way.isLift) n else sp.t("the bottom of $n", "$n, jos")
        }
    }

    /** Both ends with their routes from [from] (null routes when there is no way, or no fix yet). */
    fun options(way: MapWay, map: ResortMap, router: Router?, from: Coordinate?, profile: SkierProfile,
                conditions: RoutingConditions, sp: Speech): List<EndOption> =
        listOf(WayEnd.TOP, WayEnd.BOTTOM).map { end ->
            val c = coordinate(way, end)
            val route = if (router != null && from != null) map.nearestNode(c)?.let { router.directions(from, it, profile, conditions) } else null
            EndOption(end, c, label(way, end, sp), name(way, end, sp), route)
        }

    private val topWords = Regex("\\b(top|summit|upper|up top|sus|vârf|varf|vârful|varful|capătul de sus|capatul de sus)\\b")
    private val bottomWords = Regex("\\b(bottom|base|foot|lower|jos|bază|baza|baza ei|capătul de jos|capatul de jos|poale)\\b")

    /** "Top", "the bottom", "sus": the answer to "Top or bottom?", or an end named in the request itself. */
    fun parse(text: String): WayEnd? {
        val t = text.lowercase()
        val top = topWords.containsMatchIn(t)
        val bottom = bottomWords.containsMatchIn(t)
        return when {
            top && !bottom -> WayEnd.TOP
            bottom && !top -> WayEnd.BOTTOM
            else -> null
        }
    }
}
