package app.pistio.core.map

import app.pistio.core.Coordinate
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tan

/** What a label on the piste map is. */
enum class MapSymbol { AREA, LIFT, PISTE_NUMBER, PISTE_NAME, STATION, RESTAURANT, BAR, TOILETS }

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
)

/**
 * The look of a printed piste map, shared by the apps: bold slope lines in the European colours with
 * a white edge, numbers in coloured discs along each run, thin black lifts with station blocks and
 * their number and name along the cable, area names in capitals, huts, bars and WCs (green when
 * they're at slope level). Colours are ARGB.
 */
object PisteMapStyle {
    const val SNOW = 0xFFF8FAFDL
    const val CASING = 0xFFFFFFFFL
    const val LIFT = 0xFF17171CL
    const val AREA_TEXT = 0xFF051840L
    const val HUT = 0xFF8A4B16L
    const val BAR = 0xFF7A3E9DL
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

    /** Line widths in screen points: slopes fatten as you zoom in, lifts stay thin. */
    fun pisteWidth(zoom: Double): Double = (1.7 * (zoom - 11.0)).coerceIn(2.0, 9.0)
    fun liftWidth(zoom: Double): Double = (0.55 * (zoom - 11.0)).coerceIn(1.2, 3.0)
    fun casingWidth(zoom: Double): Double = if (zoom < 13) 1.0 else 2.0

    /** A closed lift's dots are bigger than its cable is wide: that thin, they'd look like a white line. */
    fun closedLiftWidth(zoom: Double): Double = liftWidth(zoom) * 1.7

    /**
     * A slope or lift that's closed today: round dots of its own colour on its white edge. Dotted lines mean only
     * this, everywhere on the map. The dash pattern (screen points) for a line [width] wide with
     * round ends: a dot, then the gap, wide enough to see between a thin lift's dots too.
     */
    fun closedDots(width: Double): List<Double> = listOf(0.01, max(width * 2, width + 3))

    /** Station blocks show from here: further out they're specks, and a huge area has hundreds of them. */
    const val STATION_ZOOM = 14.5

    /** Everything to write on [map], unfiltered. Recompute when the map changes, not on every frame. */
    fun labels(map: ResortMap): List<MapLabel> {
        val out = mutableListOf<MapLabel>()
        for (p in map.places) if (p.isArea) {
            out += MapLabel("area-${p.id}", MapSymbol.AREA, p.name.uppercase(), p.destination, 11.5, wayId = p.wayId)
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
            val text = listOfNotNull(lift.ref, lift.name).joinToString(" ")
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
     * Everything else shows from its usual zoom; [visible] still keeps labels apart.
     */
    fun dayLabels(labels: List<MapLabel>, ways: List<MapWay>): List<MapLabel> {
        val lifts = ways.filter { it.isLift }.map { it.id }.toSet()
        val runs = ways.filter { it.type == WayType.PISTE }.mapNotNull { w ->
            (w.ref?.takeIf { it.isNotBlank() } ?: w.name?.takeIf { it.isNotBlank() })?.let { it.lowercase() to w.signedDifficulty }
        }.toSet()
        return labels.map { l ->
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
        for (l in labels.filter { zoom >= it.minZoom }.sortedBy { priority(it) }) {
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

    /** Lower is placed first. Huts come before lift names: on a ski map, lunch matters. */
    private fun priority(l: MapLabel): Int = when (l.symbol) {
        MapSymbol.AREA -> 0
        MapSymbol.STATION -> 1
        MapSymbol.RESTAURANT, MapSymbol.BAR -> if (l.toilets == ToiletLevel.SLOPE_LEVEL) 2 else 3
        MapSymbol.TOILETS -> if (l.toilets == ToiletLevel.SLOPE_LEVEL) 2 else 7
        MapSymbol.PISTE_NUMBER -> 4
        MapSymbol.LIFT -> 5
        MapSymbol.PISTE_NAME -> 6
    }

    /** Approximate footprint in screen points, generous so text never collides. */
    private fun size(l: MapLabel): Pair<Double, Double> = when (l.symbol) {
        MapSymbol.AREA -> 11.0 * l.text.length + 10 to 22.0
        MapSymbol.LIFT -> 6.5 * l.text.length + 8 + 18 to 18.0 // + the lift icon ahead of the name
        MapSymbol.PISTE_NUMBER -> 24.0 to 24.0
        MapSymbol.PISTE_NAME -> 6.5 * l.text.length + 8 to 16.0
        MapSymbol.STATION -> 8.0 to 8.0
        MapSymbol.RESTAURANT, MapSymbol.BAR, MapSymbol.TOILETS -> 26.0 to 26.0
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
