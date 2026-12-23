package app.pistio.core.map

import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import app.pistio.core.activity.LiveTrack

/** What a [LayerLine] is drawn as: a slope in its colour, or a lift. */
enum class LayerKind { PISTE, LIFT }

/**
 * One line of the pre-built piste map: consecutive slopes of the same colour chained into one line, or one lift.
 * [levels] holds the line simplified for each of [PisteLayers.LEVEL_MAX_ZOOM] (coarsest first; the last is the
 * full geometry). [box] is for culling lines outside the view. [order] is the draw order (easy under hard).
 */
class LayerLine(
    val index: Int,
    val kind: LayerKind,
    val difficulty: PisteDifficulty?,
    /** ARGB fill colour. */
    val color: Long,
    val order: Int,
    val wayIds: List<String>,
    val levels: List<List<Coordinate>>,
    val box: BoundingBox,
    /** Closed today: drawn dotted ([PisteMapStyle.closedDots]). */
    val closed: Boolean = false,
) {
    fun coordinates(level: Int): List<Coordinate> = levels[level.coerceIn(0, levels.lastIndex)]
}

/**
 * The slopes and lifts of a ski area as a few pre-built, pre-simplified lines, built once per area (off the
 * main thread) so the map never re-derives geometry while panning or when a GPS fix arrives:
 *
 * - slopes of the same colour that meet end to end are chained into one line (an OSM piste is often split
 *   into many ways at every junction), which cuts the number of map overlays by about half;
 * - what's closed today is a line of its own, never chained to what's open: it's drawn dotted;
 * - every line is Douglas-Peucker simplified for a few zoom levels: zoomed out, a slope needs a handful of
 *   points, not hundreds.
 */
class PisteLayers private constructor(
    /** Slopes, in draw order (easy first, so harder runs are on top). */
    val pistes: List<LayerLine>,
    val lifts: List<LayerLine>,
) {
    val lineCount: Int get() = pistes.size + lifts.size

    /** Points drawn at [level], for diagnostics. */
    fun pointCount(level: Int): Int = (pistes + lifts).sumOf { it.coordinates(level).size }

    companion object {
        /**
         * Simplification levels: below each zoom the matching tolerance (metres) is used. About one screen
         * point at the start of each range, so the simplification is invisible.
         */
        val LEVEL_MAX_ZOOM = doubleArrayOf(12.5, 14.0, 15.5, Double.POSITIVE_INFINITY)
        private val LEVEL_TOLERANCE = doubleArrayOf(16.0, 6.0, 2.0, 0.0)

        /** The simplification level to draw at Web Mercator [zoom]. */
        fun level(zoom: Double): Int = LEVEL_MAX_ZOOM.indexOfFirst { zoom < it }.let { if (it < 0) LEVEL_MAX_ZOOM.lastIndex else it }

        /** [closed]: the ways drawn as closed today (see [closedToday][app.pistio.core.community.closedToday]). */
        fun build(map: ResortMap, closed: Set<String> = map.closedWays): PisteLayers {
            val style = PisteMapStyle
            var index = 0
            val pistes = map.ways.values.filter { it.type == WayType.PISTE && it.geometry.size >= 2 && !it.closedForGood }
                .groupBy { style.pisteColor(it.difficulty) to (it.id in closed) }
                .flatMap { (look, ways) ->
                    val (color, shut) = look
                    chains(ways).map { chain ->
                        val d = chain.first().difficulty
                        line(0, LayerKind.PISTE, d, color, style.drawOrder(d), chain.map { it.id }, join(chain), shut)
                    }
                }
                .sortedWith(compareBy<LayerLine>({ it.order }, { it.wayIds.first() }))
                .map { it.withIndex(index++) }
            val lifts = map.ways.values.filter { it.isLift && it.geometry.size >= 2 && !it.closedForGood }.sortedBy { it.id }
                .map { line(index++, LayerKind.LIFT, null, style.LIFT, 100, listOf(it.id), it.geometry, it.id in closed) }
            return PisteLayers(pistes, lifts)
        }

        private fun line(index: Int, kind: LayerKind, d: PisteDifficulty?, color: Long, order: Int, ids: List<String>, c: List<Coordinate>, closed: Boolean) =
            LayerLine(index, kind, d, color, order, ids,
                LEVEL_TOLERANCE.map { t -> if (t <= 0) c else LiveTrack.simplify(c, t) },
                BoundingBox.enclosing(c)!!, closed)

        private fun LayerLine.withIndex(i: Int) = LayerLine(i, kind, difficulty, color, order, wayIds, levels, box, closed)

        private fun key(c: Coordinate): Long =
            (kotlin.math.round(c.latitude * 1e6).toLong() shl 32) xor kotlin.math.round(c.longitude * 1e6).toLong()

        /** Ways (all the same colour) chained where one ends where another starts or ends; each way used once. */
        private fun chains(ways: List<MapWay>): List<List<Oriented>> {
            val byEnd = HashMap<Long, MutableList<Int>>()
            ways.forEachIndexed { i, w ->
                byEnd.getOrPut(key(w.geometry.first())) { mutableListOf() } += i
                byEnd.getOrPut(key(w.geometry.last())) { mutableListOf() } += i
            }
            val used = BooleanArray(ways.size)
            val out = mutableListOf<List<Oriented>>()
            // Start from ways whose start is a dead end or junction, so chains run end to end; then the rest (loops).
            val starts = ways.indices.sortedBy { i -> if ((byEnd[key(ways[i].geometry.first())]?.size ?: 0) == 2) 1 else 0 }
            for (s in starts) {
                if (used[s]) continue
                used[s] = true
                val chain = ArrayDeque<Oriented>().apply { add(Oriented(ways[s], false)) }
                // Extend forward from the chain's end, then backward from its start.
                while (true) {
                    val end = chain.last().end
                    val next = byEnd[key(end)]?.firstOrNull { !used[it] } ?: break
                    used[next] = true
                    val w = ways[next]
                    chain.addLast(Oriented(w, key(w.geometry.first()) != key(end)))
                }
                while (true) {
                    val start = chain.first().start
                    val prev = byEnd[key(start)]?.firstOrNull { !used[it] } ?: break
                    used[prev] = true
                    val w = ways[prev]
                    chain.addFirst(Oriented(w, key(w.geometry.last()) != key(start)))
                }
                out += chain.toList()
            }
            return out
        }

        private fun join(chain: List<Oriented>): List<Coordinate> {
            val out = ArrayList<Coordinate>()
            for (o in chain) {
                val g = if (o.reversed) o.way.geometry.asReversed() else o.way.geometry
                if (out.isEmpty()) out.addAll(g) else out.addAll(g.subList(1, g.size))
            }
            return out
        }
    }

    private class Oriented(val way: MapWay, val reversed: Boolean) {
        val id: String get() = way.id
        val difficulty: PisteDifficulty? get() = way.difficulty
        val start: Coordinate get() = if (reversed) way.geometry.last() else way.geometry.first()
        val end: Coordinate get() = if (reversed) way.geometry.first() else way.geometry.last()
    }
}
