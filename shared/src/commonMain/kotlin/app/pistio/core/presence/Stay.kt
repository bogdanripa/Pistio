package app.pistio.core.presence

import app.pistio.core.conditions.ConditionsAsk
import app.pistio.core.map.ResortInfo
import kotlinx.serialization.Serializable

/*
 * "I'm staying at Madonna": what the phone tells the server so the 7 AM weather briefing reaches people who are at a
 * ski area, and only them. It rides on location fixes the app already has (presence checks, the open app): it never
 * asks for one. Only the ski area is sent, never where I am.
 */

/** What the server was last told (kept on the phone). */
@Serializable
data class StayMemory(
    val user: String,
    val area: String,
    /** The place the weather is for, "lat,lon" or "lat,lon,alt": sent again when the map gives a better one (the top lift station). */
    val point: String,
    /** The phone could see itself leave (background location on). */
    val monitored: Boolean,
    /** When I was there, as last sent (epoch s). */
    val seenAt: Double,
    /** Left, but the server hasn't heard yet (no signal): told at the next chance. */
    val leaving: Boolean = false,
)

/** Where the weather is for: the top lift station, or the middle of the area without a height. */
data class StayPoint(val lat: Double, val lon: Double, val alt: Double?)

enum class StayStep { NONE, SEND, LEAVE }

object Stays {
    /** Staying "at" a ski area: in it, or this close to it (a hotel down the road). */
    const val NEAR_M = 10_000.0
    /** A fix older than this says nothing about where I am now. */
    const val MAX_FIX_AGE_S = 15 * 60.0
    /** Still there: confirmed this often at most, with a fix the app has anyway. */
    const val CONFIRM_S = 6 * 3600.0
    /** Without background location the evening matters (the server wants 18:00 or later): confirmed more often. */
    const val CONFIRM_OPEN_S = 3600.0
    /** Staying somewhere: the "moved away" circle is this small, so leaving is noticed soon (one coarse fix). */
    const val LEAVE_RADIUS_M = 12_000.0

    /** [wanted]: signed in, briefings on, notifications possible. [area]: from [PresencePolicy.stayArea], null: not at one. */
    fun step(m: StayMemory?, user: String, area: String?, point: String, monitored: Boolean, at: Double, wanted: Boolean): StayStep = when {
        !wanted || area == null -> if (m != null) StayStep.LEAVE else StayStep.NONE
        m == null || m.leaving || m.user != user || m.area != area || m.point != point || m.monitored != monitored -> StayStep.SEND
        at - m.seenAt >= (if (monitored) CONFIRM_S else CONFIRM_OPEN_S) -> StayStep.SEND
        else -> StayStep.NONE
    }

    /**
     * The weather point for [ask] (built with the ski area's map when it's on the phone). Without the map, the one the
     * server already has for this area stays: it may be the better one.
     */
    fun point(ask: ConditionsAsk, m: StayMemory?, area: String): String {
        val top = ask.top
        if (top == null && m != null && m.area == area) return m.point
        return if (top != null) "${top.at.latitude},${top.at.longitude},${top.alt}" else "${ask.area.center.latitude},${ask.area.center.longitude}"
    }

    fun parse(point: String): StayPoint? {
        val p = point.split(',').map { it.toDoubleOrNull() ?: return null }
        return if (p.size < 2) null else StayPoint(p[0], p[1], p.getOrNull(2))
    }

    /** A briefing push that arrived: only if this phone still counts itself there (Android builds its own notification). */
    fun shows(m: StayMemory?, area: String?): Boolean = m != null && !m.leaving && m.area == area
}

/** The ski area I'm staying at with this fix; [current] is kept while it's still close, so two neighbours don't alternate. */
fun PresencePolicy.stayArea(c: app.pistio.core.Coordinate, current: String?): ResortInfo? {
    val (zone, r) = zoneOf(c)
    if (r == null || zone == PresenceZone.AT_RESORT) return r
    return areas.firstOrNull { it.id == current && distanceTo(it, c) <= Stays.NEAR_M } ?: r.takeIf { distanceTo(it, c) <= Stays.NEAR_M }
}
