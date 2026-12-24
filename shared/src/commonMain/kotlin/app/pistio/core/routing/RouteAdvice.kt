package app.pistio.core.routing

import app.pistio.core.i18n.Speech
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.WayType
import kotlin.math.max
import kotlin.math.roundToInt

/** The numbers shown before "Go" and while guiding, and when a different way has become clearly faster. */
object RouteAdvice {
    /** Lifts to ride on [route]. */
    fun lifts(route: Route): Int = route.steps.count { it.type == WayType.LIFT && !it.stayOn }

    /** "≈ 18 min" (rounded up to a minute). */
    fun about(seconds: Double): String {
        val m = max(1, (seconds / 60).roundToInt())
        return if (m < 60) "≈ $m min" else "≈ ${m / 60} h ${(m % 60).toString().padStart(2, '0')}"
    }

    /** "≈ 18 min · arrive 14:32" ([clock] is the arrival time, formatted by the app). */
    fun etaLine(seconds: Double, clock: String, sp: Speech): String = about(seconds) + " · " + sp.texts.arrive + clock

    /** "3.2 km · 2 lifts". */
    fun detailLine(route: Route, sp: Speech): String {
        val km = if (route.distance >= 1000) "${(route.distance / 100).roundToInt() / 10.0} km" else "${route.distance.roundToInt()} m"
        val n = lifts(route)
        val l = when (n) { 0 -> sp.texts.noLifts; 1 -> sp.texts.n1Lift; else -> sp.texts.liftsWithN(n) }
        return "$km · $l"
    }

    /**
     * "There's no route there that avoids green slopes. Go there anyway?", when [route] has colours the skier said no to;
     * null when it doesn't. They decide: nobody is sent down a black they ruled out, or kept from a restaurant on a green.
     */
    fun askAnyway(route: Route, sp: Speech): String? {
        val colours = route.avoidedColours.map {
            when (it) {
                PisteDifficulty.NOVICE -> sp.texts.green
                PisteDifficulty.EASY -> sp.texts.blue
                PisteDifficulty.INTERMEDIATE -> sp.texts.red
                else -> sp.texts.black
            }
        }.distinct()
        return if (colours.isEmpty()) null else sp.texts.noRouteAvoidsGoAnyway(sp.names(colours))
    }

    /** "Only way there includes black 33, red 32 and 4 more.": short, so Go stays on the screen under it. Null when there's nothing. */
    fun avoidedLine(route: Route, sp: Speech): String? {
        val slopes = route.avoidedSlopes
        if (slopes.isEmpty()) return null
        return sp.texts.onlyWayThereIncludes(if (slopes.size <= 3) sp.names(slopes) else sp.texts.andMore(slopes[0], slopes[1], slopes.size - 2))
    }

    /** On the itinerary, why [route] can't be skied now; null when its lifts run. */
    fun closedLine(route: Route, sp: Speech): String? = when {
        !route.liftsClosed -> null
        route.liftsOpenAt != null -> sp.texts.theLiftsOpenAt(route.liftsOpenAt)
        route.liftsClosedAssumed -> sp.texts.theLiftsHaveProbablyClosed
        else -> sp.texts.theLiftsHaveClosedForToday
    }

    /** The same as an answer to "take me to [name]". */
    fun closedReply(route: Route, name: String, sp: Speech): String? = when {
        !route.liftsClosed -> null
        route.liftsOpenAt != null -> sp.texts.theLiftsOpenAtFor(name = name, time = route.liftsOpenAt)
        route.liftsClosedAssumed -> sp.texts.theLiftsHaveProbablyClosedFor(name)
        else -> sp.texts.theLiftsHaveClosedFor(name)
    }

    /**
     * Seconds saved by switching to [alternative] when the current way still needs [remaining] seconds, or null when
     * it isn't worth bothering the skier (at least 3 min and 15% faster, and really a different way).
     */
    fun savings(remaining: Double, current: Route, alternative: Route): Double? {
        val saved = remaining - alternative.duration
        if (saved < max(180.0, remaining * 0.15)) return null
        val now = current.steps.map { it.wayId }.toSet()
        if (alternative.steps.filter { it.type != WayType.CONNECTOR }.all { it.wayId in now }) return null
        return saved
    }

    /** What makes the alternative different: its first lift or run not on the current route ("Chairlift 38 Spinale"). */
    fun via(current: Route, alternative: Route): String? {
        val now = current.steps.map { it.wayId }.toSet()
        return alternative.steps.firstOrNull { it.type != WayType.CONNECTOR && it.wayId !in now }?.title
    }

    /** "Faster route via Chairlift 38, saves 6 min". */
    fun fasterLine(saved: Double, via: String?, sp: Speech): String {
        val m = max(1, (saved / 60).roundToInt())
        return sp.texts.fasterRoute + (via?.let { sp.texts.via + it } ?: "") + sp.texts.savesMin(m)
    }
}

/** Another way offered while guiding: [line] is the banner, [reason] ("faster" or "closure") and [saved] seconds are for the logs. */
data class RouteOffer(val line: String, val reason: String, val saved: Double)

/**
 * Decides, while guiding, when to look for another way and whether to offer it. Two reasons: it is clearly faster
 * ([RouteAdvice.savings]), or skiers confirmed that a slope or lift still ahead is closed, and then the other way is
 * offered even if it takes longer. Offered only: the skier taps to take it. One per navigator; not thread-safe.
 */
class RouteOffers {
    private var checkedAt = 0.0
    private var mutedUntil = 0.0
    private val dismissedClosures = mutableSetOf<String>()
    private var offeredFor: String? = null

    /** Time for the once-a-minute check? Cheap: ask on every fix. */
    fun due(now: Double): Boolean {
        if (now - checkedAt < EVERY) return false
        checkedAt = now
        return true
    }

    /**
     * Is it worth planning another way? [offered] is the banner already showing: it stays, unless it leads into a
     * closure too. "Not now" quiets faster ways for 10 minutes, and that one closure for good.
     */
    fun wanted(now: Double, current: Route, remaining: Route?, offered: Route?, closed: Set<String>): Boolean {
        if (offered != null && offered.steps.none { it.wayId in closed }) return false
        return now >= mutedUntil || newClosure(current, remaining, closed) != null
    }

    /** What to offer for [alternative], or null when it isn't worth it. */
    fun offer(now: Double, remainingSeconds: Double, current: Route, remaining: Route?, alternative: Route, closed: Set<String>, sp: Speech): RouteOffer? {
        val saved = remainingSeconds - alternative.duration
        val via = RouteAdvice.via(current, alternative)
        val closure = newClosure(current, remaining, closed)
        if (closure != null && alternative.steps.none { it.wayId in closed }) {
            offeredFor = closure.wayId
            val line = sp.texts.reportedClosedNewRoute(closure.title) +
                (via?.let { sp.texts.via + it } ?: "")
            return RouteOffer(line, "closure", saved)
        }
        if (now < mutedUntil || RouteAdvice.savings(remainingSeconds, current, alternative) == null) return null
        offeredFor = null
        return RouteOffer(RouteAdvice.fasterLine(saved, via, sp), "faster", saved)
    }

    /** "Not now" on the banner. */
    fun dismissed(now: Double) {
        offeredFor?.let { dismissedClosures += it }
        offeredFor = null
        mutedUntil = now + 600
    }

    private fun newClosure(current: Route, remaining: Route?, closed: Set<String>): RouteStep? =
        closedAhead(current, remaining, closed.minus(dismissedClosures))

    companion object {
        const val EVERY = 60.0
        /** Already this far (m) down a closed slope, or up a closed lift: finishing it is the way out. */
        private const val COMMITTED = 50.0

        /** The first step still ahead on a way in [closed]. [remaining] is what's left of [current] (null: all of it). */
        fun closedAhead(current: Route, remaining: Route?, closed: Set<String>): RouteStep? {
            if (closed.isEmpty()) return null
            val left = remaining ?: current
            val first = left.steps.firstOrNull() ?: return null
            val whole = current.steps.getOrNull(current.steps.size - left.steps.size)
            val committed = first.riding || (whole != null && whole.wayId == first.wayId && whole.distance - first.distance > COMMITTED)
            return left.steps.drop(if (committed) 1 else 0).firstOrNull { it.wayId in closed }
        }
    }
}
