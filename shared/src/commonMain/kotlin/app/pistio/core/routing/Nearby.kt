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
            Need.TOILETS -> if (stepFreeOnly) s.texts.iDontKnowAnySlope
                else s.texts.iDontKnowAnyToilets
            Need.FOOD -> s.texts.iDontKnowAnywhereTo
            Need.DRINK -> s.texts.iDontKnowABar
        }
        val name = best.poi.displayName(s)
        val time = s.minutes(best.seconds)
        return when (need) {
            Need.TOILETS -> {
                val head = s.texts.nearestToiletsAbout(name = name, time = time)
                val level = when (best.poi.toiletLevel) {
                    ToiletLevel.SLOPE_LEVEL ->
                        if (best.poi.toiletSource == app.pistio.core.map.Provenance.INFERRED) s.texts.probablyAtSlopeLevel
                        else s.texts.atSlopeLevel
                    ToiletLevel.STAIRS -> s.texts.thereAreStairs
                    ToiletLevel.UNKNOWN -> s.texts.nobodyHasSaidYetIf
                }
                val stepFree = options.drop(1).firstOrNull { it.poi.toiletsAtSlopeLevel }
                    ?.takeIf { best.poi.toiletLevel != ToiletLevel.SLOPE_LEVEL }
                    ?.let { s.texts.atSlopeLevelAbout(poi = it.poi.displayName(s), minutes = s.minutes(it.seconds)) }
                head + level + stepFree.orEmpty()
            }
            Need.FOOD -> s.texts.nearestPlaceToEatAbout(name = name, time = time)
            Need.DRINK -> s.texts.nearestBarAbout(name = name, time = time)
        }
    }

    /** Title of a row in the results list. */
    fun title(option: NearbyOption, s: Speech): String = option.poi.displayName(s)

    /** Line under a row: "About 5 minutes · At slope level". */
    fun detail(option: NearbyOption, need: Need, s: Speech, away: Boolean = false): String {
        val time = s.minutes(option.seconds)
        // Away, the sheet already says times are from the middle of the area.
        val head = s.texts.aboutWithTime(time)
        if (need != Need.TOILETS) return head
        val level = when (option.poi.toiletLevel) {
            ToiletLevel.SLOPE_LEVEL -> s.texts.atSlopeLevelTitle
            ToiletLevel.STAIRS -> s.texts.stairs
            ToiletLevel.UNKNOWN -> s.texts.stairsNotKnown
        }
        return "$head · $level"
    }

    private fun PointOfInterest.displayName(s: Speech): String = name ?: when (kind) {
        PointOfInterest.Kind.RESTAURANT -> s.texts.aMountainRestaurant
        PointOfInterest.Kind.BAR -> s.texts.aBar
        PointOfInterest.Kind.TOILETS -> s.texts.publicToilets
        else -> displayName
    }
}
