package app.pistio.core.map

import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import app.pistio.core.Geo
import app.pistio.core.conditions.LiftEnds
import kotlinx.serialization.Serializable

/** Piste difficulty following OSM `piste:difficulty`; [colorName] gives the European convention. */
@Serializable
enum class PisteDifficulty(val colorName: String) {
    NOVICE("green"), EASY("blue"), INTERMEDIATE("red"), ADVANCED("black"), EXPERT("double black"), FREERIDE("freeride");

    val osmValue: String get() = name.lowercase()

    companion object {
        fun fromOsm(v: String?): PisteDifficulty? = entries.firstOrNull { it.osmValue == v }

        /** Parses OSM values and everyday input in a few languages ("red", "53 roșie", "albastră"). */
        fun parse(s: String): PisteDifficulty? {
            val v = s.lowercase()
            fromOsm(v)?.let { return it }
            val table = listOf(
                "green" to NOVICE, "verde" to NOVICE, "blue" to EASY, "albastr" to EASY, "blau" to EASY,
                "red" to INTERMEDIATE, "roși" to INTERMEDIATE, "rosi" to INTERMEDIATE, "rot" to INTERMEDIATE,
                "rouge" to INTERMEDIATE, "black" to ADVANCED, "neagr" to ADVANCED, "schwarz" to ADVANCED,
                "noir" to ADVANCED, "extreme" to FREERIDE, "off-piste" to FREERIDE,
            )
            return table.firstOrNull { v.contains(it.first) }?.second
        }
    }
}

@Serializable
enum class LiftType(val osmValue: String, val displayName: String, val lineSpeed: Double, val boardingTime: Double) {
    // boardingTime: the dead time at the bottom even with no queue report (walk in, a short line, skis on),
    // or for cable cars the average wait for the next departure.
    // lineSpeed: average over the ride, slowing through the stations. Detachable gondolas measured ~4.3 m/s at
    // Campiglio (OSM durations agree), chairlifts ~4.0 (EtaCalibrationTest). A lift's own measured or mapped
    // ride time beats these (Router.rideTime).
    CHAIR_LIFT("chair_lift", "chairlift", 4.0, 180.0),
    GONDOLA("gondola", "gondola", 4.5, 240.0),
    CABLE_CAR("cable_car", "cable car", 5.0, 420.0),
    MIXED_LIFT("mixed_lift", "chair/gondola", 4.5, 240.0),
    DRAG_LIFT("drag_lift", "drag lift", 3.0, 120.0),
    T_BAR("t-bar", "drag lift", 3.0, 120.0),
    J_BAR("j-bar", "drag lift", 3.0, 120.0),
    PLATTER("platter", "drag lift", 3.0, 120.0),
    ROPE_TOW("rope_tow", "rope tow", 1.0, 60.0),
    MAGIC_CARPET("magic_carpet", "magic carpet", 1.0, 60.0),
    FUNICULAR("funicular", "funicular", 6.0, 420.0);

    val isEnclosed: Boolean get() = this == GONDOLA || this == CABLE_CAR || this == MIXED_LIFT || this == FUNICULAR

    companion object {
        fun fromOsm(v: String?): LiftType? = entries.firstOrNull { it.osmValue == v }
    }
}

@Serializable
enum class WayType { PISTE, LIFT, CONNECTOR }

@Serializable
enum class OperatingStatus { OPEN, CLOSED, UNKNOWN }

@Serializable
enum class Provenance { OPEN_STREET_MAP, OFFICIAL, COMMUNITY, INFERRED }

/** A named feature in the resort catalog: a slope, a lift, or a connector between them. */
@Serializable
data class MapWay(
    val id: String,
    val type: WayType,
    /** Set for pistes when known. */
    val difficulty: PisteDifficulty? = null,
    /** Set for lifts. */
    val liftType: LiftType? = null,
    val name: String? = null,
    /** Official number / reference, e.g. "53". */
    val ref: String? = null,
    val status: OperatingStatus = OperatingStatus.UNKNOWN,
    val provenance: Provenance = Provenance.OPEN_STREET_MAP,
    val geometry: List<Coordinate>,
    /** Can be travelled both ways (connectors, `piste:oneway=no`). */
    val bidirectional: Boolean = false,
    /** Lifts: has a weather bubble/hood (`aerialway:bubble`). */
    val bubble: Boolean? = null,
    /** Lifts: seats per chair/cabin (`aerialway:occupancy`). */
    val occupancy: Int? = null,
    /** How to recognise it on the mountain, from the community ("the one with the blue bubble"). */
    val hint: String? = null,
    /** Lifts: the ride from bottom to top (s), from OSM `aerialway:duration` when mapped. */
    val rideTime: Double? = null,
    /** Lifts: when it takes skiers, as mapped (OSM `opening_hours`, see [OpeningHours]); read through `LiftHours`. */
    val hours: String? = null,
    /**
     * Connectors: on foot (stairs, a footpath with no grooming). Other connectors (station exits, short gaps,
     * groomed cat tracks) are skied or skated.
     */
    val walkOnly: Boolean = false,
    /**
     * Pistes: the colour of the whole slope as signed and spoken: the length-weighted dominant difficulty of all
     * ways with the same number and name (see [ResortMap.withSlopeColours]). OSM often tags a short piece of a
     * slope differently (Campiglio's red 73 starts with a short "easy" way); [difficulty] stays per way, for
     * routing. Null when not worked out (then [difficulty]).
     */
    val slopeDifficulty: PisteDifficulty? = null,
    /** Skiers say it doesn't run any more: off the map, out of search, lists and routes. Still in [ways], so an open card can undo it. */
    val closedForGood: Boolean = false,
) {
    /** The colour a slope is called by and shown in: [slopeDifficulty], else this way's own [difficulty]. */
    val signedDifficulty: PisteDifficulty? get() = slopeDifficulty ?: difficulty

    val length: Double get() = Geo.pathLength(geometry)
    val isLift: Boolean get() = type == WayType.LIFT
    /** A lift's number and name without the section it is: Silvrettabahn I and II are both "A1 Silvrettabahn". */
    val liftName: String get() = listOfNotNull(ref, name).joinToString(" ").replace(LIFT_SECTION, "").trim()
    val isNamed: Boolean get() = name != null || ref != null

    /**
     * Its number, for writing next to its name: none when the name already ends with it ("Fontane Vetta (19)"). The name
     * itself stays as mapped, since opening hours and live status find lifts by it.
     */
    val refBesideName: String? get() = ref?.takeIf { r -> name?.trim()?.endsWith("(${r.trim()})", ignoreCase = true) != true }

    /**
     * "Red 53 Lupului", "Chairlift Fortini", "Blue slope". Never "Unnamed …": directions name an unnamed piece by
     * the run it joins instead (see `ManeuverBuilder`); lists just say what it is.
     */
    val displayName: String
        get() {
            val label = listOfNotNull(refBesideName, name).joinToString(" ")
            return when (type) {
                WayType.PISTE -> {
                    val colour = signedDifficulty?.colorName ?: "slope"
                    when {
                        label.isEmpty() -> signedDifficulty?.let { "${it.colorName.capitalizeFirst()} slope" } ?: "Slope"
                        signedDifficulty == null -> "Slope $label"
                        else -> "${colour.capitalizeFirst()} $label"
                    }
                }
                WayType.LIFT -> {
                    val t = liftType?.displayName ?: "lift"
                    if (label.isEmpty()) t.capitalizeFirst() else "${t.capitalizeFirst()} $label"
                }
                WayType.CONNECTOR -> name ?: "Walk / skate"
            }
        }

    /** "red slope", "chairlift", "connector". */
    val kindLabel: String
        get() = when (type) {
            WayType.PISTE -> signedDifficulty?.let { "${it.colorName} slope" } ?: "slope (difficulty unknown)"
            WayType.LIFT -> liftType?.displayName ?: "lift"
            WayType.CONNECTOR -> "connector"
        }
}

/** " I", " 2" at the end of a lift's name: which of its sections it is. */
internal val LIFT_SECTION = Regex("""\s+(?:I{1,3}|IV|[1-4])$""")

/** In a village, where Pistio will send people on foot from one lift to another: up to this far (m), */
internal const val VILLAGE_WALK = 900.0
/** through streets rather than in a straight line. */
internal const val STREET_DETOUR = 1.3
/** Ids of the walks between two sides of a town that no slope or lift joins ([OsmImporter]). */
internal const val VILLAGE_LINK = "village-walk-"

internal fun String.capitalizeFirst() = replaceFirstChar { it.uppercaseChar() }

/** Where a hut's toilets are, seen from the slope. In ski boots, stairs matter. */
@Serializable
enum class ToiletLevel {
    /** Step-free from the slope. */
    SLOPE_LEVEL,
    /** Down (usually) or up a flight of stairs. */
    STAIRS,
    UNKNOWN,
}

/** A place on the mountain: hut, bar, toilets, ski rental, lift station, meeting point. */
@Serializable
data class PointOfInterest(
    val id: String,
    val kind: Kind,
    val name: String?,
    val coordinate: Coordinate,
    val nodeId: Int,
    /** Has toilets: true/false when known, null when nobody has said. TOILETS points are toilets. */
    val toilets: Boolean? = null,
    val toiletLevel: ToiletLevel = ToiletLevel.UNKNOWN,
    /** Where [toilets]/[toiletLevel] came from. */
    val toiletSource: Provenance? = null,
) {
    @Serializable
    enum class Kind { RESTAURANT, BAR, TOILETS, LIFT_STATION, MEETING_POINT, JUNCTION, RENTAL, OTHER }

    companion object {
        /** Ids of the bottom stations added for lifts OSM has no station for: this, then the lift's way id. */
        const val LIFT_BOTTOM = "lift-bottom-"
    }

    val displayName: String get() = name ?: when (kind) {
        Kind.RESTAURANT -> "mountain restaurant"
        Kind.BAR -> "bar"
        Kind.TOILETS -> "toilets"
        Kind.RENTAL -> "ski rental"
        else -> kind.name.lowercase().replace('_', ' ')
    }

    val servesFood: Boolean get() = kind == Kind.RESTAURANT
    val servesDrinks: Boolean get() = kind == Kind.RESTAURANT || kind == Kind.BAR
    val hasToilets: Boolean get() = kind == Kind.TOILETS || toilets == true
    val toiletsAtSlopeLevel: Boolean get() = hasToilets && toiletLevel == ToiletLevel.SLOPE_LEVEL
}

/** A directed stretch of one [MapWay] in the routing graph. */
@Serializable
data class MapEdge(
    val from: Int,
    val to: Int,
    val wayId: String,
    val length: Double,
    /** First edge of a lift, where boarding/queue time is charged. */
    val boardsLift: Boolean,
)

/** The slope or lift [wayId] isn't at [at], says the skier whose map this is. */
@Serializable
data class NotHereMark(val wayId: String, val at: Coordinate)

/** How far apart (m) two pieces of one slope can be drawn, as where a lift line or a road cuts it. */
private const val SLOPE_PIECE_GAP = 60.0

/** The directed piste/lift network of one resort. */
@Serializable
data class ResortMap(
    val id: String,
    val name: String,
    val nodes: List<Coordinate>,
    val edges: List<MapEdge>,
    val ways: Map<String, MapWay>,
    val pointsOfInterest: List<PointOfInterest> = emptyList(),
    /** Must be displayed wherever the map is shown. */
    val attribution: String,
    /** Seeded local names: areas, and lifts/slopes by what people call them. */
    val places: List<Place> = emptyList(),
    /** Heights OSM tags at or near nodes (stations, huts, peaks); the rest is worked out, see [elevation]. */
    val heightMarks: List<HeightMark> = emptyList(),
    /** The towns this area goes across, the best known first; empty when it has only one ([Towns.across]). */
    val towns: List<Town> = emptyList(),
    /** The terrain's height (m) at each of [nodes], from our server's map files; empty when the file doesn't have them. */
    val terrain: List<Double> = emptyList(),
    /** Every town, village and hamlet on the map; [villages] has the ones you can get to. */
    val settlements: List<Settlement> = emptyList(),
    /** What the skier said isn't where the map has it; the way onto it there is already gone from [edges]. */
    val notHere: List<NotHereMark> = emptyList(),
) {
    /** Every node's height, estimated from the map alone (tagged heights, lifts going up, slopes going down). */
    val elevation: Elevation by lazy { Elevation.of(this) }

    /** Lifts' own mapped schedules by way id, read once: routes and lift cards ask for them all the time. */
    internal val liftSchedules: Map<String, OpeningHours> by lazy {
        ways.values.filter { it.isLift }.mapNotNull { w -> OpeningHours.parse(w.hours)?.let { w.id to it } }.toMap()
    }

    /** Worked out once: screens and navigation ask for it on every update, and a big area has tens of thousands of nodes. */
    val boundingBox: BoundingBox? by lazy { BoundingBox.enclosing(nodes) }

    /**
     * Every lift's two stations with their heights, for the conditions' reference points (`ConditionsAsk`). Heights
     * are left out when they can't be worked out.
     */
    internal val liftEnds: List<LiftEnds> by lazy {
        val heights = runCatching { elevation }.getOrNull()
        val liftIds = ways.values.filter { it.type == WayType.LIFT }.map { it.id }.toSet()
        edges.filter { it.wayId in liftIds }.groupBy { it.wayId }.map { (id, es) ->
            // By where the line ends, not by the first and last edge: two-way lifts and middle stations have more of them.
            val line = ways.getValue(id).geometry
            val first = es.firstOrNull { nodes[it.from] == line.firstOrNull() }?.from ?: es.first().from
            val last = es.firstOrNull { nodes[it.to] == line.lastOrNull() }?.to ?: es.last().to
            val a = heights?.height(first)
            val b = heights?.height(last)
            if (a != null && b != null && a > b) LiftEnds(nodes[last], b, nodes[first], a)
            else LiftEnds(nodes[first], a, nodes[last], b)
        }
    }

    /**
     * Works out now what screens will ask this map for as soon as it opens. Call it off the main thread, where the
     * map is read: heights take up to a second on a big area, and asked for by a screen they would freeze it.
     */
    fun prepared(): ResortMap = apply { liftEnds; boundingBox }

    /**
     * This map with every piste's [MapWay.slopeDifficulty] set: ways with the same number and name are one slope,
     * coloured by the difficulty that covers most of its length (ties go to the harder one). Unlabelled ways keep
     * their own colour.
     */
    fun withSlopeColours(): ResortMap {
        val groups = ways.values.filter { it.type == WayType.PISTE && it.isNamed }.groupBy { slopeGroup(it) }
        val colour = HashMap<String, PisteDifficulty?>()
        for ((key, parts) in groups) {
            val byDifficulty = parts.filter { it.difficulty != null }.groupBy { it.difficulty!! }
                .mapValues { (_, ws) -> ws.sumOf { it.length } }
            colour[key] = byDifficulty.entries.maxWithOrNull(compareBy({ it.value }, { it.key.ordinal }))?.key
        }
        var changed = false
        val updated = ways.mapValues { (_, w) ->
            val signed = if (w.type == WayType.PISTE && w.isNamed) colour[slopeGroup(w)] else null
            if (signed == w.slopeDifficulty) w else { changed = true; w.copy(slopeDifficulty = signed) }
        }
        return if (changed) copy(ways = updated) else this
    }

    /** Slopes and lifts, sorted by name (connectors excluded). */
    val catalog: List<MapWay> by lazy {
        ways.values.filter { it.type != WayType.CONNECTOR && !it.closedForGood }.sortedWith(compareBy(NaturalOrder) { it.displayName })
    }

    /** The villages the slopes and lifts reach, with their parts. */
    val villages: List<Village> by lazy { Villages.of(this) }

    /** Search by name, number or colour ("53", "red", "Kanzel", "red 53"). */
    fun search(query: String): List<MapWay> {
        val terms = query.trim().lowercase().split(' ').filter { it.isNotEmpty() }
        if (terms.isEmpty()) return catalog
        return catalog.filter { way ->
            val hay = listOf(way.displayName, way.name.orEmpty(), way.ref.orEmpty(), way.signedDifficulty?.osmValue.orEmpty())
                .joinToString(" ").lowercase()
            terms.all { t -> hay.contains(t) || (PisteDifficulty.parse(t)?.let { it == way.signedDifficulty } ?: false) }
        }
    }

    /** Share of catalog entries that have a name or number. */
    private fun slopeGroup(w: MapWay): String =
        "${w.ref?.trim()?.lowercase().orEmpty()}|${w.name?.trim()?.lowercase().orEmpty()}"

    /** Closed for now by the map's own data. */
    val closedWays: Set<String> by lazy { ways.values.filter { it.status == OperatingStatus.CLOSED }.mapTo(mutableSetOf()) { it.id } }

    /**
     * The whole slope [way] belongs to: the map often has it in pieces, all with its name and number. Only pieces that
     * touch, so another slope with the same number across the mountain isn't one. A lift is just itself.
     */
    fun slopePieces(way: MapWay): List<MapWay> {
        if (way.type != WayType.PISTE || !way.isNamed) return listOf(way)
        val same = ways.values.filter { it.type == WayType.PISTE && it.id != way.id && slopeGroup(it) == slopeGroup(way) }.toMutableList()
        val found = mutableListOf(way)
        var i = 0
        while (i < found.size) {
            val at = found[i++]
            val next = same.filter { touches(at, it) }
            found += next
            same -= next.toSet()
        }
        return found
    }

    private fun touches(a: MapWay, b: MapWay): Boolean {
        fun ends(w: MapWay) = listOfNotNull(w.geometry.firstOrNull(), w.geometry.lastOrNull())
        fun near(p: Coordinate, w: MapWay) =
            (0 until w.geometry.size - 1).any { Geo.distanceToSegment(p, w.geometry[it], w.geometry[it + 1]) <= SLOPE_PIECE_GAP }
        return ends(a).any { near(it, b) } || ends(b).any { near(it, a) }
    }

    /** Changes when what's drawn does, for what is built once per map. */
    val drawnKey: String by lazy {
        "$id/${ways.size}/" + ways.values.filter { it.closedForGood }.map { it.id }.sorted().joinToString(",")
    }

    val namedCoverage: Double
        get() = if (catalog.isEmpty()) 0.0 else catalog.count { it.isNamed }.toDouble() / catalog.size

    fun nearestNode(to: Coordinate): Int? = nodes.indices.minByOrNull { nodes[it].distanceTo(to) }

    /** The slope or lift passing closest to a coordinate, within [maxDistance] metres. */
    /** Lifts and slopes within [maxDistance] of [to] as drawn, nearest first, one per name (a slope in pieces counts once). */
    fun waysNear(to: Coordinate, maxDistance: Double): List<MapWay> =
        ways.values.filter { it.type != WayType.CONNECTOR && it.isNamed && !it.closedForGood }.mapNotNull { way ->
            val g = way.geometry
            val d = (0 until g.size - 1).minOfOrNull { Geo.distanceToSegment(to, g[it], g[it + 1]) } ?: return@mapNotNull null
            if (d <= maxDistance) way to d else null
        }.sortedBy { it.second }.map { it.first }.distinctBy { it.displayName }

    fun nearestWay(to: Coordinate, maxDistance: Double = 50.0): MapWay? {
        // Against the drawn line, not the routing graph: every visible bit of a slope or lift is tappable.
        var best: MapWay? = null
        var bestD = maxDistance
        for (way in ways.values) {
            if (way.type == WayType.CONNECTOR || way.closedForGood) continue
            val g = way.geometry
            for (i in 0 until g.size - 1) {
                val d = Geo.distanceToSegment(to, g[i], g[i + 1])
                // Lifts are drawn over slopes: on a near-tie prefer the lift, which is what's on top.
                val adj = if (way.isLift) d - 4.0 else d
                if (adj <= bestD) { bestD = adj; best = way }
            }
        }
        return best
    }
}

/** "Slope 2" < "Slope 10". */
internal object NaturalOrder : Comparator<String> {
    private val chunk = Regex("""\d+|\D+""")
    override fun compare(a: String, b: String): Int {
        val ca = chunk.findAll(a.lowercase()).map { it.value }.toList()
        val cb = chunk.findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(ca.size, cb.size)) {
            val x = ca[i]
            val y = cb[i]
            val c = if (x[0].isDigit() && y[0].isDigit()) {
                (x.toBigIntegerLike()).compareTo(y.toBigIntegerLike())
            } else x.compareTo(y)
            if (c != 0) return c
        }
        return ca.size.compareTo(cb.size)
    }

    private fun String.toBigIntegerLike(): Long = take(18).toLongOrNull() ?: Long.MAX_VALUE
}
