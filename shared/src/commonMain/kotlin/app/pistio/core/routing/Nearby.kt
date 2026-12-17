package app.pistio.core.routing

import app.pistio.core.Coordinate
import app.pistio.core.i18n.Speech
import app.pistio.core.map.PointOfInterest
import app.pistio.core.map.ToiletLevel

/** What the skier is looking for. */
enum class Need { TOILETS, FOOD, DRINK }

data class NearbyOption(val poi: PointOfInterest, val seconds: Double)

/** The best few places for a [Need], fastest first (by skiing time, not as the crow flies), and what to say. */
data class NearbyResult(val need: Need, val options: List<NearbyOption>, val spoken: String) {
    val best: NearbyOption? get() = options.firstOrNull()
}

object Nearby {
    /**
     * Ranks by travel time from [from]: a hut 200 m uphill is far. For toilets, stairs cost extra
     * (ski boots), unknown a little; [stepFreeOnly] keeps only toilets known to be at slope level.
     */
    fun find(
        router: Router, from: Coordinate, need: Need, profile: SkierProfile, conditions: RoutingConditions,
        speech: Speech = Speech.EN, stepFreeOnly: Boolean = false, limit: Int = 3,
    ): NearbyResult {
        val tree = router.tree(from, profile, conditions)
        val fits = router.map.pointsOfInterest.filter { p ->
            when (need) {
                Need.TOILETS -> p.hasToilets && (!stepFreeOnly || p.toiletsAtSlopeLevel)
                Need.FOOD -> p.servesFood
                Need.DRINK -> p.servesDrinks
            }
        }
        fun penalty(p: PointOfInterest) = if (need != Need.TOILETS) 0.0 else when (p.toiletLevel) {
            ToiletLevel.SLOPE_LEVEL -> 0.0
            ToiletLevel.UNKNOWN -> 90.0
            ToiletLevel.STAIRS -> 240.0
        }
        val options = fits
            .filter { tree.isReachable(it.nodeId) }
            .map { NearbyOption(it, tree.costTo(it.nodeId)) }
            .sortedBy { it.seconds + penalty(it.poi) }
            .take(limit)
        return NearbyResult(need, options, describe(need, options, stepFreeOnly, speech))
    }

    fun describe(need: Need, options: List<NearbyOption>, stepFreeOnly: Boolean, s: Speech): String {
        val best = options.firstOrNull() ?: return when (need) {
            Need.TOILETS -> if (stepFreeOnly) s.t("I don't know any slope-level toilets near here yet.", "Nu știu încă nicio toaletă la nivelul pârtiei pe aici.")
                else s.t("I don't know any toilets near here yet.", "Nu știu încă nicio toaletă pe aici.")
            Need.FOOD -> s.t("I don't know anywhere to eat near here.", "Nu știu niciun loc de mâncat pe aici.")
            Need.DRINK -> s.t("I don't know a bar near here.", "Nu știu niciun bar pe aici.")
        }
        val name = best.poi.displayName(s)
        val time = s.minutes(best.seconds)
        return when (need) {
            Need.TOILETS -> {
                val head = s.t("Nearest toilets: $name, about $time.", "Cea mai apropiată toaletă: $name, la aproximativ $time.")
                val level = when (best.poi.toiletLevel) {
                    ToiletLevel.SLOPE_LEVEL ->
                        if (best.poi.toiletSource == app.pistio.core.map.Provenance.INFERRED) s.t(" Probably at slope level.", " Probabil la nivelul pârtiei.")
                        else s.t(" At slope level.", " La nivelul pârtiei.")
                    ToiletLevel.STAIRS -> s.t(" There are stairs.", " Sunt scări.")
                    ToiletLevel.UNKNOWN -> s.t(" Nobody has said yet if there are stairs.", " Încă nu știm dacă sunt scări.")
                }
                val stepFree = options.drop(1).firstOrNull { it.poi.toiletsAtSlopeLevel }
                    ?.takeIf { best.poi.toiletLevel != ToiletLevel.SLOPE_LEVEL }
                    ?.let { s.t(" At slope level: ${it.poi.displayName(s)}, about ${s.minutes(it.seconds)}.",
                        " La nivelul pârtiei: ${it.poi.displayName(s)}, la aproximativ ${s.minutes(it.seconds)}.") }
                head + level + stepFree.orEmpty()
            }
            Need.FOOD -> s.t("Nearest place to eat: $name, about $time.", "Cel mai apropiat loc de mâncat: $name, la aproximativ $time.")
            Need.DRINK -> s.t("Nearest bar: $name, about $time.", "Cel mai apropiat bar: $name, la aproximativ $time.")
        }
    }

    /** Title of a row in the results list. */
    fun title(option: NearbyOption, s: Speech): String = option.poi.displayName(s)

    /** Line under a row: "About 5 minutes · At slope level". */
    fun detail(option: NearbyOption, need: Need, s: Speech, away: Boolean = false): String {
        val time = s.minutes(option.seconds)
        // Away, the sheet already says times are from the middle of the area.
        val head = s.t("About $time", "Aproximativ $time")
        if (need != Need.TOILETS) return head
        val level = when (option.poi.toiletLevel) {
            ToiletLevel.SLOPE_LEVEL -> s.t("At slope level", "La nivelul pârtiei")
            ToiletLevel.STAIRS -> s.t("Stairs", "Cu scări")
            ToiletLevel.UNKNOWN -> s.t("Stairs not known", "Nu știm dacă sunt scări")
        }
        return "$head · $level"
    }

    private fun PointOfInterest.displayName(s: Speech): String = name ?: when (kind) {
        PointOfInterest.Kind.RESTAURANT -> s.t("a mountain restaurant", "un restaurant")
        PointOfInterest.Kind.BAR -> s.t("a bar", "un bar")
        PointOfInterest.Kind.TOILETS -> s.t("public toilets", "toalete publice")
        else -> displayName
    }
}
