package app.pistio.core.map

import app.pistio.core.Coordinate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tan

/** What a label on the piste map is. */
enum class MapSymbol { AREA, TOWN, LIFT, PISTE_NUMBER, PISTE_NAME, STATION, RESTAURANT, BAR, TOILETS, RENTAL }

/**
 * One thing written or drawn on the piste map. [minZoom] is the Web Mercator zoom from which it shows.
 * [angle] (degrees, clockwise from east) lets lift names follow the cable.
 */
data class MapLabel(
    val id: String,
    val symbol: MapSymbol,
    val text: String,
    val at: Coordinate,
    val minZoom: Double,
    val difficulty: PisteDifficulty? = null,
    val liftType: LiftType? = null,
    val angle: Double = 0.0,
    val wayId: String? = null,
    val poiId: String? = null,
    /** Huts/bars/toilets: whether there are toilets and where (null: unknown or none). */
    val toilets: ToiletLevel? = null,
    /** A slope or lift that's closed today: a white disc with the number in the slope's colour, a lift's name in grey. */
    val closed: Boolean = false,
)

/**
 * The look of a printed piste map, shared by the apps: bold slope lines in the European colours with
 * a white edge, numbers in coloured discs along each run, thin black lifts with station blocks and
 * their number and name along the cable, area names in capitals, the towns of an area with several, huts, bars, ski rentals and WCs (green when
 * they're at slope level). Colours are ARGB.
 */
object PisteMapStyle {
    const val SNOW = 0xFFF8FAFDL
    const val CASING = 0xFFFFFFFFL
    const val LIFT = 0xFF17171CL
    const val AREA_TEXT = 0xFF051840L
    const val HUT = 0xFF8A4B16L
    const val BAR = 0xFF7A3E9DL
    const val RENTAL = 0xFF006B7DL
    const val WC = 0xFF4A5560L
    const val WC_SLOPE_LEVEL = 0xFF13915FL

    /** How much the relief base map is washed towards white (0–1), so the runs stand out. */
    const val BASE_WASH = 0.35
    /** Colour left in the base map (0 grey … 1 full): mostly grey relief, a hint of forest. */
    const val BASE_SATURATION = 0.3

    /**
     * The base-map filter as a 4×5 colour matrix (row-major, offsets in 0–255), for Android's
     * ColorMatrix: desaturate to [BASE_SATURATION], then blend [BASE_WASH] towards white.
     */
    fun baseColorMatrix(): FloatArray {
        val s = BASE_SATURATION
        val (r, g, b) = Triple(0.2126, 0.7152, 0.0722)
        val k = 1 - BASE_WASH
        val off = (255 * BASE_WASH).toFloat()
        fun row(i: Int): List<Float> {
            val m = listOf(r * (1 - s), g * (1 - s), b * (1 - s)).mapIndexed { j, v -> ((v + if (j == i) s else 0.0) * k).toFloat() }
            return m + listOf(0f, off)
        }
        return (row(0) + row(1) + row(2) + listOf(0f, 0f, 0f, 1f, 0f)).toFloatArray()
    }

    /** Vertical offset (screen points, up is negative) at which a label is drawn from its anchor. */
    fun offsetY(symbol: MapSymbol): Double = if (symbol == MapSymbol.AREA) -24.0 else 0.0

    /** Draw easier runs first so harder ones sit on top where they share a line. */
    fun drawOrder(d: PisteDifficulty?): Int = d?.ordinal ?: -1

    fun pisteColor(d: PisteDifficulty?): Long = when (d) {
        PisteDifficulty.NOVICE -> 0xFF14A04BL
        PisteDifficulty.EASY -> 0xFF1462D6L
        PisteDifficulty.INTERMEDIATE -> 0xFFE11B22L
        PisteDifficulty.ADVANCED, PisteDifficulty.EXPERT -> 0xFF111111L
        PisteDifficulty.FREERIDE -> 0xFFF08A00L
        null -> 0xFF7B8794L
    }

    /**
     * One colour per person for a group's routes on the map, by their place in the group (0 is me). No two people share
     * one; the first seven are the furthest apart, from each other and from the slopes under them.
     */
    fun personColor(index: Int): Long = PEOPLE.getOrElse(index) {
        // A bigger group than the list: the same colours again, each time a step darker.
        val dim = 0.8.pow(index / PEOPLE.size)
        val c = PEOPLE[index.mod(PEOPLE.size)]
        fun part(shift: Int): Long = (((c shr shift) and 0xFF) * dim).toLong() shl shift
        (0xFFL shl 24) or part(16) or part(8) or part(0)
    }

    private val PEOPLE = listOf(
        0xFF00D8CCL, 0xFF7B1FA2L, 0xFFEF6C00L, 0xFFE0218AL, 0xFF8A8A00L, 0xFF6D4C41L,
        0xFF22A0F0L, 0xFFB79CFFL, 0xFFF2B600L, 0xFF7A1037L, 0xFF2F4858L, 0xFF5B5FE0L,
    )

    /** Line widths in screen points: slopes fatten as you zoom in, lifts stay thin. */
    fun pisteWidth(zoom: Double): Double = (1.7 * (zoom - 11.0)).coerceIn(2.0, 9.0)
    fun liftWidth(zoom: Double): Double = (0.55 * (zoom - 11.0)).coerceIn(1.2, 3.0)
    fun casingWidth(zoom: Double): Double = if (zoom < 13) 1.0 else 2.0

    /**
     * What's closed today is quiet: small round dots in its own colour, see-through, on a hint of a white edge, and
     * under everything that's open. What you can ski is what you see first, also with one slope open out of 21.
     * Dotted lines mean only this, everywhere on the map. Half an open slope's width.
     */
    fun closedWidth(zoom: Double): Double = (pisteWidth(zoom) * 0.5).coerceIn(1.6, 4.0)

    /** A closed lift's dots: a little bigger than its cable is wide, still smaller than a closed slope's. */
    fun closedLiftWidth(zoom: Double): Double = (liftWidth(zoom) * 1.15).coerceIn(1.5, 3.0)

    /** White around the dots of what's closed (screen points), in [CLOSED_EDGE]. */
    const val CLOSED_EDGE_WIDTH = 1.0
    const val CLOSED_EDGE = 0x99FFFFFFL

    /** [color] of a slope or lift, as it's drawn when it's closed today. */
    fun closedColor(color: Long): Long = (color and 0x00FFFFFFL) or (0xA6L shl 24)

    /** The text and icon tile of a lift that's closed today: grey, still easy to read. */
    const val CLOSED_LIFT_TEXT = 0xFF62666EL

    /**
     * The dash pattern (screen points) for dots [width] wide, drawn with round ends: a dot, then the gap, wide enough
     * to see between a thin lift's dots too.
     */
    fun closedDots(width: Double): List<Double> = listOf(0.01, max(width * 2, width + 2.5))

    /** [labels] with those of the [closed] slopes and lifts marked, see [MapLabel.closed]. */
    fun markClosed(labels: List<MapLabel>, closed: Set<String>): List<MapLabel> =
        if (closed.isEmpty()) labels else labels.map { l ->
            val line = l.symbol == MapSymbol.PISTE_NUMBER || l.symbol == MapSymbol.PISTE_NAME || l.symbol == MapSymbol.LIFT
            if (line && l.wayId in closed) l.copy(closed = true) else l
        }

    /** Station blocks show from here: further out they're specks, and a huge area has hundreds of them. */
    const val STATION_ZOOM = 14.5

    /**
     * Towns are named from these zooms: the first few, best known ones, then more as you come closer. From [TOWNS_UNTIL]
     * a valley fills the screen, slope numbers take over, and the base map names every village itself.
     */
    private val TOWN_ZOOMS = listOf(6 to 8.5, 18 to 10.0, Int.MAX_VALUE to 11.25)
    const val TOWNS_UNTIL = 13.5
    /** Text size of a town's name (screen points): smaller than an area's. */
    const val TOWN_SIZE = 13.0

    /** Everything to write on [map], unfiltered. Recompute when the map changes, not on every frame. */
    fun labels(map: ResortMap): List<MapLabel> {
        val out = mutableListOf<MapLabel>()
        for (p in map.places) if (p.isArea) {
            out += MapLabel("area-${p.id}", MapSymbol.AREA, p.name.uppercase(), p.destination, 11.5, wayId = p.wayId)
        }

        map.towns.forEachIndexed { i, t ->
            out += MapLabel("town-$i", MapSymbol.TOWN, t.name, t.at, TOWN_ZOOMS.first { i < it.first }.second)
        }

        // Runs: one disc per numbered run, more on long ones; names only for runs without a number.
        // A run's label is its number, else its name. Grouped by that text, its difficulty and whether it is
        // a number, so a run named "7" and a run numbered 7 never share a group.
        fun labelOf(w: MapWay): String? = w.ref?.takeIf { it.isNotBlank() } ?: w.name?.takeIf { it.isNotBlank() }
        val pistes = map.ways.values.filter { it.type == WayType.PISTE && it.geometry.size >= 2 && !it.closedForGood && labelOf(it) != null }
        for ((key, parts) in pistes.groupBy { Triple(labelOf(it)!!.lowercase(), it.signedDifficulty, !it.ref.isNullOrBlank()) }) {
            val numbered = key.third
            val chosen = mutableListOf<Coordinate>()
            for (way in parts.sortedByDescending { it.length }) {
                if (way.length < 120 && chosen.isNotEmpty()) continue
                val mid = pointAlong(way.geometry, 0.5)
                if (chosen.any { it.distanceTo(mid) < 900 }) continue
                chosen += mid
                out += MapLabel(
                    "piste-${key.first}-${key.second?.name}-${chosen.size}",
                    if (numbered) MapSymbol.PISTE_NUMBER else MapSymbol.PISTE_NAME,
                    labelOf(way)!!,
                    mid,
                    minZoom = (if (numbered) 13.5 else 15.0) + if (chosen.size > 1) 1.0 else 0.0,
                    difficulty = way.signedDifficulty, wayId = way.id,
                )
            }
        }

        val stations = mutableListOf<Coordinate>()
        for (lift in map.ways.values.filter { it.isLift && it.geometry.size >= 2 && !it.closedForGood }) {
            val text = listOfNotNull(lift.refBesideName, lift.name).joinToString(" ")
            if (text.isNotEmpty() && lift.length > 150) {
                val mid = pointAlong(lift.geometry, 0.5)
                val a = pointAlong(lift.geometry, 0.45)
                val b = pointAlong(lift.geometry, 0.55)
                out += MapLabel("lift-${lift.id}", MapSymbol.LIFT, text, mid, 13.0, liftType = lift.liftType,
                    angle = readableAngle(a, b), wayId = lift.id)
            }
            for (end in listOf(lift.geometry.first(), lift.geometry.last())) {
                if (stations.any { it.distanceTo(end) < 25 }) continue
                stations += end
                out += MapLabel("station-${lift.id}-${stations.size}", MapSymbol.STATION, "", end, STATION_ZOOM, wayId = lift.id)
            }
        }

        for (p in map.pointsOfInterest) {
            val symbol = when (p.kind) {
                PointOfInterest.Kind.RESTAURANT -> MapSymbol.RESTAURANT
                PointOfInterest.Kind.BAR -> MapSymbol.BAR
                PointOfInterest.Kind.TOILETS -> MapSymbol.TOILETS
                PointOfInterest.Kind.RENTAL -> MapSymbol.RENTAL
                else -> continue
            }
            out += MapLabel("poi-${p.id}", symbol, p.name ?: "", p.coordinate,
                minZoom = when {
                    p.toiletsAtSlopeLevel -> 14.0
                    symbol == MapSymbol.TOILETS -> 15.0
                    p.name != null -> 13.5
                    else -> 15.0
                },
                poiId = p.id, toilets = if (p.hasToilets) p.toiletLevel else null)
        }
        return out
    }

    /** How much further out a past day's own runs and lifts are named (see [dayLabels]). */
    const val DAY_ZOOM_BOOST = 2.0

    /**
     * A past day's map (the Logbook): [labels] of its resort, with the runs and lifts skied that day ([ways]) named
     * [DAY_ZOOM_BOOST] zoom levels further out, so the whole day fits on screen with its slope numbers and lift
     * names. Runs match by their label (number or name) and colour, since a run's disc sits on one of its parts.
     * Everything else shows from its usual zoom; [visible] still keeps labels apart. No towns: this map is about the
     * day's own runs.
     */
    fun dayLabels(labels: List<MapLabel>, ways: List<MapWay>): List<MapLabel> {
        val lifts = ways.filter { it.isLift }.map { it.id }.toSet()
        val runs = ways.filter { it.type == WayType.PISTE }.mapNotNull { w ->
            (w.ref?.takeIf { it.isNotBlank() } ?: w.name?.takeIf { it.isNotBlank() })?.let { it.lowercase() to w.signedDifficulty }
        }.toSet()
        return labels.filter { it.symbol != MapSymbol.TOWN }.map { l ->
            val skied = when (l.symbol) {
                MapSymbol.LIFT -> l.wayId in lifts
                MapSymbol.PISTE_NUMBER, MapSymbol.PISTE_NAME -> (l.text.lowercase() to l.difficulty) in runs
                else -> false
            }
            if (skied) l.copy(minZoom = l.minZoom - DAY_ZOOM_BOOST) else l
        }
    }

    /**
     * What fits on screen at [zoom]: labels are placed greedily by importance and dropped where they
     * would overlap one already placed, the way a cartographer would. Works in Web Mercator pixels, so
     * both apps get the same answer without a platform projection.
     */
    fun visible(labels: List<MapLabel>, zoom: Double): List<MapLabel> {
        // Boxes already placed (x0, y0, x1, y1), by the grid cells they touch: a huge area has a thousand labels,
        // and comparing each with all the others would take longer than a frame.
        val placed = HashMap<Long, MutableList<DoubleArray>>()
        fun cells(b: DoubleArray): List<Long> {
            val out = ArrayList<Long>()
            for (cx in floor(b[0] / CELL).toLong()..floor(b[2] / CELL).toLong())
                for (cy in floor(b[1] / CELL).toLong()..floor(b[3] / CELL).toLong()) out += (cx shl 32) xor cy
            return out
        }
        val out = mutableListOf<MapLabel>()
        for (l in labels.filter { zoom >= it.minZoom && (it.symbol != MapSymbol.TOWN || zoom < TOWNS_UNTIL) }.sortedBy { priority(it) }) {
            val (x, y0) = pixel(l.at, zoom)
            val y = y0 + offsetY(l.symbol)
            val (w, h) = size(l)
            val box = doubleArrayOf(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
            // Station blocks are small and drawn underneath: always shown, never in the way.
            if (l.symbol == MapSymbol.STATION) { out += l; continue }
            val cells = cells(box)
            if (cells.any { c -> placed[c]?.any { overlaps(it, box) } == true }) continue
            for (c in cells) placed.getOrPut(c) { mutableListOf() } += box
            out += l
        }
        return out
    }

    private const val CELL = 128.0

    /**
     * Whether town [l] would be written under the name of another ski area at [pill] on the zoomed-out map: those are
     * markers of their own, which [visible] doesn't know about. The town gives way.
     */
    fun underAreaName(l: MapLabel, pill: Coordinate, pillName: String, zoom: Double): Boolean {
        if (l.symbol != MapSymbol.TOWN) return false
        val (x, y) = pixel(l.at, zoom)
        val (px, py) = pixel(pill, zoom)
        val (w, h) = size(l)
        // The wider of the two apps' pills (Android writes up to 22 letters on one line, the iPhone wraps to two).
        val pw = 8.0 * min(pillName.length, 22) + 44
        return abs(x - px) < (w + pw) / 2 && abs(y - py) < (h + AREA_PILL_HEIGHT) / 2
    }
    private const val AREA_PILL_HEIGHT = 44.0

    /** Lower is placed first. Huts come before lift names: on a ski map, lunch matters. */
    private fun priority(l: MapLabel): Int = when (l.symbol) {
        MapSymbol.AREA -> 0
        MapSymbol.TOWN, MapSymbol.STATION -> 1 // Towns are already in order, the best known first.
        MapSymbol.RESTAURANT, MapSymbol.BAR -> if (l.toilets == ToiletLevel.SLOPE_LEVEL) 2 else 3
        MapSymbol.TOILETS -> if (l.toilets == ToiletLevel.SLOPE_LEVEL) 2 else 7
        // Few, and at the bottom, where skis come before lunch.
        MapSymbol.RENTAL -> 2
        MapSymbol.PISTE_NUMBER -> 4
        MapSymbol.LIFT -> 5
        MapSymbol.PISTE_NAME -> 6
    }

    /** Approximate footprint in screen points, generous so text never collides. */
    private fun size(l: MapLabel): Pair<Double, Double> = when (l.symbol) {
        MapSymbol.AREA -> 11.0 * l.text.length + 10 to 22.0
        MapSymbol.TOWN -> 7.5 * l.text.length + 26 to 30.0 // with air around: names, not a list
        MapSymbol.LIFT -> 6.5 * l.text.length + 8 + 18 to 18.0 // + the lift icon ahead of the name
        MapSymbol.PISTE_NUMBER -> 24.0 to 24.0
        MapSymbol.PISTE_NAME -> 6.5 * l.text.length + 8 to 16.0
        MapSymbol.STATION -> 8.0 to 8.0
        MapSymbol.RESTAURANT, MapSymbol.BAR, MapSymbol.TOILETS, MapSymbol.RENTAL -> 26.0 to 26.0
    }

    private fun overlaps(a: DoubleArray, b: DoubleArray) = a[0] < b[2] && b[0] < a[2] && a[1] < b[3] && b[1] < a[3]

    /** Web Mercator pixel position at [zoom] (256-point tiles). */
    fun pixel(c: Coordinate, zoom: Double): Pair<Double, Double> {
        val scale = 256.0 * 2.0.pow(zoom)
        val x = (c.longitude + 180.0) / 360.0 * scale
        val lat = c.latitude.coerceIn(-85.0, 85.0) * PI / 180
        val y = (1 - ln(tan(lat) + 1 / kotlin.math.cos(lat)) / PI) / 2 * scale
        return x to y
    }

    /** Point [fraction] of the way along a polyline. */
    fun pointAlong(path: List<Coordinate>, fraction: Double): Coordinate {
        val total = app.pistio.core.Geo.pathLength(path)
        var left = total * fraction.coerceIn(0.0, 1.0)
        for (i in 1 until path.size) {
            val seg = path[i - 1].distanceTo(path[i])
            if (left <= seg && seg > 0) {
                val t = left / seg
                return Coordinate(
                    path[i - 1].latitude + (path[i].latitude - path[i - 1].latitude) * t,
                    path[i - 1].longitude + (path[i].longitude - path[i - 1].longitude) * t,
                )
            }
            left -= seg
        }
        return path.last()
    }

    /** Screen angle of a→b, flipped so text is never upside down (−90°…90°). */
    private fun readableAngle(a: Coordinate, b: Coordinate): Double {
        val (ax, ay) = pixel(a, 16.0)
        val (bx, by) = pixel(b, 16.0)
        var deg = atan2(by - ay, bx - ax) * 180 / PI
        if (deg > 90) deg -= 180
        if (deg < -90) deg += 180
        return max(-90.0, min(90.0, deg))
    }
}
