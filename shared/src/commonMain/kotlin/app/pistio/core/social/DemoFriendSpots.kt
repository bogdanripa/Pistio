package app.pistio.core.social

import app.pistio.core.Coordinate
import app.pistio.core.activity.ActivityKind
import app.pistio.core.map.MapWay
import app.pistio.core.map.PointOfInterest
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType

/**
 * Where the three demo friends (guests and developer sign-in only, never real accounts) stand, around me, so every
 * one-tap message has someone to show it on: Ana half-way up the lift nearest me, Mihai stopped on a slope ~600 m
 * away and lower than me, for a few minutes, Ioana at the nearest hut. Null when I'm not on this map (the apps keep their fixed layout).
 */
object DemoFriendSpots {
    data class Spot(val position: Coordinate, val activity: ActivityKind, val way: MapWay?, val stillForS: Double?)
    data class Layout(val ana: Spot?, val mihai: Spot?, val ioana: Spot?) {
        operator fun get(i: Int): Spot? = when (i) { 0 -> ana; 1 -> mihai; 2 -> ioana; else -> null }
        fun at(i: Int): Spot? = get(i)
    }

    /** Re-place them once I've moved this far from where they were placed. */
    const val REPLACE_AFTER_M = 250.0

    fun around(map: ResortMap, me: Coordinate?): Layout? {
        if (me == null || !me.isValid || map.boundingBox?.contains(me) != true) return null
        val myNode = map.nearestNode(me) ?: return null
        val myHeight = map.elevation.relativeHeight(myNode)

        val lift = map.ways.values.filter { it.type == WayType.LIFT && it.isNamed && it.geometry.size >= 2 }
            .minByOrNull { it.geometry.first().distanceTo(me) }
        val ana = lift?.let { Spot(it.geometry[it.geometry.size / 2], ActivityKind.LIFT, it, null) }

        // A slope node 80–400 m lower than me, about 600 m away (I won't ski past him before he moves on); else a slope
        // node about 300 m away.
        val near = map.nodes.indices.map { it to map.nodes[it].distanceTo(me) }.filter { it.second in 150.0..2500.0 }
        fun onSlope(n: Int): MapWay? = map.nearestWay(map.nodes[n], 30.0)?.takeIf { it.type == WayType.PISTE }
        val lower = near.filter { (n, _) -> (myHeight - map.elevation.relativeHeight(n)) in 80.0..400.0 }.sortedBy { kotlin.math.abs(it.second - 600) }
        val pick = (lower + near.sortedBy { kotlin.math.abs(it.second - 300) }).asSequence()
            .mapNotNull { (n, _) -> onSlope(n)?.let { map.nodes[n] to it } }.firstOrNull()
        val best: Pair<Coordinate, MapWay>? = pick
        val mihai = best?.let { (c, w) -> Spot(c, ActivityKind.STOPPED, w, 240.0) }

        val hut = map.pointsOfInterest.filter { (it.kind == PointOfInterest.Kind.RESTAURANT || it.kind == PointOfInterest.Kind.BAR) && it.name != null }
            .minByOrNull { it.coordinate.distanceTo(me) }?.takeIf { it.coordinate.distanceTo(me) < 5000 }
        val ioana = hut?.let { Spot(Coordinate(it.coordinate.latitude + 0.0001, it.coordinate.longitude), ActivityKind.STOPPED, null, 900.0) }
        return Layout(ana, mihai, ioana)
    }
}
