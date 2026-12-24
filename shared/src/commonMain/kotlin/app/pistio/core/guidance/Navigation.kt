package app.pistio.core.guidance

import app.pistio.core.Coordinate
import app.pistio.core.TrackPoint
import app.pistio.core.activity.ActivityKind
import app.pistio.core.community.MapFixes
import app.pistio.core.group.FriendFix
import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay
import app.pistio.core.map.ResortMap
import app.pistio.core.map.Village
import app.pistio.core.routing.EndOption
import app.pistio.core.routing.Itinerary
import app.pistio.core.routing.Nearby
import app.pistio.core.routing.NearbyOption
import app.pistio.core.routing.Need
import app.pistio.core.routing.RerouteGate
import app.pistio.core.routing.Route
import app.pistio.core.routing.RouteAdvice
import app.pistio.core.routing.RouteOffers
import app.pistio.core.routing.RouteProgress
import app.pistio.core.routing.RouteTrack
import app.pistio.core.routing.RouteTracker
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import app.pistio.core.routing.SlopeChoice
import app.pistio.core.routing.WayEnd
import app.pistio.core.routing.WayEnds
import app.pistio.core.voice.VoiceAnswers
import app.pistio.core.voice.VoiceCommand
import app.pistio.core.voice.VoiceCommands
import app.pistio.core.voice.VoiceIntent
import app.pistio.core.voice.VoiceWishes
import kotlin.math.round

/** The way being shown or followed, for the screens, the watch and the friends following along. */
data class ActiveRoute(
    val route: Route,
    val title: String,
    val state: RouteProgress.State = RouteProgress.State.ON_ROUTE,
    val next: Maneuver? = null,
    val distanceToNext: Double? = null,
    val remainingSeconds: Double = route.duration,
    /** Away from the ski area: the way from its middle; directions start in [previewArea]. */
    val previewArea: String? = null,
    /** Picked on screen: shown as an itinerary until the skier taps Go. */
    val awaitingStart: Boolean = false,
    /** A clearly faster way (busy lift, you took another turn): offered with a banner, never switched to by itself. */
    val faster: Route? = null,
    val fasterLine: String? = null,
    /** While guiding: the route from where the skier is (passed steps dropped, the line starting here). */
    val remaining: Route? = null,
    /** Just replanned after a wrong turn: "Rerouting…" shows for a few seconds. */
    val rerouting: Boolean = false,
    /** The step of [route] being skied or ridden; -1 until the first fix. */
    val onStep: Int = -1,
) {
    /** What to draw and list: what's left of the way while guiding, else all of it. */
    val shown: Route get() = remaining ?: route
}

/** The last thing said, numbered so a watch can tap the wrist once per announcement. */
data class Spoken(val spokenNumber: Long, val announcement: Announcement)

/** "There's no route there that avoids green slopes. Go there anyway?", waiting for a yes or no on screen or by voice. */
class GoAnyway(val question: String, internal val go: (announce: Boolean) -> Unit)

/** The Toilets / Food list on the map. [away]: times measured from the middle of the ski area, the skier isn't there. */
data class NearbyList(val need: Need, val options: List<NearbyOption>, val away: Boolean, val area: String, val summary: String)

/** What [Navigation] asks of the phone. */
interface NavigationPhone {
    /** Epoch seconds. */
    val now: Double
    /** Finds ways on the open area's map; null while none is open. */
    val openRouter: Router?
    /** What the open area is called, when that's better than the map's own name. */
    val openAreaName: String?
    /** The latest position, if any. */
    val lastPosition: Coordinate?
    val doing: ActivityKind
    /** Language and nicknames, read fresh each time so a settings change applies at once. */
    val sayingIn: Speech
    /** How this skier skis: the settings with the pace learned from recorded days. */
    val skier: SkierProfile
    /** "intermediate"; for the logs. */
    val skierLevel: String
    val routingNow: RoutingConditions
    /** Friends whose position this phone has, for "where's Ana?". */
    val friendFixes: List<FriendFix>
    val recordingDay: Boolean

    fun guidanceOn(): Boolean
    fun setGuidance(on: Boolean)
    /** "Avoid black slopes": keys "green", "blue", "red", "black". */
    fun setColours(changes: Map<String, SlopeChoice>)
    fun setRecording(on: Boolean)
    /** "Where is everyone?" */
    fun groupStatus(): String
    /** Saves a nickname ("call this lift N1") and returns the reply. */
    fun teach(command: VoiceCommand): String
    /** What to go round today, to hand back to [Navigation] after a restart. */
    fun keepAvoided(text: String)

    fun say(text: String, then: (() -> Unit)?)
    fun hush()
    /** Opens the microphone; what's heard comes back to [Navigation.handleVoice]. */
    fun listenNow()
    /** Guidance started or ended: precise positions, the headset button. */
    fun guiding(on: Boolean)
    /** Runs [action] on the main thread in [seconds]. */
    fun later(seconds: Double, action: () -> Unit)
    fun log(category: String, event: String, data: Map<String, Any?>, level: String)
    /** Something the screens or the watch show changed. */
    fun changed()
}

/**
 * Follows the active route and talks, Waze-style: quiet until a junction or lift is close, plus answers to voice
 * requests from the phone, a headset button or the watch. The same on both phones; [phone] does the speaking,
 * listening and storing. Main thread only.
 */
class Navigation(private val phone: NavigationPhone, avoidedToday: String?) {
    var active: ActiveRoute? = null
        private set
    var spoken: Spoken? = null
        private set
    /** Answer to a tap (Toilets, Food, Wait for group), shown in the bubble for a few seconds. */
    var tapReply: String? = null
        private set
    /** The last answer of any kind, voice included. */
    var lastReply: String? = null
        private set
    var anyway: GoAnyway? = null
        private set
    var nearbyList: NearbyList? = null
        private set

    /** "Avoid the Fortini chair", "the easiest way down": what was asked by voice, on top of the settings. */
    private val wishes = VoiceWishes(avoidedToday) { phone.keepAvoided(it) }
    private var progress: RouteTracker? = null
    private var guide: VoiceGuide? = null
    private val offers = RouteOffers()
    /** Holds back replans that give the same way, and "New route" said twice. */
    private val rerouteGate = RerouteGate()

    /** Away from the ski area: where to start guiding once the skier gets there. [allowed]: the colours on the way are fine. */
    private class Pending(val to: Coordinate, val name: String, val allowed: Boolean)
    private var pending: Pending? = null
    /** A slope or lift named by voice without its end: the next answer ("top", "jos") picks it. */
    private var askedEnd: MapWay? = null
    /** When guidance started and what it promised, to log the real arrival against it. */
    private var guidedSince: Pair<Double, Double>? = null
    private var replanNext = false
    private var lastShownAlong = -1.0
    private var lastReroute = Double.NEGATIVE_INFINITY

    private val map: ResortMap? get() = phone.openRouter?.map

    fun profile(): SkierProfile = wishes.profile(phone.skier)
    fun conditions(): RoutingConditions = wishes.conditions(phone.routingNow)

    private fun show(a: ActiveRoute?) {
        active = a
        phone.changed()
    }

    private fun log(category: String, event: String, vararg data: Pair<String, Any?>, level: String = "info") =
        phone.log(category, event, mapOf(*data), level)

    // Where the skier is

    private fun inArea(c: Coordinate?): Boolean = c != null && map?.boundingBox?.contains(c) == true

    /** The lift being ridden, when the live state says LIFT and the position is on a lift's line: routes start at its top. */
    fun ridingLift(at: Coordinate?): MapWay? = at?.let { phone.openRouter?.liftBeingRidden(it, phone.doing) }

    /** The lift or slope I'm on: what "this lift" means. */
    fun currentWay(): MapWay? = phone.lastPosition?.let { map?.nearestWay(it, 40.0) }

    /** "Samnaun" is any of its parts: the one that's the fastest to get to from here, with its name ("Samnaun Laret"). */
    private fun nearestPart(village: Village): Pair<Coordinate, String>? {
        val router = phone.openRouter ?: return null
        val me = phone.lastPosition?.takeIf { inArea(it) } ?: return null
        val part = router.nearestPart(me, ridingLift(me), village, profile(), conditions())
        return part.at to village.nameOf(part)
    }

    // "Go there anyway?"

    private fun ask(question: String, go: (Boolean) -> Unit) {
        pending = null
        anyway = GoAnyway(question, go)
        phone.changed()
    }

    fun answerAnyway(yes: Boolean, announce: Boolean) {
        val asked = anyway ?: return
        anyway = null
        phone.changed()
        log("routing", "anyway", "yes" to yes)
        if (yes) asked.go(announce)
        // Asked on arrival: the preview isn't going to start.
        else if (active?.previewArea != null) stop()
    }

    // Going somewhere

    /**
     * Routes from the current position, or previews from the middle of the ski area when the skier isn't there yet
     * (guidance then starts on arrival). Always answers on screen: a route, or why there isn't one. [overview] shows the
     * itinerary until [begin]. A way over colours the skier said no to is asked about first ([allowed] then says yes,
     * and [then] follows): false until then.
     */
    fun navigateTo(destination: Coordinate, name: String, announce: Boolean, overview: Boolean, allowed: Boolean, then: () -> Unit): Boolean {
        anyway = null
        wishes.limit = null
        val s = phone.sayingIn
        fun askFirst(route: Route): Boolean {
            val question = (if (allowed) null else RouteAdvice.askAnyway(route, s)) ?: return false
            ask(question) { aloud -> if (navigateTo(destination, name, aloud, overview, true, {})) then() }
            return true
        }
        val router = phone.openRouter ?: run { reply(s.texts.thatWorksOnceYoureAt); return false }
        val map = router.map
        val node = map.nearestNode(destination) ?: run { reply(s.texts.iCantFindOnThe(name)); return false }
        val me = phone.lastPosition
        if (me != null && inArea(me)) {
            val began = phone.now
            val riding = ridingLift(me)
            val route = router.directions(me, riding, node, profile(), conditions()) ?: run {
                log("routing", "no_route", "to" to name, "toNode" to node, "from" to me, "profile" to profileTag(), level = "warn")
                reply(s.texts.iCantFindAWay(name))
                return false
            }
            log("routing", "route", "to" to name, "toNode" to node, "from" to me, "eta" to route.duration, "distance" to route.distance,
                "steps" to route.steps.joinToString(",") { it.wayId },
                "waits" to route.steps.filter { it.wait > 0 }.joinToString(",") { "${it.wayId}:${it.wait.toInt()}${if (it.liveWait) "L" else ""}" },
                "liftsClosed" to route.liftsClosed, "liftsOpenAt" to route.liftsOpenAt, "liftsClosedAssumed" to route.liftsClosedAssumed,
                "riding" to riding?.id, "avoided" to route.avoidedSlopes.joinToString(","), "profile" to profileTag(),
                "ms" to ((phone.now - began) * 1000).toInt())
            if (askFirst(route)) return false
            pending = null
            rerouteGate.reset()
            if (overview) {
                stop()
                show(ActiveRoute(route, name, awaitingStart = true))
            } else follow(route, name, announce && !route.liftsClosed)
            (RouteAdvice.closedReply(route, name, s) ?: RouteAdvice.avoidedLine(route, s))?.let { reply(it) }
            return true
        }
        val route = router.routeFromBase(node, profile(), conditions()) ?: run { reply(s.texts.iCantFindAWayTo(name)); return false }
        if (askFirst(route)) return false
        val area = phone.openAreaName ?: map.name
        stop()
        pending = Pending(destination, name, allowed)
        show(ActiveRoute(route, name, previewArea = area))
        reply(s.texts.directionsToStartOnceYoure(name = name, name2 = area))
        return true
    }

    /** To the [end] the skier picked: a slope's top or bottom, a lift's bottom station or (riding it) its top. */
    fun navigateToEnd(way: MapWay, end: WayEnd, overview: Boolean): Boolean {
        log("routing", "way_end_chosen", "way" to way.id, "end" to end.name)
        return navigateTo(WayEnds.coordinate(way, end), WayEnds.name(way, end, phone.sayingIn), true, overview, false, {})
    }

    /** Top and bottom with their times from here, for the "Top or bottom?" buttons. */
    fun endOptions(way: MapWay): List<EndOption> {
        val router = phone.openRouter ?: return emptyList()
        return WayEnds.options(way, router.map, router, phone.lastPosition?.takeIf { inArea(it) }, profile(), conditions(), phone.sayingIn)
    }

    /** "Go" on the itinerary: guidance starts. */
    fun begin() {
        val a = active ?: return
        if (a.awaitingStart) follow(a.route, a.title, announce = !a.route.liftsClosed)
    }

    fun follow(route: Route?, title: String, announce: Boolean) {
        if (route == null) { stop(); return }
        if (guidedSince == null) guidedSince = phone.now to route.duration
        log("guidance", "follow", "to" to title, "eta" to route.duration, "steps" to route.steps.size)
        val map = map
        pending = null
        progress = RouteTracker.create(route, map)
        lastShownAlong = -1.0
        val g = map?.let { VoiceGuide.create(route, it, title, phone.sayingIn) }
        guide = g
        show(ActiveRoute(route, title, next = g?.next, distanceToNext = g?.distanceToNext, remaining = route))
        phone.guiding(true)
        if (announce) g?.start()?.let { guidance(it) }
    }

    fun stop() {
        val a = active
        if (a != null && progress != null) log("guidance", "stopped", "to" to a.title, "remaining" to a.remainingSeconds,
            "elapsed" to guidedSince?.let { phone.now - it.first })
        clear()
        phone.hush()
    }

    private fun clear() {
        guidedSince = null
        wishes.limit = null
        rerouteGate.reset()
        pending = null
        progress = null
        guide = null
        show(null)
        phone.guiding(false)
    }

    // The map changes

    /** Something I took off the map is about to come back: the way there is planned again once it has. */
    fun replanOnNextMap() { replanNext = active != null }

    /** The map changed under the route ("not here", off my map): if the way goes over what's gone, plan another. */
    fun mapChanged() {
        val a = active ?: return
        val router = phone.openRouter ?: return
        val again = replanNext
        replanNext = false
        if (a.state == RouteProgress.State.ARRIVED) return
        if (a.faster?.let { MapFixes.breaks(it, router.map) } == true) show(a.copy(faster = null, fasterLine = null))
        if (!again && !MapFixes.breaks(a.shown, router.map)) return
        val node = a.route.geometry.lastOrNull()?.let { router.map.nearestNode(it) } ?: return
        val me = phone.lastPosition
        val r = if (a.previewArea == null && me != null && inArea(me)) router.directions(me, ridingLift(me), node, profile(), conditions())
            else router.routeFromBase(node, profile(), conditions())
        log("routing", "map_changed", "rerouted" to (r != null), "undo" to again, "eta" to r?.duration)
        when {
            r == null -> { stop(); reply(phone.sayingIn.texts.iCantFindAWay(a.title)) }
            a.awaitingStart || a.previewArea != null -> show(a.copy(route = r, remainingSeconds = r.duration, faster = null, fasterLine = null))
            else -> { rerouteGate.reset(); follow(r, a.title, announce = false) }
        }
    }

    // Under way

    fun onFix(point: TrackPoint) {
        val here = point.coordinate
        val p = pending
        if (p != null && progress == null && inArea(here)) {
            // Once: with no way from here the reason has been said, and isn't said again with every fix.
            pending = null
            if (!navigateTo(p.to, p.name, true, false, p.allowed, {}) && anyway == null) clear()
            return
        }
        val current = active ?: return
        val tracker = progress ?: return
        val g = guide
        g?.update(here, point.speed)?.let { guidance(it) }
        val t = tracker.update(point, ridingLift(here)?.id)
        if (t.state == RouteProgress.State.ARRIVED) return arrived(point, current, t)
        if (t.needsReroute && reroute(here, current, t)) return // replanned, or no way from here
        // The line and the list follow the skier, redrawn every few metres rather than every fix.
        val moved = t.along - lastShownAlong >= 15 || t.stepIndex != current.onStep
        if (moved) lastShownAlong = t.along
        val updated = current.copy(
            state = RouteProgress.State.ON_ROUTE, next = g?.next, distanceToNext = g?.distanceToNext, remainingSeconds = t.remainingSeconds,
            remaining = if (moved) t.remaining else current.remaining, onStep = t.stepIndex,
            rerouting = current.rerouting && phone.now - lastReroute < REROUTING_SHOWN)
        show(updated)
        checkForFasterRoute(here, updated)
    }

    private fun arrived(point: TrackPoint, current: ActiveRoute, t: RouteTrack) {
        // The number that tunes the ETAs: what we promised vs how long it really took.
        guidedSince?.let { (since, eta) ->
            val actual = point.time - since
            log("guidance", "arrived", "to" to current.title, "eta" to eta, "actual" to actual,
                "ratio" to if (eta > 0) actual / eta else null, "profile" to profileTag())
        }
        guidedSince = null
        progress = null
        show(current.copy(state = RouteProgress.State.ARRIVED, next = null, distanceToNext = null, remainingSeconds = 0.0,
            remaining = t.remaining, rerouting = false, faster = null, fasterLine = null))
        phone.guiding(false)
    }

    /**
     * Off the route for long enough, or boarding a lift that isn't on it: plan again from here (from that lift's top
     * when boarding one). "Rerouting…" shows briefly; "New route." is said once per route and at most once a minute
     * ([RerouteGate]). A replan that gives the same way back changes nothing and holds further replans for 2 min.
     * Returns false when nothing changed (held back, or the same way): carry on as on the route.
     */
    private fun reroute(here: Coordinate, current: ActiveRoute, t: RouteTrack): Boolean {
        val router = phone.openRouter ?: return false
        val now = phone.now
        if (!rerouteGate.mayRequest(now, here, boarding = t.liftId != null)) return false
        val r = router.route(here, t.liftId?.let { router.map.ways[it] }, current.route.destinationNode, profile(), conditions())
        fun logIt(rerouted: Boolean, same: Boolean) = log("routing", "off_route", "at" to here, "reason" to t.reason, "lift" to t.liftId,
            "off" to t.offBy, "rerouted" to rerouted, "same" to same, "eta" to r?.duration)
        if (r == null) {
            logIt(rerouted = false, same = false)
            show(current.copy(state = RouteProgress.State.OFF_ROUTE))
            return true
        }
        if (!rerouteGate.accept(now, here, t.remaining, r)) {
            logIt(rerouted = false, same = true)
            progress?.resetOffRoute()
            return false
        }
        logIt(rerouted = true, same = false)
        lastReroute = now
        if (rerouteGate.shouldSpeak(now, r)) guidance(VoiceGuide.rerouteIn(phone.sayingIn))
        follow(r, current.title, announce = false)
        show(active?.copy(rerouting = true))
        phone.later(REROUTING_SHOWN) {
            val a = active
            if (a != null && a.rerouting && phone.now - lastReroute >= REROUTING_SHOWN - 0.5) show(a.copy(rerouting = false))
        }
        return true
    }

    /** Once a minute while guiding: is another way now clearly faster, or needed because a slope ahead was closed? */
    private fun checkForFasterRoute(here: Coordinate, current: ActiveRoute) {
        val now = phone.now
        if (!offers.due(now)) return
        val router = phone.openRouter ?: return
        val conditions = conditions()
        val closed = conditions.closedForNow
        if (!offers.wanted(now, current.route, current.remaining, current.faster, closed)) return
        val alt = router.route(here, ridingLift(here), current.route.destinationNode, profile(), conditions) ?: return
        val offer = offers.offer(now, current.remainingSeconds, current.route, current.remaining, alt, closed, phone.sayingIn) ?: return
        show(current.copy(faster = alt, fasterLine = offer.line))
        log("routing", "faster_offered", "reason" to offer.reason, "saved" to offer.saved, "remaining" to current.remainingSeconds,
            "alt" to alt.duration, "via" to RouteAdvice.via(current.route, alt))
    }

    /** "Take it" on the faster-route banner. */
    fun takeFaster() {
        val a = active ?: return
        val f = a.faster ?: return
        log("routing", "faster_taken", "saved" to a.remainingSeconds - f.duration, "via" to a.fasterLine)
        follow(f, a.title, announce = false)
    }

    fun dismissFaster() {
        log("routing", "faster_dismissed", "line" to active?.fasterLine)
        show(active?.copy(faster = null, fasterLine = null))
        offers.dismissed(phone.now)
    }

    /** What's left of the itinerary, current line first, for the watch: passed lines are gone. */
    fun upcoming(limit: Int): List<String> {
        val a = active
        if (a == null || a.awaitingStart || a.state == RouteProgress.State.ARRIVED) return emptyList()
        return Itinerary.legs(a.shown, map?.ways ?: return emptyList(), phone.sayingIn).take(limit).map { it.title }
    }

    /** What the router assumed about this skier, for the logs. */
    private fun profileTag(): String {
        fun two(d: Double) = (round(d * 100) / 100).toString()
        val p = profile()
        return "${phone.skierLevel} cruise=${two(p.cruisingSpeed)} pace=${p.pace.entries.joinToString(",") { "${it.key}:${two(it.value)}" }} " +
            "walk=${two(p.walkPace)} lifts=${p.liftDeadTime.entries.joinToString(",") { "${it.key}:${it.value.toInt()}" }}"
    }

    // Speaking

    /** Guidance respects the mute setting; direct answers to the skier don't. */
    private fun guidance(a: Announcement) {
        publish(a)
        if (phone.guidanceOn()) phone.say(a.text, null)
    }

    /** Something worth saying that isn't turn guidance (group news). [important] speaks even when muted. */
    fun announce(text: String, important: Boolean) {
        publish(Announcement(text, Announcement.Kind.INFO))
        if (important || phone.guidanceOn()) phone.say(text, null)
    }

    /** Answer to a tap: said, and shown in the bubble for a few seconds. */
    fun reply(text: String) {
        tapReply = text
        answer(text)
        phone.later(REPLY_SHOWN) {
            if (tapReply == text) tapReply = null
            if (lastReply == text) lastReply = null
            phone.changed()
        }
    }

    fun answer(text: String) = answer(text, null)

    private fun answer(text: String, then: (() -> Unit)?) {
        lastReply = text
        publish(Announcement(text, Announcement.Kind.INFO))
        phone.say(text, then)
    }

    private fun publish(a: Announcement) {
        spoken = Spoken((spoken?.spokenNumber ?: 0) + 1, a)
        phone.changed()
    }

    // Voice requests

    /**
     * Handles recognised text, from the phone, Siri, the headset or the watch. Returns the reply, which is also spoken
     * unless [aloud] is false (Siri reads it out itself).
     */
    fun handleVoice(text: String, aloud: Boolean): String {
        val s = phone.sayingIn
        // The answer to "Go there anyway?"
        if (anyway != null) VoiceCommands.answerYesNo(text)?.let { yes ->
            answerAnyway(yes, announce = false)
            return finish(if (yes) guide?.start()?.text ?: tapReply ?: "OK." else "OK.", aloud, listen = false)
        }
        // The answer to "Top or bottom?"
        val asked = askedEnd
        askedEnd = null
        val cmd = asked?.let { VoiceCommands.answerEnd(text, it, s) } ?: VoiceCommands.parse(text, map, s, phone.friendFixes.map { it.name })
        log("voice", "command", "text" to text, "intent" to cmd.intent.name, "way" to cmd.way?.id, "askEnd" to cmd.askEnd, "dest" to cmd.destinationName)
        // "Lunch, but no blacks": the colours count from this very route on.
        val colours = if (cmd.intent == VoiceIntent.SET_ROUTE_PREFS) "" else VoiceCommands.coloursReply(cmd, s)
        if (colours.isNotEmpty()) phone.setColours(cmd.slopeChoices)
        val answered = answerTo(cmd, s)
        val question = anyway?.question == answered
        // "Top or bottom?" and "Go there anyway?" wait for the answer right away.
        return finish(if (question) answered else colours + answered, aloud, listen = question || askedEnd != null)
    }

    private fun finish(reply: String, aloud: Boolean, listen: Boolean): String {
        if (aloud) answer(reply, if (listen) ({ phone.listenNow() }) else null)
        else { lastReply = reply; phone.changed() }
        return reply
    }

    private fun answerTo(cmd: VoiceCommand, s: Speech): String {
        val notFollowing = s.texts.youreNotFollowingARoute
        return when (cmd.intent) {
            VoiceIntent.NAVIGATE -> {
                val (dest, named) = cmd.village?.let { nearestPart(it) } ?: (cmd.destination to cmd.destinationName)
                val name = named ?: s.texts.yourDestination
                when {
                    cmd.askEnd && cmd.way != null -> { askedEnd = cmd.way; cmd.reply }
                    dest == null -> cmd.reply
                    phone.lastPosition == null -> s.texts.iDontKnowWhereYou
                    navigateTo(dest, name, false, false, false, {}) -> guide?.start()?.text ?: cmd.reply
                    else -> anyway?.question ?: s.texts.theresNoOpenWayTo(name)
                }
            }
            VoiceIntent.STOP_NAVIGATION -> { if (active != null) stop(); cmd.reply }
            VoiceIntent.START_RECORDING -> { if (!phone.recordingDay) phone.setRecording(true); cmd.reply }
            VoiceIntent.STOP_RECORDING -> if (phone.recordingDay) { phone.setRecording(false); cmd.reply } else s.texts.youreNotRecording
            VoiceIntent.REPEAT -> guide?.repeat()?.text ?: notFollowing
            VoiceIntent.ETA -> guide?.eta()?.text ?: notFollowing
            VoiceIntent.WHERE_AM_I -> whereAmI(s)
            VoiceIntent.GROUP_STATUS -> phone.groupStatus()
            VoiceIntent.TEACH_ALIAS -> phone.teach(cmd)
            VoiceIntent.SET_ROUTE_PREFS -> { phone.setColours(cmd.slopeChoices); cmd.reply + replannedForColours(s) }
            VoiceIntent.MUTE -> { phone.setGuidance(false); cmd.reply }
            VoiceIntent.UNMUTE -> { phone.setGuidance(true); cmd.reply }
            VoiceIntent.FIND_TOILETS, VoiceIntent.FIND_FOOD, VoiceIntent.FIND_DRINK ->
                cmd.need?.let { findNearby(it, cmd.stepFree, list = false) } ?: cmd.reply
            VoiceIntent.SHORTEST_QUEUE -> shortestQueue(s)
            VoiceIntent.LIFT_QUEUE -> (cmd.way ?: currentWay()?.takeIf { it.isLift })?.let { VoiceAnswers.liftQueue(it, profile(), conditions(), s) }
                ?: shortestQueue(s)
            VoiceIntent.IS_OPEN -> if (map == null) s.texts.thatWorksOnceYoureAt
                else cmd.way?.let { VoiceAnswers.isOpen(it, conditions(), s) } ?: VoiceAnswers.liftHours(conditions(), s)
            VoiceIntent.EASY_WAY_DOWN -> atResort(s) { router, me -> easiestWayDown(router, me, s) }
            VoiceIntent.FIND_FRIEND -> atResort(s) { router, me ->
                VoiceAnswers.friend(cmd.person.orEmpty(), phone.friendFixes, router, me, phone.now, conditions(), s)
            }
            VoiceIntent.AVOID_WAY, VoiceIntent.USE_WAY -> goRound(cmd, s)
            VoiceIntent.UNKNOWN -> cmd.reply
        }
    }

    /** Already on the way somewhere: plan it again with the new colours (an itinerary not started yet stays one). */
    private fun replannedForColours(s: Speech): String {
        val a = active ?: return ""
        if (a.previewArea != null || a.state == RouteProgress.State.ARRIVED) return ""
        val to = map?.nodes?.getOrNull(a.route.destinationNode) ?: return ""
        return if (navigateTo(to, a.title, false, a.awaitingStart, true, {})) " " + s.texts.routeUpdated else ""
    }

    /** Answers that need to know where the skier is on this map. */
    private fun atResort(s: Speech, answer: (Router, Coordinate) -> String): String {
        val router = phone.openRouter ?: return s.texts.thatWorksOnceYoureAt
        val me = phone.lastPosition ?: return s.texts.iDontKnowWhereYou
        return if (inArea(me)) answer(router, me) else s.texts.thatWorksOnceYoureAt
    }

    private fun shortestQueue(s: Speech): String =
        atResort(s) { router, me -> VoiceAnswers.shortestQueue(router, me, profile(), conditions(), s) }

    /** "The easiest way down": followed at once, and new routes on the way there stay as easy. */
    private fun easiestWayDown(router: Router, me: Coordinate, s: Speech): String {
        val down = VoiceAnswers.easiestWayDown(router, me, ridingLift(me), profile(), conditions(), s)
        val route = down.route ?: return down.reply
        stop()
        wishes.limit = down.limit
        follow(route, down.name, announce = false)
        return down.reply
    }

    /** "Avoid the Fortini chair" / "stop avoiding it", for today. On the way somewhere, the route is planned again. */
    private fun goRound(cmd: VoiceCommand, s: Speech): String {
        val way = cmd.way ?: currentWay()
        val router = phone.openRouter
        if (router == null || way == null) return s.texts.whichSlopeOrLift
        val now = phone.now
        val avoid = cmd.intent == VoiceIntent.AVOID_WAY
        if (avoid) wishes.avoid(way, router.map, now) else wishes.use(way, router.map, now)
        val said = if (avoid) s.texts.voiceAvoiding(s.name(way)) else s.texts.voiceNotAvoiding(s.name(way))
        val a = active
        if (a == null || progress == null || a.previewArea != null) return said
        val me = phone.lastPosition ?: return said
        val r = router.route(me, ridingLift(me), a.route.destinationNode, profile(), conditions()) ?: return said
        follow(r, a.title, announce = false)
        return said + " " + s.texts.routeUpdated + VoiceAnswers.stillUses(r, wishes.avoided(now), router.map, s)
    }

    private fun whereAmI(s: Speech): String {
        val me = phone.lastPosition ?: return s.texts.iDontHaveAGps
        val map = map ?: return s.texts.thatWorksOnceYoureAt
        return s.texts.youreOn(s.name(map.nearestWay(me, 60.0) ?: return s.texts.youreNotOnAMapped))
    }

    // Toilets and food

    /** "Where are the toilets?" By voice it starts guiding to the best; from a chip ([list]) it opens the list instead. */
    fun findNearby(need: Need, stepFree: Boolean, list: Boolean): String {
        val s = phone.sayingIn
        val router = phone.openRouter ?: return s.texts.thatWorksOnceYoureAt
        // Away from the ski area (or no GPS yet): answer from the middle of the area, without guiding.
        val here = phone.lastPosition
        val inside = inArea(here)
        val me = (if (inside) here else router.map.boundingBox?.center) ?: return s.texts.iDontKnowWhereYou
        val result = Nearby.find(router, me, need, profile(), conditions(), s, stepFree, if (list) 5 else 3)
        val area = phone.openAreaName ?: router.map.name
        val said = when {
            inside -> result.spoken
            result.best == null -> s.texts.nothingLikeThatIsMapped(area)
            else -> s.texts.youreNotInYetFrom(area) + result.spoken
        }
        if (list) {
            nearbyList = NearbyList(need, result.options, !inside, area, said)
            phone.changed()
            return said
        }
        val best = result.best?.takeIf { inside } ?: return said
        val route = router.route(me, ridingLift(me), best.poi.nodeId, profile(), conditions()) ?: return said
        val name = s.poiName(best.poi, router.map)
        RouteAdvice.askAnyway(route, s)?.let { question ->
            ask(question) { aloud -> navigateTo(best.poi.coordinate, name, aloud, false, true, {}) }
            return question
        }
        wishes.limit = null
        follow(route, name, announce = false)
        return said
    }

    fun closeNearby() {
        if (nearbyList == null) return
        nearbyList = null
        phone.changed()
    }

    /** "Take me there" from the list. */
    fun goToNearby(option: NearbyOption) {
        closeNearby()
        navigateTo(option.poi.coordinate, Nearby.title(option, phone.sayingIn), true, true, false, {})
    }

    companion object {
        /** How long "Rerouting…" stays up (s). */
        const val REROUTING_SHOWN = 4.0
        /** How long the answer to a tap stays in the bubble (s). */
        const val REPLY_SHOWN = 10.0
    }
}
