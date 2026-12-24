package app.pistio.core.community

import app.pistio.core.Coordinate
import app.pistio.core.TrackPoint
import app.pistio.core.i18n.Speech
import app.pistio.core.map.Places
import app.pistio.core.map.PointOfInterest
import app.pistio.core.map.Provenance
import app.pistio.core.map.ResortMap
import app.pistio.core.map.ToiletLevel
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What someone standing there says about the toilets. */
@Serializable
enum class ToiletAnswer { SLOPE_LEVEL, STAIRS, NO_TOILETS }

/** A restaurant, bar or toilets someone stands at and the map doesn't have. Kept as [Contribution.value]. */
@Serializable
data class MissingPlace(
    val kind: PointOfInterest.Kind,
    /** What's on the sign; empty when they didn't say. */
    val name: String = "",
    /** The toilets there, or how to get to them when that's what it is. Null: not said. */
    val toilets: ToiletAnswer? = null,
) {
    fun poi(id: String, at: Coordinate, node: Int): PointOfInterest {
        val wc = kind == PointOfInterest.Kind.TOILETS
        return PointOfInterest(id, kind, name.trim().ifEmpty { null }, at, node,
            toilets = if (wc) true else toilets?.let { it != ToiletAnswer.NO_TOILETS },
            toiletLevel = when (toilets) {
                ToiletAnswer.SLOPE_LEVEL -> ToiletLevel.SLOPE_LEVEL
                ToiletAnswer.STAIRS -> ToiletLevel.STAIRS
                else -> ToiletLevel.UNKNOWN
            },
            toiletSource = if (wc || toilets != null) Provenance.COMMUNITY else null)
    }
}

/** Whether a place can be added from where they are now. */
enum class SpotState { READY, LOOKING, UNSURE, MOVING, AWAY }

data class PlaceSpot(val state: SpotState, /** Where it goes: only when [SpotState.READY]. */ val at: Coordinate? = null) {
    fun text(sp: Speech): String = when (state) {
        SpotState.READY -> sp.texts.placeHere
        SpotState.LOOKING -> sp.texts.placeLooking
        SpotState.UNSURE -> sp.texts.placeUnsure
        SpotState.MOVING -> sp.texts.placeMoving
        SpotState.AWAY -> sp.texts.youCanReportOnceYoure
    }
}

/**
 * "Add a restaurant or toilets here" (Bogdan: "when stationary, if it's not on the map; like Waze"): they stand at it,
 * so where it is comes from their phone. It's on their own map at once, and routes and "nearest toilets" use it; the
 * team gets it ([ProblemReport.place]), and everyone does once a second skier or one of us says the same
 * (server/foundplaces.js).
 */
object MapPlaces {
    /** Two of a kind this close (m) are the same one: GPS next to a wall is 10 to 20 m off, for each of the two. */
    const val SAME = 40.0
    /** Toilets this close (m) to a hut that has some are that hut's, as when the map is read ([app.pistio.core.map.OsmImporter]). */
    private const val HUT = 60.0
    /** A fix worse than this (m) would put it at the wrong building. */
    private const val SHARP = 35.0
    /** Slower than this (m/s) is standing there: GPS drifts a little. */
    private const val STANDING = 1.5
    /** How long (s) before the form opened a fix may be from: without moving there are no new ones. */
    private const val JUST_BEFORE = 60.0
    private const val MINE = "mine-"
    private val json = Json { ignoreUnknownKeys = true }

    fun isFood(kind: PointOfInterest.Kind): Boolean = kind == PointOfInterest.Kind.RESTAURANT || kind == PointOfInterest.Kind.BAR

    /**
     * Where they stand, from what the recorder last had and the sharp fix asked for when the form [opened].
     * [gaveUp]: that one isn't coming.
     */
    fun spot(map: ResortMap?, fixes: List<TrackPoint>, opened: Double, now: Double, gaveUp: Boolean): PlaceSpot {
        val recent = fixes.filter { it.time >= opened - JUST_BEFORE }
        val last = recent.maxByOrNull { it.time } ?: return PlaceSpot(if (gaveUp) SpotState.UNSURE else SpotState.LOOKING)
        if ((last.speed ?: 0.0) >= STANDING) return PlaceSpot(SpotState.MOVING)
        // A rough newer fix doesn't spoil a sharp one from the same spot.
        val best = recent.filter { (it.speed ?: 0.0) < STANDING && (it.horizontalAccuracy ?: SHARP) <= SHARP &&
            it.coordinate.distanceTo(last.coordinate) <= (last.horizontalAccuracy ?: 0.0) + SHARP }.maxByOrNull { it.time }
            ?: return PlaceSpot(if (gaveUp) SpotState.UNSURE else SpotState.LOOKING)
        if (!LiveReports.onSite(map, best.coordinate, best.time, now)) return PlaceSpot(SpotState.AWAY)
        return PlaceSpot(SpotState.READY, best.coordinate)
    }

    /** The one [map] already has at [at], or null: then it's new. */
    fun known(map: ResortMap, m: MissingPlace, at: Coordinate): PointOfInterest? {
        val name = m.name.trim()
        fun same(p: PointOfInterest): Boolean {
            val d = p.coordinate.distanceTo(at)
            if (!isFood(m.kind)) return p.kind == m.kind && d <= SAME || p.hasToilets && d <= HUT
            val called = p.name
            return isFood(p.kind) && (d <= SAME && (name.isEmpty() || called == null) ||
                d <= 100 && name.isNotEmpty() && called != null && Places.fold(name) == Places.fold(called))
        }
        return map.pointsOfInterest.filter(::same).minByOrNull { it.coordinate.distanceTo(at) }
    }

    fun missing(m: MissingPlace, at: Coordinate, resortId: String, user: String, now: Double): Contribution =
        Contribution.create(ContributionKind.POINT_OF_INTEREST, resortId, null, at,
            json.encodeToString(MissingPlace.serializer(), m.copy(name = m.name.trim(), toilets = m.toilets.takeIf { it != ToiletAnswer.NO_TOILETS || isFood(m.kind) })), user, now)

    fun place(c: Contribution): MissingPlace? =
        if (c.kind != ContributionKind.POINT_OF_INTEREST) null else runCatching { json.decodeFromString(MissingPlace.serializer(), c.value) }.getOrNull()

    /** What I added that is now [poi], or null when the map has it by itself. */
    fun added(poi: PointOfInterest, all: List<Contribution>): Contribution? =
        all.firstOrNull { it.kind == ContributionKind.POINT_OF_INTEREST && MINE + it.id == poi.id }

    /** Added in the last quarter of an hour, newest first: said, with Undo, where it was added from. */
    fun justAdded(all: List<Contribution>, resortId: String?, now: Double): List<Contribution> =
        all.filter { it.resortId == resortId && now - it.createdAt < 15 * 60 && place(it) != null }.sortedByDescending { it.createdAt }

    /** "Bufnița", "Toilets": what [m] is called in a sentence of its own. */
    fun title(m: MissingPlace, sp: Speech): String = sp.poiName(m.poi("", Coordinate(0.0, 0.0), 0), null).replaceFirstChar { it.uppercase() }

    /** The line under the kinds when it can't be added because it's there already. */
    fun knownText(p: PointOfInterest, map: ResortMap, sp: Speech): String = sp.texts.placeKnown(sp.poiName(p, map).replaceFirstChar { it.uppercase() })

    /** What the team reads. */
    fun teamText(c: Contribution): String = place(c)?.let { m ->
        val toilets = when (m.toilets) { null -> ""; ToiletAnswer.SLOPE_LEVEL -> ", toilets at slope level"; ToiletAnswer.STAIRS -> ", toilets up or down stairs"; ToiletAnswer.NO_TOILETS -> ", no toilets" }
        "Missing on the map: ${m.kind.name.lowercase()}${if (m.name.isEmpty()) "" else " ${m.name}"}$toilets"
    } ?: "Missing"

    /** [map] with the places I added, each at the slope or station closest to it. Not one it has by now. */
    internal fun add(map: ResortMap, all: List<Contribution>): ResortMap {
        val mine = all.mapNotNull { c -> place(c)?.let { c to it } }
        if (mine.isEmpty() || map.nodes.isEmpty()) return map
        // Nobody steps off a lift halfway up.
        val stops = map.edges.filter { map.ways[it.wayId]?.isLift != true }.flatMapTo(HashSet()) { listOf(it.from, it.to) }
            .ifEmpty { map.nodes.indices.toHashSet() }
        var out = map
        for ((c, m) in mine) if (known(out, m, c.coordinate) == null)
            out = out.copy(pointsOfInterest = out.pointsOfInterest + m.poi(MINE + c.id, c.coordinate, stops.minBy { map.nodes[it].distanceTo(c.coordinate) }))
        return out
    }
}
