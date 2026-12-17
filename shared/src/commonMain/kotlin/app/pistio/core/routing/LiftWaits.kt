package app.pistio.core.routing

import app.pistio.core.map.LiftType
import app.pistio.core.map.MapWay
import kotlin.math.max

/**
 * How long a lift costs before and after the ride. There is always some dead time at the bottom (walk in,
 * a short line, the chair or cabin) even when nobody has reported a queue; a reported or measured queue
 * replaces it when longer, rather than adding to it.
 */
object LiftWaits {
    /** Getting off at the top and clear of the station (s). */
    const val UNLOAD = 30.0
    /** From the front of the line to sitting on the lift (s). */
    const val LOADING = 60.0

    /** The lift type's default, moved toward this skier's own measured waits ([SkierProfile.liftDeadTime]). */
    fun typical(t: LiftType, profile: SkierProfile): Double = profile.liftDeadTime[t.osmValue] ?: t.boardingTime

    /** Expected wait at [way]'s bottom station (s): the live queue when there is one, else the typical dead time. */
    fun deadTime(way: MapWay, t: LiftType, profile: SkierProfile, conditions: RoutingConditions): Double {
        val base = typical(t, profile)
        val q = conditions.queueDelay[way.id] ?: return base
        return max(base, q + LOADING)
    }
}
