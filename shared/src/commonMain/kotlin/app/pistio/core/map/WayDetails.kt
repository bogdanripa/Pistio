package app.pistio.core.map

import app.pistio.core.Geo
import app.pistio.core.i18n.Speech
import kotlin.math.roundToInt

/**
 * What a skier wants to know after tapping a slope or lift on the map: what it is, how long, and
 * where it leads ("at the bottom: Fortini Express, Grostè 1"), plus huts along it.
 */
data class WayDetails(
    val way: MapWay,
    /** "Red 53 Pradalago diretta" / "Roșie 53 Pradalago diretta". */
    val title: String,
    /** "Red slope · 2.1 km" / "Gondola · 8 seats · bubble · 1.5 km · about 5 min". */
    val facts: String,
    /** Slopes: lifts and slopes at the bottom. Lifts: slopes (and lifts) at the top. */
    val leadsTo: List<MapWay>,
    /** Lifts that bring you to the start of this slope, or slopes that end at this lift. */
    val reachedFrom: List<MapWay>,
    val huts: List<PointOfInterest>,
    /** "At the bottom" / "At the top" (and Romanian). */
    val leadsToLabel: String,
    val reachedFromLabel: String,
) {
    companion object {
        /** How close two ends must be to count as connected (stations are spread out). */
        internal const val LINK = 150.0
        private const val HUT = 80.0

        fun of(way: MapWay, map: ResortMap, speech: Speech): WayDetails {
            val start = way.geometry.first()
            val end = way.geometry.last()
            val others = map.catalog.filter { it.id != way.id }
            // Not the ones the skier said aren't there.
            val gone = map.notHere.filter { it.at.distanceTo(end) <= LINK }.mapNotNull { map.ways[it.wayId] }
                .flatMapTo(mutableSetOf()) { w -> map.slopePieces(w).map { it.id } }
            fun startsNear(c: app.pistio.core.Coordinate) = others.filter { it.geometry.first().distanceTo(c) <= LINK && it.id !in gone }
            fun endsNear(c: app.pistio.core.Coordinate) = others.filter { it.geometry.last().distanceTo(c) <= LINK }
            // Lifts first, then slopes from easiest. All of them: someone standing there counts.
            val order = compareBy<MapWay>({ !it.isLift }, { it.signedDifficulty?.ordinal ?: 9 }, { it.displayName })
            val leads = startsNear(end).sortedWith(order)
            // Lifts: the slopes that end at its bottom. Slopes: the lifts whose top is at its start.
            val from = (if (way.isLift) endsNear(start).filter { !it.isLift } else endsNear(start).filter { it.isLift })
                .sortedWith(order).take(6)
            val huts = map.pointsOfInterest
                .filter { (it.servesFood || it.servesDrinks || it.hasToilets) && Geo.distanceToPath(it.coordinate, way.geometry) <= HUT }
                .sortedBy { p -> way.geometry.indices.minBy { way.geometry[it].distanceTo(p.coordinate) } }
            return WayDetails(
                way = way,
                title = speech.shortName(way),
                facts = facts(way, speech),
                leadsTo = leads,
                reachedFrom = from,
                huts = huts,
                leadsToLabel = if (way.isLift) speech.texts.atTheTopTitle else speech.texts.atTheBottom,
                reachedFromLabel = if (way.isLift) speech.texts.slopesEndingHere
                    else speech.texts.liftsToItsStart,
            )
        }

        private fun facts(way: MapWay, s: Speech): String {
            val km = way.length / 1000
            val length = if (km >= 1) "${(km * 10).roundToInt() / 10.0} km" else "${(way.length / 10).roundToInt() * 10} m"
            val parts = mutableListOf<String>()
            when (way.type) {
                WayType.PISTE -> {
                    parts += way.signedDifficulty?.let { s.kindLabel(way).capitalizeFirst() }
                        ?: s.texts.slopeDifficultyUnknown
                    parts += length
                }
                WayType.LIFT -> {
                    parts += s.liftKind(way.liftType).capitalizeFirst()
                    way.occupancy?.let { parts += s.texts.seats(it) }
                    if (way.bubble == true) parts += s.texts.bubble
                    parts += length
                    way.liftType?.let { t ->
                        val min = ((way.length / t.lineSpeed) / 60).roundToInt().coerceAtLeast(1)
                        parts += s.texts.aboutMin(min)
                    }
                }
                WayType.CONNECTOR -> { parts += s.texts.linkPath; parts += length }
            }
            if (way.status == OperatingStatus.CLOSED) parts += s.texts.closedLower
            return parts.joinToString(" · ")
        }
    }
}
