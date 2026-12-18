package app.pistio.core.routing

import app.pistio.core.Coordinate
import app.pistio.core.map.WayType

/**
 * What the phones do when [RouteTracker] asks for a reroute, shared so iOS and Android behave alike. Pure: the
 * caller passes the time (epoch s).
 *
 * - A reroute that gives back the same way ([same]) changes nothing: no "Rerouting…", no "New route", and no new
 *   request ([mayRequest]) for [HOLD_SECONDS] unless the skier moves [HOLD_METRES] or boards a lift. Standing in a
 *   lift queue a little off the line used to replan to the identical route every 20 s.
 * - At most one request every [MIN_GAP_SECONDS] (a lift being boarded always goes through).
 * - "New route" ([shouldSpeak]) is said once per route and at most once every [SPEAK_GAP_SECONDS].
 */
class RerouteGate {
    companion object {
        const val HOLD_SECONDS = 120.0
        const val HOLD_METRES = 150.0
        const val MIN_GAP_SECONDS = 30.0
        const val SPEAK_GAP_SECONDS = 60.0

        /** The way a route takes, for telling a new route from the same one: its lifts, slopes and paths in order. */
        fun key(route: Route): List<String> =
            route.steps.filter { it.wayId != RouteStep.TO_START }.map { it.wayId }
                .fold(mutableListOf()) { acc, id -> if (acc.lastOrNull() != id) acc += id; acc }

        /** [fresh] takes the same way as what's left of the [current] route (walks to the start aside). */
        fun same(current: Route, fresh: Route): Boolean {
            val a = key(current)
            val b = key(fresh)
            if (a == b) return true
            // The current step may already be half done: the same way with a lift or path just finished counts too.
            return a.size == b.size + 1 && a.drop(1) == b && current.steps.firstOrNull()?.type == WayType.CONNECTOR
        }
    }

    private var heldUntil = Double.NEGATIVE_INFINITY
    private var heldAt: Coordinate? = null
    private var lastRequest = Double.NEGATIVE_INFINITY
    private var lastSpoken = Double.NEGATIVE_INFINITY
    private var spokenFor: List<String>? = null

    /** Whether to ask the router now. [boarding]: the skier is getting on a lift that isn't on the route. */
    fun mayRequest(now: Double, at: Coordinate, boarding: Boolean): Boolean {
        if (boarding) return true
        if (now - lastRequest < MIN_GAP_SECONDS) return false
        val held = heldAt
        if (held != null && now < heldUntil && at.distanceTo(held) <= HOLD_METRES) return false
        return true
    }

    /**
     * The router answered [fresh] for a skier at [at] following [current] (what's left of it). True: a different way,
     * follow it. False: the same way, keep the current route, say and show nothing; requests are held for a while.
     */
    fun accept(now: Double, at: Coordinate, current: Route, fresh: Route): Boolean {
        lastRequest = now
        if (same(current, fresh)) {
            heldUntil = now + HOLD_SECONDS
            heldAt = at
            return false
        }
        heldAt = null
        heldUntil = Double.NEGATIVE_INFINITY
        return true
    }

    /** Whether to say "New route" for [route]: never twice for the same way, never more than once a minute. */
    fun shouldSpeak(now: Double, route: Route): Boolean {
        val k = key(route)
        if (k == spokenFor || now - lastSpoken < SPEAK_GAP_SECONDS) return false
        spokenFor = k
        lastSpoken = now
        return true
    }

    /** A new destination or guidance stopped: start afresh. */
    fun reset() {
        heldUntil = Double.NEGATIVE_INFINITY
        heldAt = null
        lastRequest = Double.NEGATIVE_INFINITY
        lastSpoken = Double.NEGATIVE_INFINITY
        spokenFor = null
    }
}
