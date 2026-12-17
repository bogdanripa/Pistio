package app.pistio.core.routing

import app.pistio.core.Coordinate
import app.pistio.core.map.LiftType
import app.pistio.core.map.MapWay
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.WayType

/** What a skier does on one leg of the itinerary. */
enum class LegKind { RIDE, SKI, WALK }

/**
 * One line of the itinerary as people read it: "Take Gondola 37", "Ski down via Blue 73 → Red 77", "Walk 200 m".
 * The turn-by-turn [RouteStep]s stay untouched underneath (guidance still announces every junction).
 */
data class ItineraryLeg(
    val kind: LegKind,
    val title: String,
    /** The slopes a ski-down leg follows, in order ("Blue 73", "Red 73", "Red 77 Fortini"). */
    val via: List<String>,
    val distance: Double,
    val duration: Double,
    /** Indices into [Route.geometry]. */
    val startIndex: Int,
    val endIndex: Int,
    /** The hardest slope on a ski-down leg (its colour chip). */
    val difficulty: PisteDifficulty?,
    val liftType: LiftType?,
    val steps: List<RouteStep>,
) {
    /** "Blue 73 → Red 73 → Red 77 Fortini", or null when the title already says it all. */
    val subtitle: String? get() = if (kind == LegKind.SKI && via.size > 1) via.joinToString(" → ") else null
}

/** A stretch of the route line drawn one way: a lift cable, a slope in its colour, or a walk. */
data class RouteSegment(
    val kind: LegKind,
    val difficulty: PisteDifficulty?,
    val points: List<Coordinate>,
    /** Which [ItineraryLeg] this belongs to. */
    val leg: Int,
)

object Itinerary {
    /** Unnamed slope pieces shorter than this are folded into the slope around them (m). */
    const val MINOR_PISTE = 150.0
    /** Walks and skating hops shorter than this are folded into the neighbouring leg (m). */
    const val MINOR_WALK = 80.0

    private fun kindOf(step: RouteStep) = when (step.type) {
        WayType.LIFT -> LegKind.RIDE
        WayType.PISTE -> LegKind.SKI
        WayType.CONNECTOR -> LegKind.WALK
    }

    /** Ride, ski down, ride, ski down: consecutive slope steps become one leg. */
    fun legs(route: Route, ways: Map<String, MapWay>): List<ItineraryLeg> {
        // 1. Blocks: each lift alone; slopes and short hops between lifts together; long walks alone.
        val blocks = mutableListOf<MutableList<RouteStep>>()
        var current: MutableList<RouteStep>? = null
        for (s in route.steps) {
            val k = kindOf(s)
            val standsAlone = k == LegKind.RIDE || (k == LegKind.WALK && s.distance >= MINOR_WALK)
            if (standsAlone) {
                current = null
                blocks += mutableListOf(s)
            } else {
                val c = current ?: mutableListOf<RouteStep>().also { blocks += it }
                c += s
                current = c
            }
        }
        // 2. A hop of a few metres between lifts ("Walk 16 m", 23 m of slope to the gondola) joins the next leg.
        val merged = mutableListOf<MutableList<RouteStep>>()
        var carry = mutableListOf<RouteStep>()
        for (b in blocks) {
            val hop = b.none { it.type == WayType.LIFT } && b.sumOf { it.distance } < MINOR_WALK
            if (hop && blocks.size > 1) { carry += b; continue }
            merged += (carry + b).toMutableList()
            carry = mutableListOf()
        }
        if (carry.isNotEmpty()) {
            if (merged.isEmpty()) merged += carry else merged.last() += carry
        }
        return merged.map { leg(it, ways) }
    }

    private fun leg(steps: List<RouteStep>, ways: Map<String, MapWay>): ItineraryLeg {
        val distance = steps.sumOf { it.distance }
        val duration = steps.sumOf { it.duration }
        val start = steps.first().startIndex
        val end = steps.last().endIndex
        val lift = steps.firstOrNull { it.type == WayType.LIFT }
        if (lift != null) {
            return ItineraryLeg(LegKind.RIDE, lift.instruction, emptyList(), distance, duration, start, end,
                null, ways[lift.wayId]?.liftType, steps)
        }
        val pistes = steps.filter { it.type == WayType.PISTE }
        if (pistes.isEmpty()) {
            return ItineraryLeg(LegKind.WALK, steps.first().title, emptyList(), distance, duration, start, end, null, null, steps)
        }
        // Named slopes and long unnamed ones, in order, without repeats ("Blue 73 → Red 73 → Red 77").
        val via = mutableListOf<String>()
        var lastKey: String? = null
        for (p in pistes) {
            val way = ways[p.wayId]
            val named = way?.isNamed ?: true
            if (!named && p.distance < MINOR_PISTE && pistes.size > 1) continue
            // One run mapped in pieces ("Blue 85 5 Laghi", "Blue 85 (85) 5 Laghi") is one name.
            val key = way?.ref?.let { "${way.difficulty}-$it" } ?: p.title.lowercase()
            if (key == lastKey) {
                if (p.title.length < via.last().length) via[via.lastIndex] = p.title
            } else {
                via += p.title
                lastKey = key
            }
        }
        if (via.isEmpty()) via += pistes.maxBy { it.distance }.title
        val hardest = pistes.mapNotNull { ways[it.wayId]?.difficulty }.maxByOrNull { it.ordinal }
        val title = if (via.size == 1) "Ski ${via.single()}" else "Ski down"
        return ItineraryLeg(LegKind.SKI, title, via, distance, duration, start, end, hardest, null, steps)
    }

    /** The route line in pieces: lifts, slopes in their colours, walks. */
    fun segments(route: Route, ways: Map<String, MapWay>, legs: List<ItineraryLeg> = legs(route, ways)): List<RouteSegment> {
        val out = mutableListOf<RouteSegment>()
        val g = route.geometry
        legs.forEachIndexed { li, leg ->
            for (s in leg.steps) {
                val a = s.startIndex.coerceIn(0, g.lastIndex.coerceAtLeast(0))
                val b = s.endIndex.coerceIn(a, g.lastIndex.coerceAtLeast(0))
                if (b <= a) continue
                val kind = kindOf(s)
                val diff = if (kind == LegKind.SKI) ways[s.wayId]?.difficulty else null
                val last = out.lastOrNull()
                if (last != null && last.kind == kind && last.difficulty == diff && last.leg == li) {
                    out[out.lastIndex] = last.copy(points = last.points + g.subList(a + 1, b + 1))
                } else {
                    out += RouteSegment(kind, diff, g.subList(a, b + 1), li)
                }
            }
        }
        return out
    }
}
