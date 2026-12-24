package app.pistio.core.voice

import app.pistio.core.Coordinate
import app.pistio.core.activity.QueueLevel
import app.pistio.core.group.FriendFix
import app.pistio.core.group.Regroup
import app.pistio.core.community.LiveReportStyle
import app.pistio.core.live.BoardStatus
import app.pistio.core.i18n.Speech
import app.pistio.core.map.DayHours
import app.pistio.core.map.MapWay
import app.pistio.core.map.OperatingStatus
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import app.pistio.core.map.capitalizeFirst
import app.pistio.core.routing.HoursSource
import app.pistio.core.routing.LiftHours
import app.pistio.core.routing.LiftWait
import app.pistio.core.routing.LiftWaits
import app.pistio.core.routing.Route
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import app.pistio.core.routing.WaitSource
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.max

/**
 * What the skier asked of the routes by voice, on top of their settings: lifts and slopes to go round today, and
 * nothing harder than [limit] on the way being followed ("the easiest way down"). One per navigator. [saved] is
 * what [save] was last given: what's avoided lasts the day, also when the app restarts.
 */
class VoiceWishes(saved: String?, private val save: (String) -> Unit) {
    private var day = saved?.substringBefore('|').orEmpty()
    private var ids: Set<String> = saved?.substringAfter('|', "").orEmpty().split(',').filter { it.isNotEmpty() }.toSet()

    /** For the way being followed; the navigator clears it with the next destination. */
    var limit: PisteDifficulty? = null

    fun avoided(now: Double): Set<String> = if (day == today(now)) ids else emptySet()

    fun avoid(way: MapWay, map: ResortMap, now: Double) = keep(avoided(now) + pieces(way, map), now)

    fun use(way: MapWay, map: ResortMap, now: Double) = keep(avoided(now) - pieces(way, map), now)

    fun profile(p: SkierProfile): SkierProfile = limit?.let { VoiceAnswers.noHarder(p, it) } ?: p

    fun conditions(c: RoutingConditions): RoutingConditions = c.goingRound(avoided(c.now))

    private fun keep(all: Set<String>, now: Double) {
        day = today(now)
        ids = all
        save("$day|${ids.joinToString(",")}")
    }

    /** A slope is often drawn in several pieces: all of them. */
    private fun pieces(way: MapWay, map: ResortMap): Set<String> =
        if (!way.isNamed) setOf(way.id)
        else map.ways.values.filter { it.type == way.type && it.ref == way.ref && it.name == way.name && it.liftType == way.liftType }.mapTo(mutableSetOf(way.id)) { it.id }

    private fun today(now: Double) = Instant.fromEpochSeconds(now.toLong()).toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()
}

/** The answers to spoken questions about queues, opening hours, friends and the way down. They say what isn't known. */
object VoiceAnswers {
    /** Lifts further than this (s) aren't "near you". */
    private const val NEAR = 20 * 60.0

    /** "Which lift has the shortest queue?": among the open lifts nearby that somebody measured. */
    fun shortestQueue(router: Router, me: Coordinate, profile: SkierProfile, conditions: RoutingConditions, s: Speech): String {
        val map = router.map
        val tree = router.tree(me, profile, conditions)
        val best = map.catalog.asSequence().filter { it.isLift && !isClosed(it, conditions) }.mapNotNull { lift ->
            val away = lift.geometry.firstOrNull()?.let { map.nearestNode(it) }?.let { tree.costTo(it) }?.takeIf { it <= NEAR } ?: return@mapNotNull null
            if (conditions.liftHours?.boarding(lift, conditions.departAt + away)?.let { it is LiftHours.Boarding.Yes } == false) return@mapNotNull null
            measured(lift, profile, conditions, away)?.let { Triple(lift, it, away) }
        }.minWithOrNull(compareBy({ kotlin.math.round(queue(it.second) / 60) }, { it.third })) ?: return s.texts.voiceNoQueuesKnown
        return s.texts.voiceShortestQueue(lift = s.name(best.first), wait = say(best.second, s), time = s.minutes(best.third))
    }

    /** "How busy is the Fortini chair?" */
    fun liftQueue(lift: MapWay, profile: SkierProfile, conditions: RoutingConditions, s: Speech): String =
        if (isClosed(lift, conditions)) isOpen(lift, conditions, s)
        else measured(lift, profile, conditions, 0.0)?.let { s.texts.voiceQueueAt(lift = s.name(lift).capitalizeFirst(), wait = say(it, s)) }
            ?: s.texts.voiceQueueUnknown(s.name(lift))

    /** The wait at [lift] when it rests on something: a lift type's default isn't an answer. */
    private fun measured(lift: MapWay, profile: SkierProfile, conditions: RoutingConditions, away: Double): LiftWait? {
        val t = lift.liftType ?: return null
        return LiftWaits.estimate(lift, t, profile, conditions, away).takeIf { it.source == WaitSource.LIVE || it.source == WaitSource.USUAL || it.source == WaitSource.OWN }
    }

    private fun queue(w: LiftWait) = max(0.0, w.seconds - LiftWaits.LOADING)

    private fun say(w: LiftWait, s: Speech): String {
        val q = queue(w)
        val none = QueueLevel.of(q) == QueueLevel.NONE
        return if (w.source == WaitSource.LIVE) { if (none) s.texts.voiceQueueLiveNone else s.texts.voiceQueueLive(s.minutes(q)) }
        else if (none) s.texts.voiceQueueUsualNone else s.texts.voiceQueueUsual(s.minutes(q))
    }

    private fun isClosed(way: MapWay, conditions: RoutingConditions) = way.status == OperatingStatus.CLOSED || way.closedForGood || conditions.isClosedForNow(way.id)

    /** "Is Fortini open?" */
    fun isOpen(way: MapWay, conditions: RoutingConditions, s: Speech): String {
        val name = s.name(way)
        val first = name.capitalizeFirst()
        if (way.status == OperatingStatus.CLOSED || way.closedForGood) return s.texts.voiceClosed(name).capitalizeFirst()
        if (way.id in conditions.closedWays) return s.texts.voiceClosedReported(name)
        val board = conditions.board
        if (way.id in conditions.closedByResort) return s.texts.voiceBoardClosed(who = board?.thirdParty ?: s.texts.boardTheResort, name = name)
        val saidOpen = board?.takeIf { it.card(way, conditions.now, s)?.status == BoardStatus.OPEN }?.let {
            val who = it.thirdParty ?: s.texts.boardTheResort
            if (it.updatedAt == null) s.texts.voiceBoardOpenAgeless(who = who, name = name)
            else s.texts.voiceBoardOpen(who = who, name = name, age = LiveReportStyle.age(conditions.now - it.updatedAt, s))
        }
        val hours = conditions.liftHours
        if (!way.isLift || hours == null) return saidOpen ?: s.texts.voiceNotHeardClosed(name)
        val today = hours.of(way)
        return when (val b = hours.boarding(way, conditions.now)) {
            is LiftHours.Boarding.Closed -> when {
                b.assumed -> s.texts.voiceLiftProbablyClosed(first)
                today.closed -> s.texts.voiceClosedNotToday(first)
                else -> s.texts.voiceLiftClosedNow(first)
            }
            is LiftHours.Boarding.NotYet -> s.texts.voiceLiftOpensAt(name = first, time = DayHours.clock(b.opens.opens))
            is LiftHours.Boarding.Yes -> {
                val h = today.hours
                if (b.wait <= 0 && saidOpen != null) saidOpen
                else if (h == null || today.source == HoursSource.UNKNOWN) s.texts.voiceNotHeardClosed(name)
                else if (b.wait > 0) s.texts.voiceLiftOpensAt(name = first, time = DayHours.clock(h.opens))
                else s.texts.voiceLiftOpenUntil(name = first, time = DayHours.clock(h.closes))
            }
        }
    }

    /** "When does the last lift close?" */
    fun liftHours(conditions: RoutingConditions, s: Speech): String = conditions.liftHours?.resortLine(s) ?: s.texts.liftHoursUnknown

    /** The route to follow (none: already there, or no way) and what to say. [limit]: nothing on it is harder. */
    data class WayDown(val reply: String, val route: Route? = null, val name: String = "", val limit: PisteDifficulty? = null)

    /**
     * "What's the easiest way down?": to the lowest lift station on this side of the mountain, by the gentlest colour
     * that gets there without costing hours. A setting like "rather not greens" doesn't count here.
     */
    fun easiestWayDown(router: Router, me: Coordinate, riding: MapWay?, profile: SkierProfile, conditions: RoutingConditions, s: Speech): WayDown {
        val map = router.map
        val lifts = map.ways.values.filter { it.isLift && !it.closedForGood && it.geometry.size >= 2 }
        val skiOnly = conditions.copy(closedWays = conditions.closedWays + lifts.map { it.id })
        val start = riding?.geometry?.lastOrNull() ?: me
        val anyColour = noHarder(profile, PisteDifficulty.EXPERT)
        val tree = router.tree(start, anyColour, skiOnly)
        val here = map.nearestNode(start) ?: return WayDown(s.texts.voiceNoWayDown)
        class Station(val node: Int, val lift: MapWay) { val height = map.elevation.relativeHeight(node) }
        val stations = lifts.mapNotNull { l -> map.nearestNode(l.geometry.first())?.let { Station(it, l) } }
        val skied = stations.filter { tree.isReachable(it.node) }
        val lowest = skied.minOfOrNull { it.height }
        var end = skied.filter { it.height <= lowest!! + SAME_HEIGHT }.minWithOrNull(compareBy({ !it.lift.isNamed }, { tree.costTo(it.node) }))
        // No slope goes further, but a gondola from the village ends here, and people ride it down (Sinaia, Cota 1400).
        repeat(MAX_RIDES_DOWN) {
            val from = end?.let { map.nodes[it.node] } ?: start
            val height = end?.height ?: map.elevation.relativeHeight(here)
            end = stations.filter { it.height < height - RIDE_DOWN_DROP && it.lift.geometry.last().distanceTo(from) <= TOP_NEARBY }
                .sortedBy { it.height }.firstOrNull { router.route(me, riding, it.node, anyColour, conditions) != null } ?: return@repeat
        }
        val station = end ?: return WayDown(s.texts.voiceNoWayDown)
        if (riding == null && map.elevation.relativeHeight(here) <= station.height + SAME_HEIGHT) return WayDown(s.texts.voiceAlreadyDown)
        val node = station.node
        val lift = station.lift
        val fastest = router.route(me, riding, node, anyColour, conditions) ?: return WayDown(s.texts.voiceNoWayDown)
        for (d in listOf(PisteDifficulty.NOVICE, PisteDifficulty.EASY, PisteDifficulty.INTERMEDIATE, PisteDifficulty.ADVANCED, PisteDifficulty.EXPERT)) {
            val r = router.route(me, riding, node, noHarder(profile, d), conditions)?.takeIf { it.avoidedColours.isEmpty() } ?: continue
            if (d != PisteDifficulty.EXPERT && r.duration > max(fastest.duration * DETOUR, fastest.duration + DETOUR_S)) continue
            val hardest = r.steps.filter { it.type == WayType.PISTE }.mapNotNull { map.ways[it.wayId]?.difficulty }.maxOrNull()
            val name = s.name(lift)
            val time = s.minutes(r.duration)
            val reply = if (hardest == null) s.texts.voiceWayDownByLift(lift = name, time = time)
                else s.texts.voiceWayDown(lift = name, colour = s.colour(hardest), time = time)
            return WayDown(reply, r, s.nickname(lift) ?: s.shortName(lift), hardest ?: d)
        }
        return WayDown(s.texts.voiceNoWayDown)
    }
    /** Valley stations this close in height (m) are all "down". */
    private const val SAME_HEIGHT = 40.0
    /** A lift from this much lower (m) that ends this close (m) is the way on down. */
    private const val RIDE_DOWN_DROP = 100.0
    private const val TOP_NEARBY = 300.0
    private const val MAX_RIDES_DOWN = 2
    /** An easy way may take this much longer than the fastest: times, or seconds on a short way. */
    private const val DETOUR = 3.0
    private const val DETOUR_S = 20 * 60.0

    /** The same skier, on nothing harder than [d]. Slopes of unknown difficulty don't count as easy. */
    internal fun noHarder(p: SkierProfile, d: PisteDifficulty): SkierProfile =
        p.copy(maxDifficulty = d, avoid = emptySet(), preferAvoid = emptySet(), allowUnknownDifficulty = d == PisteDifficulty.EXPERT)

    /** "Where's Ana?" [friends]: everyone whose position this phone has. */
    fun friend(name: String, friends: List<FriendFix>, router: Router, me: Coordinate, now: Double, conditions: RoutingConditions, s: Speech): String {
        val f = friends.firstOrNull { it.name == name } ?: return s.texts.voiceFriendNotHere(name)
        return Regroup(router, me, "", now, s).about(f, now, conditions)
    }

    /** " There's no good way there without the Fortini chairlift." when [route] still takes something in [avoided]; else "". */
    fun stillUses(route: Route, avoided: Set<String>, map: ResortMap, s: Speech): String {
        val way = route.steps.firstOrNull { it.wayId in avoided && !it.riding }?.let { map.ways[it.wayId] } ?: return ""
        return " " + s.texts.voiceOnlyWayUses(s.name(way))
    }
}
