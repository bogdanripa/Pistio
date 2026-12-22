package app.pistio.core.social

import app.pistio.core.Coordinate
import app.pistio.core.map.ResortFinder
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.SkiAreaCatalog
import app.pistio.core.net.Backoff

/**
 * Who my live position is for. With nobody to see it (no friend, no group with someone else in it) it isn't sent,
 * and nobody's position is asked for. It's also only ever sent from inside a ski area.
 */
object LiveSharing {
    /** While recording with the app off screen and nobody to share with: how often to look for a first friend (s). */
    const val FRIEND_CHECK_S = 300.0

    /** A fix rougher than this (m) can't tell that I've left the ski area. */
    const val LEFT_ACCURACY_M = 500.0

    /** Someone could see me: a friend, or somebody else in one of my groups. */
    fun hasAudience(graph: SocialGraph, meId: String, now: Double): Boolean =
        graph.friends.isNotEmpty() || graph.activeGroups(now).any { g -> g.memberIds.any { it != meId } }

    /**
     * The ski area I'm physically in, or null. [open] is the one on the map: it may be one I'm exploring from
     * elsewhere, so it only counts when I'm in it. Then the areas on the phone, then the bundled list (no network).
     */
    fun areaAt(c: Coordinate, open: ResortInfo?, known: List<ResortInfo>, catalog: SkiAreaCatalog): ResortInfo? {
        fun here(r: ResortInfo) = r.box.expanded(ResortFinder.MARGIN).contains(c)
        return open?.takeIf(::here) ?: ResortFinder.known(c, known) ?: catalog.near(c, 5_000.0).firstOrNull(::here)
    }
}

/**
 * The one position of a ski day sent when nobody can see me live. The server notes the ski area and the day from it,
 * for "you skied near", fresh snow and the season opening.
 *
 * The first fix of the day waits here until it's sent: offline all day, it goes when the connection is back, with the
 * time it was taken. [sentDay] is the last day that went (yyyy-mm-dd, local), kept by the app across launches.
 * Times are epoch seconds. Not thread-safe.
 */
class DayPosition(sentDay: String?) {
    val backoff = Backoff(baseS = 30.0, maxS = 600.0)

    var sentDay: String? = sentDay
        private set

    var pending: LiveFix? = null
        private set
    private var pendingDay: String? = null
    private var inFlight = false

    /** [day]'s position isn't here yet: worth building a fix for. */
    fun wants(day: String): Boolean = day != sentDay && day != pendingDay

    /** A fix while recording on [day], in a ski area. Only the day's first one is kept. */
    fun offer(fix: LiveFix, day: String) {
        if (fix.area == null || fix.dayStart == null || !wants(day)) return
        // Only what the day needs: no battery, slope or destination.
        pending = fix.copy(way = null, battery = null, charging = null, heading = null)
        pendingDay = day
    }

    /** What to send now, or null (nothing waiting, offline, or backing off). Then call [done]. */
    fun next(now: Double, online: Boolean): LiveFix? {
        val p = pending ?: return null
        if (inFlight) return null
        if (now - p.at > MAX_AGE_S) { clear(); return null }
        if (!online || !backoff.ready(now)) return null
        inFlight = true
        return p
    }

    /** The server answered [status] (0: no answer). True when the day went: keep [sentDay]. */
    fun done(status: Int, now: Double): Boolean {
        inFlight = false
        if (Backoff.isTransient(status)) { backoff.failed(now); return false }
        backoff.succeeded()
        val ok = status in 200..299
        // A real error (400) won't change by sending it again.
        if (ok || !Backoff.isSignedOut(status)) { pendingDay?.let { sentDay = it }; clear() }
        return ok
    }

    /** Signed out or sharing turned off: nothing waiting goes. */
    fun clear() { pending = null; pendingDay = null }

    companion object {
        /** The server takes nothing older. */
        const val MAX_AGE_S = 12 * 3600.0

        /** PUT /api/location body when I've left the ski area: no position, the server drops the one it had. */
        const val AWAY_BODY = """{"away":true}"""
    }
}
