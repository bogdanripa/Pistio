package app.pistio.core.presence

import app.pistio.core.Coordinate
import app.pistio.core.map.LiftType
import app.pistio.core.map.ResortMap

/**
 * Where the lifts start: small geofences there let the phone wake Pistio when a skier gets to (or leaves) a lift's
 * bottom station, so the morning needs no background GPS before the day starts (no location arrow). Only then a
 * short precise burst checks for a lift ride (see [SkiStartDetector]).
 *
 * OSM draws an aerialway from its bottom station to its top, so a lift's first point is its base. Bases a few
 * metres apart (two chairlifts from one station) become one fence. Gondolas and cable cars, the usual first
 * ride of the day, count as 2 km nearer; then the nearest.
 */
object LiftBases {
    /** A fence: the base of one or more lifts. */
    data class Base(val id: String, val center: Coordinate, val lifts: List<String>, val main: Boolean)

    /** Bases closer than this are one fence. */
    const val MERGE_METRES = 120.0
    /** The fence around a base: big enough for iOS and Android to notice reliably, small enough to mean "at the lift". */
    const val RADIUS_METRES = 150.0

    private val skipped = setOf(LiftType.ROPE_TOW, LiftType.MAGIC_CARPET)
    private val main = setOf(LiftType.GONDOLA, LiftType.CABLE_CAR, LiftType.MIXED_LIFT, LiftType.FUNICULAR)

    /** The bases of [map]'s lifts, [max] at most, nearest [near] first (main lifts 2 km ahead). */
    fun of(map: ResortMap, near: Coordinate?, max: Int): List<Base> {
        val lifts = map.ways.values
            .filter { it.isLift && it.geometry.size >= 2 && it.liftType !in skipped && it.length >= 150.0 }
            // Main lifts first, so a shared station's fence sits on (and is named after) its gondola.
            .sortedWith(compareBy({ it.liftType !in main }, { it.id }))
        val bases = mutableListOf<Base>()
        for (l in lifts) {
            val at = l.geometry.first()
            val i = bases.indexOfFirst { it.center.distanceTo(at) < MERGE_METRES }
            val isMain = l.liftType in main
            if (i >= 0) bases[i] = bases[i].copy(lifts = bases[i].lifts + l.id, main = bases[i].main || isMain)
            else bases += Base("pistio.lift.${l.id}", at, listOf(l.id), isMain)
        }
        // Nearest first; a gondola or cable car counts as 2 km nearer (the usual first ride from the village).
        return bases.sortedWith(compareBy<Base>({ b -> (near?.let { b.center.distanceTo(it) } ?: 0.0) - (if (b.main) 2_000.0 else 0.0) }, { it.id }))
            .take(max.coerceAtLeast(0))
    }

    /** Fence ids start with this, so the platform code can tell them from the ski-area circles. */
    const val PREFIX = "pistio.lift."
}
