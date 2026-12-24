package app.pistio.core.group

import app.pistio.core.Coordinate
import app.pistio.core.i18n.Speech
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import app.pistio.core.routing.MeetUpPlan
import app.pistio.core.routing.MeetUpPlanner
import app.pistio.core.routing.Participant
import app.pistio.core.routing.Route
import app.pistio.core.routing.RouteProgress
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlin.math.max
import kotlin.math.roundToInt

/** A friend's latest shared position. */
data class FriendFix(
    val id: String,
    val name: String,
    val position: Coordinate,
    val profile: SkierProfile,
    /** Epoch seconds of this position. */
    val updatedAt: Double,
    /** Battery % when this position was sent, if shared. */
    val battery: Int? = null,
    /** They turned location sharing off on purpose (not the same as losing signal). */
    val sharingPaused: Boolean = false,
)

enum class RegroupStatus {
    /** At the meeting point. */
    HERE,
    /** On the way, roughly as expected. */
    COMING,
    /** Left the expected way (wrong turn, or chose another slope); ETA recomputed. */
    OFF_COURSE,
    /** Hasn't moved for a while, away from the meeting point and not on a lift. */
    STOPPED,
    /** No position update for a while (no signal, flat battery, app closed): shown as "last seen". */
    LAST_SEEN,
    /** They paused location sharing themselves. Not a worry, just unknown. */
    PAUSED,
    /** No open way to the meeting point at their level. */
    CANT_REACH,
}

data class MemberStatus(
    val id: String,
    val name: String,
    val status: RegroupStatus,
    /** Seconds until they reach the meeting point (null when here, unknown or unreachable). */
    val eta: Double?,
    /** Seconds without moving (STOPPED) or since they were last seen (LAST_SEEN, PAUSED). */
    val idleFor: Double,
    /** Where they are, for display ("Lupului") and speech ("the red Lupului slope"). */
    val whereShort: String?,
    val whereSpoken: String?,
    /** True when it's worth the waiting skier's attention (long stop, long silence, can't reach). */
    val concern: Boolean,
    val position: Coordinate,
    /** Their way to the meeting point, to draw on the map. */
    val route: Route?,
    /** Battery % at their last position, if shared. */
    val battery: Int?,
    /** [whereSpoken] is a lift, not a slope: Romanian says "în telescaun" but "pe pârtie". */
    val onLift: Boolean = false,
)

data class RegroupSummary(
    val meetingName: String,
    val meetingPoint: Coordinate,
    val members: List<MemberStatus>,
    /** Seconds until everyone is at the meeting point; null when someone can't get there, is out of touch or paused. */
    val allTogetherIn: Double?,
    /** True when someone is stopped, so [allTogetherIn] is a lower bound ("at least 4 minutes"). */
    val togetherIsMinimum: Boolean,
    val everyoneHere: Boolean,
    /** A meeting point that brings the group together clearly sooner (e.g. someone went down the wrong side). */
    val alternative: MeetUpPlan?,
    /** One-line summary to speak or show ("Ana is here. Mihai is about 2 minutes away. …"). */
    val spoken: String,
    /** What changed since the previous update and deserves an announcement/notification. */
    val news: List<String>,
)

/**
 * "I'm at the bottom: is everyone coming, is everyone OK, how long do I wait?"
 *
 * Started by whoever arrives first, at their position. For each friend it remembers the way they
 * should take to the meeting point and watches their shared positions:
 *  - a wrong turn shows as leaving that way (same jitter filtering as navigation), then the ETA is
 *    recomputed along whatever way is now possible, lifts included;
 *  - a stop is no movement beyond [moveRadius] for [stoppedAfter] (worth attention after [concernAfter]);
 *  - silence is no update for [lastSeenAfter]: they show as "last seen N minutes ago on …" (worth
 *    attention after [lastSeenConcernAfter]: gaps are common on a mountain, so it doesn't alarm too early);
 *  - someone who paused sharing on purpose is shown as such and never raises a concern.
 * Everything it says is in the skier's language and uses their nicknames for lifts and slopes.
 * It stays quiet unless something changes: [RegroupSummary.news] holds only new events.
 */
class Regroup(
    private val router: Router,
    val meetingPoint: Coordinate,
    val meetingName: String,
    val startedAt: Double,
    val speech: Speech,
) {
    constructor(router: Router, meetingPoint: Coordinate, meetingName: String, startedAt: Double) :
        this(router, meetingPoint, meetingName, startedAt, Speech.EN)

    var hereRadius = 60.0
    var moveRadius = 35.0
    var stoppedAfter = 120.0
    var concernAfter = 300.0
    var lastSeenAfter = 180.0
    var lastSeenConcernAfter = 600.0
    /** Suggest another meeting point only if it saves at least this many seconds. */
    var alternativeSaves = 180.0

    private val map: ResortMap get() = router.map
    private val meetingNode: Int? = map.nearestNode(meetingPoint)

    private class Track(
        var anchor: Coordinate,
        var anchorTime: Double,
        var progress: RouteProgress?,
        var offCourse: Boolean = false,
        var last: RegroupStatus? = null,
        var lastConcern: Boolean = false,
    )

    private val tracks = HashMap<String, Track>()
    private var everyoneWasHere = false
    private var updates = 0

    fun update(friends: List<FriendFix>, now: Double, conditions: RoutingConditions): RegroupSummary {
        val members = friends.map { status(it, now, conditions) }
        val waiting = members.filter { it.status != RegroupStatus.HERE }
        val everyoneHere = members.isNotEmpty() && waiting.isEmpty()
        val allTogether = when {
            everyoneHere -> 0.0
            members.isEmpty() -> null
            waiting.any { it.status == RegroupStatus.CANT_REACH || it.status == RegroupStatus.LAST_SEEN || it.status == RegroupStatus.PAUSED || it.eta == null } -> null
            else -> waiting.maxOf { it.eta!! }
        }

        val news = mutableListOf<String>()
        for (m in members) {
            val t = tracks.getValue(m.id)
            // The first update is summed up by [RegroupSummary.spoken]; news is only what changes after.
            if (t.last != null && (m.status != t.last || (m.concern && !t.lastConcern))) newsFor(m, t.last)?.let { news += it }
            t.last = m.status
            t.lastConcern = m.concern
        }
        if (everyoneHere && !everyoneWasHere && updates > 0) { news.clear(); news += speech.texts.everyonesHere }
        updates++
        everyoneWasHere = everyoneHere

        val alternative = if (!everyoneHere && (allTogether == null || allTogether > 6 * 60) &&
            members.any { it.status == RegroupStatus.OFF_COURSE || it.status == RegroupStatus.CANT_REACH }
        ) alternative(friends, allTogether, conditions) else null

        val minimum = waiting.any { it.status == RegroupStatus.STOPPED }
        return RegroupSummary(meetingName, meetingPoint, members, allTogether, minimum, everyoneHere, alternative,
            speak(members, allTogether, minimum, everyoneHere), news)
    }

    /** "Where's Ana?": one friend, with how far they are from [meetingPoint] (where the skier asks from). */
    fun about(f: FriendFix, now: Double, conditions: RoutingConditions): String {
        val m = status(f, now, conditions)
        return when (m.status) {
            RegroupStatus.COMING, RegroupStatus.OFF_COURSE -> speech.texts.voiceFriendAway(name = m.name, on = on(m), m = min(m.eta))
            RegroupStatus.HERE -> speech.texts.itIsHere(m.name)
            RegroupStatus.STOPPED -> speech.texts.stoppedAgo(name = m.name, m = min(m.idleFor), on = on(m))
            RegroupStatus.LAST_SEEN -> lastSeen(m)
            RegroupStatus.PAUSED -> paused(m)
            RegroupStatus.CANT_REACH -> speech.texts.cantGetHere(name = m.name, on = on(m))
        }
    }

    private fun status(f: FriendFix, now: Double, conditions: RoutingConditions): MemberStatus {
        val t = tracks.getOrPut(f.id) {
            Track(f.position, f.updatedAt, null)
        }
        // Sharing turned off: the server gives no place, so nothing about where they are, no way here and no ETA.
        if (f.sharingPaused) return MemberStatus(f.id, f.name, RegroupStatus.PAUSED, null, now - f.updatedAt, null, null, false,
            f.position, null, f.battery, false)
        if (f.position.distanceTo(t.anchor) > moveRadius) { t.anchor = f.position; t.anchorTime = f.updatedAt }

        val way = map.nearestWay(f.position, 40.0)
        val onLift = way?.type == WayType.LIFT
        val whereShort = way?.let { speech.nickname(it) ?: speech.shortName(it) }
        val whereSpoken = way?.let { speech.name(it) }
        val here = f.position.distanceTo(meetingPoint) < hereRadius

        // Their way here: the first route is "the way they should come"; leaving it is a wrong turn.
        var route: Route? = null
        if (!here && meetingNode != null) {
            // Someone already on a slope above their level still gets down it: if their own level finds
            // no way, predict with the difficulty limit lifted rather than calling them stuck.
            route = router.route(f.position, meetingNode, f.profile, conditions)
                ?: router.route(f.position, meetingNode, f.profile.copy(maxDifficulty = PisteDifficulty.entries.last()), conditions)
            val p = t.progress
            if (p == null) {
                if (route != null) t.progress = RouteProgress(route)
            } else if (!t.offCourse && p.update(f.position) == RouteProgress.State.OFF_ROUTE) {
                t.offCourse = true
            }
        }
        val eta = route?.duration

        val silent = now - f.updatedAt
        val still = f.updatedAt - t.anchorTime
        val status = when {
            here -> RegroupStatus.HERE
            silent > lastSeenAfter -> RegroupStatus.LAST_SEEN
            route == null -> RegroupStatus.CANT_REACH
            still > stoppedAfter && !onLift -> RegroupStatus.STOPPED
            t.offCourse -> RegroupStatus.OFF_COURSE
            else -> RegroupStatus.COMING
        }
        val idle = when (status) {
            RegroupStatus.LAST_SEEN -> silent
            RegroupStatus.STOPPED -> still + max(0.0, silent)
            else -> 0.0
        }
        val concern = when (status) {
            RegroupStatus.STOPPED -> idle >= concernAfter && !nearPlaceToStop(f.position)
            RegroupStatus.LAST_SEEN -> silent >= lastSeenConcernAfter
            RegroupStatus.CANT_REACH -> true
            else -> false
        }
        return MemberStatus(f.id, f.name, status, if (here) null else eta, idle, whereShort, whereSpoken, concern, f.position, route, f.battery, way?.isLift == true)
    }

    /** A stop next to a restaurant or hut is probably a break, not a problem. */
    private fun nearPlaceToStop(p: Coordinate) = map.pointsOfInterest.any { it.coordinate.distanceTo(p) < 60 }

    private fun alternative(friends: List<FriendFix>, current: Double?, conditions: RoutingConditions): MeetUpPlan? {
        val me = Participant("me", "me", meetingPoint, SkierProfile.ADVANCED, startedAt)
        val group = listOf(me) + friends.filter { !it.sharingPaused }.map { Participant(it.id, it.name, it.position, it.profile, it.updatedAt) }
        val best = MeetUpPlanner(router, conditions).recommend(group, limit = 1).firstOrNull() ?: return null
        if (best.unreachable.isNotEmpty()) return null
        if (best.meetingNode == meetingNode) return null
        return best.takeIf { current == null || best.latestArrival < current - alternativeSaves }
    }

    private fun newsFor(m: MemberStatus, before: RegroupStatus?): String? = when (m.status) {
        RegroupStatus.HERE -> if (before != null) speech.texts.itIsHere(m.name) else null
        RegroupStatus.COMING -> when (before) {
            RegroupStatus.STOPPED, RegroupStatus.LAST_SEEN, RegroupStatus.PAUSED ->
                speech.texts.itIsMovingAgainAway(name = m.name, m = min(m.eta))
            else -> null
        }
        RegroupStatus.OFF_COURSE -> speech.texts.tookADifferentWayAnd(name = m.name, m = min(m.eta))
        RegroupStatus.STOPPED -> if (m.concern) speech.texts.hasntMovedFor(name = m.name, m = min(m.idleFor), on = on(m)) else null
        RegroupStatus.LAST_SEEN -> if (m.concern) lastSeen(m) else null
        RegroupStatus.PAUSED -> paused(m)
        RegroupStatus.CANT_REACH -> speech.texts.cantGetHereWithThe(name = m.name, on = on(m))
    }

    private fun speak(members: List<MemberStatus>, allTogether: Double?, minimum: Boolean, everyoneHere: Boolean): String {
        if (members.isEmpty()) return speech.texts.nobodyIsSharingTheirLocation
        if (everyoneHere) return speech.texts.everyonesHere
        val parts = mutableListOf<String>()
        val here = members.filter { it.status == RegroupStatus.HERE }.map { it.name }
        if (here.isNotEmpty()) parts += speech.names(here).let { who ->
            if (here.size == 1) speech.texts.itIsHere(who) else speech.texts.areHere(who)
        }
        // Group those coming normally by rounded minutes: "Ana and Mihai are about 2 minutes away."
        members.filter { it.status == RegroupStatus.COMING }
            .groupBy { min(it.eta) }
            .forEach { (mins, ms) ->
                val who = speech.names(ms.map { it.name })
                parts += if (ms.size == 1) speech.texts.itIsAboutAway(who = who, mins = mins)
                    else speech.texts.areAboutAway(who = who, mins = mins)
            }
        for (m in members) {
            when (m.status) {
                RegroupStatus.OFF_COURSE -> parts += speech.texts.tookADifferentWayAway(name = m.name, m = min(m.eta))
                RegroupStatus.STOPPED -> parts += speech.texts.stoppedAgo(name = m.name, m = min(m.idleFor), on = on(m))
                RegroupStatus.LAST_SEEN -> parts += lastSeen(m)
                RegroupStatus.PAUSED -> parts += paused(m)
                RegroupStatus.CANT_REACH -> parts += speech.texts.cantGetHere(name = m.name, on = on(m))
                else -> {}
            }
        }
        if (allTogether != null && allTogether > 0) {
            parts += if (minimum) speech.texts.youllAllBeTogetherIn(min(allTogether))
                else speech.texts.youllAllBeTogetherInAbout(min(allTogether))
        }
        return parts.joinToString(" ")
    }

    /** "Dan was last seen 11 minutes ago on red 53, Lupului. Battery was at 6%." */
    private fun lastSeen(m: MemberStatus): String {
        val where = m.whereSpoken
        val battery = m.battery?.takeIf { it <= 15 }?.let { speech.texts.batteryWasAt(it) } ?: ""
        val seen = if (where != null) speech.texts.wasLastSeenAgoOn(name = m.name, m = min(m.idleFor), value = where)
            else speech.texts.wasLastSeenAgo(name = m.name, m = min(m.idleFor))
        return seen + battery
    }

    private fun paused(m: MemberStatus) =
        speech.texts.pausedLocationSharing(m.name)

    private fun min(seconds: Double?) = speech.minutes(seconds)

    private fun on(m: MemberStatus) = m.whereSpoken?.let { if (m.onLift) speech.texts.onLiftPart(it) else speech.texts.onPart(it) } ?: ""

    companion object {
        fun minutes(seconds: Double?): String {
            val m = max(1, ((seconds ?: 0.0) / 60).roundToInt())
            return if (m == 1) "1 minute" else "$m minutes"
        }

        fun names(list: List<String>): String = when (list.size) {
            0 -> ""
            1 -> list[0]
            else -> list.dropLast(1).joinToString(", ") + " and " + list.last()
        }
    }
}
