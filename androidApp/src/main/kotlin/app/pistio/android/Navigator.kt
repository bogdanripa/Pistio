package app.pistio.android

import android.os.Handler
import android.os.Looper
import app.pistio.android.data.LocationTracker
import app.pistio.android.data.Settings
import app.pistio.android.voice.HeadsetButton
import app.pistio.android.voice.VoiceInput
import app.pistio.android.voice.VoiceOutput
import app.pistio.core.Coordinate
import app.pistio.core.TrackPoint
import app.pistio.core.guidance.Announcement
import app.pistio.core.guidance.Maneuver
import app.pistio.core.guidance.VoiceGuide
import app.pistio.core.map.MapWay
import app.pistio.core.map.ResortMap
import app.pistio.core.routing.Route
import app.pistio.core.routing.RouteProgress
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.i18n.Speech
import app.pistio.core.voice.VoiceCommand
import app.pistio.core.voice.VoiceCommands
import app.pistio.core.voice.VoiceIntent
import app.pistio.core.voice.VoiceAnswers
import app.pistio.core.voice.VoiceWishes
import app.pistio.core.group.FriendFix
import app.pistio.core.routing.Nearby
import app.pistio.core.routing.Need
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
) {
    /** What to draw and list: what's left of the way while guiding, else all of it. */
    val shown: Route get() = remaining ?: route
}

/** The last thing said, numbered so a watch can tap the wrist once per announcement. */
data class Spoken(val id: Long, val announcement: Announcement)

/**
 * Follows the active route and talks: Waze-style guidance (quiet until a junction or lift is close),
 * plus answers to voice requests from the phone, a headset button or the watch. Lives in the app
 * container, not a screen, so it keeps working with the phone in a pocket.
 */
class Navigator(
    private val tracker: LocationTracker,
    private val settings: Settings,
    private val speaker: VoiceOutput,
    val voiceInput: VoiceInput,
    private val mapState: StateFlow<Pair<ResortMap, Router>?>,
    private val conditionsNow: () -> RoutingConditions,
    /** Language and nicknames, read fresh each time so a settings change applies at once. */
    private val speech: () -> Speech,
) {
    /** "Avoid the Fortini chair", "the easiest way down": what was asked by voice, on top of the settings. */
    private val wishes = VoiceWishes(settings.avoidedToday) { settings.avoidedToday = it }
    private fun conditions(): RoutingConditions = wishes.conditions(conditionsNow())
    /** Friends whose position this phone has, for "where's Ana?". */
    var friendFixes: () -> List<FriendFix> = { emptyList() }

    private val _active = MutableStateFlow<ActiveRoute?>(null)
    val active: StateFlow<ActiveRoute?> = _active.asStateFlow()
    private val _spoken = MutableStateFlow<Spoken?>(null)
    val spoken: StateFlow<Spoken?> = _spoken.asStateFlow()
    private val _reply = MutableStateFlow<String?>(null)
    /** Answer to a tap (Toilets, Food, Wait for group), shown in the bubble for a few seconds. */
    val reply: StateFlow<String?> = _reply.asStateFlow()

    fun reply(text: String) {
        answer(text)
        _reply.value = text
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (_reply.value == text) _reply.value = null }, 10_000)
    }

    private var progress: app.pistio.core.routing.RouteTracker? = null
    private var guide: VoiceGuide? = null
    private var counter = 0L
    private val main = Handler(Looper.getMainLooper())
    private var headset: HeadsetButton? = null

    init {
        tracker.listeners += { onFix(it) }
    }

    fun attachHeadset(button: HeadsetButton) { headset = button }

    /** The lift being ridden, when the live state says LIFT and the position is on a lift's line: routes start at its top. */
    fun ridingLift(at: Coordinate? = tracker.state.value.lastPoint?.coordinate): MapWay? {
        val router = mapState.value?.second ?: return null
        return at?.let { router.liftBeingRidden(it, tracker.state.value.mode.activity) }
    }

    /** Routes from the current position to [destination]. Returns false if there's no position or no way there. */
    /** Away from the ski area: where to start guiding once the skier gets there. */
    private var pending: Pair<Coordinate, String>? = null

    /** "Samnaun" is any of its parts: the one that's the fastest to get to from here, with its name ("Samnaun Laret"). */
    private fun nearestPart(village: app.pistio.core.map.Village): Pair<Coordinate, String>? {
        val router = mapState.value?.second ?: return null
        val me = tracker.state.value.lastPoint?.coordinate?.takeIf { inArea(it) } ?: return null
        val part = router.nearestPart(me, ridingLift(me), village, profile(), conditions())
        return part.at to village.nameOf(part)
    }

    private fun inArea(c: Coordinate?): Boolean = c != null && mapState.value?.first?.boundingBox?.contains(c) == true

    /** "There's no route there that avoids green slopes. Go there anyway?", waiting for a yes or no on screen or by voice. */
    class Anyway(val question: String, internal val go: (announce: Boolean) -> Unit)
    private val _anyway = MutableStateFlow<Anyway?>(null)
    val anyway: StateFlow<Anyway?> = _anyway.asStateFlow()
    /** The skier said yes to [pending]'s colours: not asked again on arrival. */
    private var pendingAnyway = false

    fun answerAnyway(yes: Boolean, announce: Boolean = true) {
        val asked = _anyway.value ?: return
        _anyway.value = null
        Diag.log("routing", "anyway", mapOf("yes" to yes))
        if (yes) asked.go(announce)
        // Asked on arrival: the preview isn't going to start.
        else if (_active.value?.previewArea != null) stop()
    }

    private fun ask(question: String, go: (Boolean) -> Unit) {
        pending = null
        _anyway.value = Anyway(question, go)
    }

    /**
     * Routes from the current position, or previews from the middle of the ski area when the skier isn't there
     * yet (guidance then starts on arrival). Always answers on screen: a route, or why there isn't one.
     * A way over colours the skier said no to is asked about first ([anyway] then says yes, and [then] follows): false until then.
     */
    fun navigateTo(destination: Coordinate, name: String, announce: Boolean = true, overview: Boolean = false, anyway: Boolean = false, then: () -> Unit = {}): Boolean {
        _anyway.value = null
        wishes.limit = null
        val s = speech()
        fun askFirst(route: Route): Boolean {
            val question = (if (anyway) null else app.pistio.core.routing.RouteAdvice.askAnyway(route, s)) ?: return false
            ask(question) { aloud -> if (navigateTo(destination, name, aloud, overview, anyway = true)) then() }
            return true
        }
        val (map, router) = mapState.value ?: run { reply(s.texts.thatWorksOnceYoureAt); return false }
        val node = map.nearestNode(destination) ?: run { reply(s.texts.iCantFindOnThe(name)); return false }
        val me = tracker.state.value.lastPoint?.coordinate
        if (inArea(me)) {
            val t0 = System.nanoTime()
            val riding = ridingLift(me)
            val route = router.directions(me!!, riding, node, profile(), conditions())
                ?: run {
                    Diag.log("routing", "no_route", mapOf("to" to name, "toNode" to node, "from" to me, "profile" to profileTag()), "warn")
                    reply(s.texts.iCantFindAWay(name)); return false
                }
            Diag.log("routing", "route", mapOf("to" to name, "toNode" to node, "from" to me, "eta" to route.duration,
                "distance" to route.distance, "steps" to route.steps.map { it.wayId }, "waits" to route.steps.filter { it.wait > 0 }.map { "${it.wayId}:${it.wait.toInt()}${if (it.liveWait) "L" else ""}" },
                "liftsClosed" to route.liftsClosed, "liftsOpenAt" to route.liftsOpenAt, "liftsClosedAssumed" to route.liftsClosedAssumed, "riding" to riding?.id, "avoided" to route.avoidedSlopes, "profile" to profileTag(), "ms" to (System.nanoTime() - t0) / 1_000_000))
            if (askFirst(route)) return false
            pending = null
            rerouteGate.reset()
            if (overview) {
                stop()
                _active.value = ActiveRoute(route, name, remainingSeconds = route.duration, awaitingStart = true)
            } else follow(route, name, announce && !route.liftsClosed)
            if (route.liftsClosed) app.pistio.core.routing.RouteAdvice.closedReply(route, name, s)?.let { reply(it) }
            else app.pistio.core.routing.RouteAdvice.avoidedLine(route, s)?.let { reply(it) }
            return true
        }
        val route = router.routeFromBase(node, profile(), conditions())
            ?: run { reply(s.texts.iCantFindAWayTo(name)); return false }
        if (askFirst(route)) return false
        stop()
        pending = destination to name
        pendingAnyway = anyway
        _active.value = ActiveRoute(route, name, previewArea = map.name)
        reply(s.texts.directionsToStartOnceYoure(name = name, name2 = map.name))
        return true
    }

    /** To the [end] the skier picked: a slope's top or bottom, a lift's bottom station or (riding it) its top. */
    fun navigateTo(way: MapWay, end: app.pistio.core.routing.WayEnd, overview: Boolean = true): Boolean =
        speech().let { s ->
            Diag.log("routing", "way_end_chosen", mapOf("way" to way.id, "end" to end.name))
            navigateTo(app.pistio.core.routing.WayEnds.coordinate(way, end), app.pistio.core.routing.WayEnds.name(way, end, s), overview = overview)
        }

    /** Top and bottom with their times from here, for the "Top or bottom?" buttons. */
    fun endOptions(way: MapWay): List<app.pistio.core.routing.EndOption> {
        val (map, router) = mapState.value ?: return emptyList()
        val me = tracker.state.value.lastPoint?.coordinate?.takeIf { inArea(it) }
        return app.pistio.core.routing.WayEnds.options(way, map, router, me, profile(), conditions(), speech())
    }

    /** A slope or lift named by voice without its end: the next answer ("top", "jos") picks it. */
    private var askedEnd: MapWay? = null

    /** "Go" on the itinerary: guidance starts. */
    fun start() {
        val a = _active.value ?: return
        if (a.awaitingStart) follow(a.route, a.title, announce = !a.route.liftsClosed)
    }

    /** When guidance started and what it promised, to log the real arrival against it. */
    private var guidedSince: Pair<Double, Double>? = null

    private fun profileTag(): String = profile().let { p ->
        "${settings.current.ability.name.lowercase()} cruise=${"%.2f".format(p.cruisingSpeed)} pace=${p.pace.entries.joinToString { "${it.key}:${"%.2f".format(it.value)}" }} walk=${"%.2f".format(p.walkPace)} lifts=${p.liftDeadTime.entries.joinToString { "${it.key}:${it.value.toInt()}" }}"
    }

    private var replanNext = false

    /** Something I took off the map is about to come back: the way there is planned again once it has. */
    fun replanOnNextMap() { replanNext = _active.value != null }

    /** The map changed under the route ("not here", off my map): if the way goes over what's gone, plan another. */
    fun mapChanged() {
        val a = _active.value ?: return
        val (map, router) = mapState.value ?: return
        val again = replanNext
        replanNext = false
        if (a.state == RouteProgress.State.ARRIVED) return
        if (a.faster?.let { app.pistio.core.community.MapFixes.breaks(it, map) } == true) _active.value = a.copy(faster = null, fasterLine = null)
        if (!again && !app.pistio.core.community.MapFixes.breaks(a.shown, map)) return
        val node = a.route.geometry.lastOrNull()?.let { map.nearestNode(it) } ?: return
        val me = tracker.state.value.lastPoint?.coordinate
        val r = if (a.previewArea == null && me != null && inArea(me)) router.directions(me, ridingLift(me), node, profile(), conditions())
            else router.routeFromBase(node, profile(), conditions())
        Diag.log("routing", "map_changed", mapOf("rerouted" to (r != null), "undo" to again, "eta" to r?.duration))
        when {
            r == null -> { stop(); reply(speech().texts.iCantFindAWay(a.title)) }
            a.awaitingStart || a.previewArea != null -> _active.value = a.copy(route = r, remainingSeconds = r.duration, faster = null, fasterLine = null)
            else -> { rerouteGate.reset(); follow(r, a.title, announce = false) }
        }
    }

    fun follow(route: Route?, title: String, announce: Boolean = true) {
        if (route == null) { stop(); return }
        if (guidedSince == null) guidedSince = app.pistio.core.Time.now() to route.duration
        Diag.log("guidance", "follow", mapOf("to" to title, "eta" to route.duration, "steps" to route.steps.size))
        progress = app.pistio.core.routing.RouteTracker.create(route, mapState.value?.first)
        lastShownAlong = -1.0
        guide = mapState.value?.first?.let { VoiceGuide.create(route, it, title, speech()) }
        _active.value = ActiveRoute(route, title, next = guide?.next, distanceToNext = guide?.distanceToNext, remaining = route)
        tracker.setNavigating(true)
        headset?.active = true
        if (announce) guide?.start()?.let { guidance(it) }
    }

    private val offers = app.pistio.core.routing.RouteOffers()

    /** Recorded days, newest first: route times follow how fast you actually ski (see PersonalPace). */
    var recentDays: () -> List<app.pistio.core.activity.SkiDayStats> = { emptyList() }
    /** Your own pace per colour, walking and lift waits (Waze-style), learned from every recorded day. */
    var paceBook: () -> app.pistio.core.routing.PaceBook = { app.pistio.core.routing.PaceBook() }
    fun profile() = wishes.profile(app.pistio.core.routing.PaceBook.profile(settings.current.profile, paceBook(), recentDays().take(10)))

    /** "Take it" on the faster-route banner. */
    fun takeFaster() {
        val a = _active.value ?: return
        val f = a.faster ?: return
        Diag.log("routing", "faster_taken", mapOf("saved" to a.remainingSeconds - f.duration, "via" to a.fasterLine))
        follow(f, a.title, announce = false)
    }

    fun dismissFaster() {
        Diag.log("routing", "faster_dismissed", mapOf("line" to _active.value?.fasterLine))
        _active.value = _active.value?.copy(faster = null, fasterLine = null)
        offers.dismissed(app.pistio.core.Time.now())
    }

    /** "≈ 18 min · arrive 14:32": now + what's left, so standing still pushes it back by itself. */
    fun arrivalLine(seconds: Double): String =
        app.pistio.core.routing.RouteAdvice.etaLine(seconds, app.pistio.android.ui.Format.time(app.pistio.core.Time.now() + seconds), speech())

    /** Once a minute while guiding: is another way now clearly faster, or needed because a slope ahead was closed? */
    private fun checkForFasterRoute(here: Coordinate, current: ActiveRoute) {
        val now = app.pistio.core.Time.now()
        if (!offers.due(now)) return
        val router = mapState.value?.second ?: return
        val conditions = conditions()
        val closed = conditions.closedForNow
        if (!offers.wanted(now, current.route, current.remaining, current.faster, closed)) return
        val alt = router.route(here, ridingLift(here), current.route.destinationNode, profile(), conditions) ?: return
        val offer = offers.offer(now, current.remainingSeconds, current.route, current.remaining, alt, closed, speech()) ?: return
        _active.value = _active.value?.copy(faster = alt, fasterLine = offer.line)
        Diag.log("routing", "faster_offered", mapOf("reason" to offer.reason, "saved" to offer.saved, "remaining" to current.remainingSeconds,
            "alt" to alt.duration, "via" to app.pistio.core.routing.RouteAdvice.via(current.route, alt)))
    }

    fun stop() {
        if (_active.value != null && progress != null) Diag.log("guidance", "stopped", mapOf("to" to _active.value?.title,
            "remaining" to _active.value?.remainingSeconds, "elapsed" to guidedSince?.let { app.pistio.core.Time.now() - it.first }))
        guidedSince = null
        wishes.limit = null
        rerouteGate.reset()
        pending = null
        progress = null
        guide = null
        _active.value = null
        tracker.setNavigating(false)
        headset?.active = false
        speaker.stop()
    }

    /** Guidance respects the mute setting; direct answers to the skier don't. */
    private fun guidance(a: Announcement) {
        publish(a)
        if (settings.current.voiceGuidance) speaker.speak(a.text)
    }

    /** Set by the regroup controller: answers "where is everyone?". */
    var groupStatus: (() -> String)? = null

    /** Saves a nickname taught by voice ("call this lift N1") and returns the reply. */
    var onTeach: ((VoiceCommand) -> String)? = null

    /** Something worth saying that isn't turn guidance (group news). [important] speaks even when muted. */
    fun announce(text: String, important: Boolean = false) {
        publish(Announcement(text, Announcement.Kind.INFO))
        if (important || settings.current.voiceGuidance) speaker.speak(text)
    }

    private fun answer(text: String, then: (() -> Unit)? = null) {
        publish(Announcement(text, Announcement.Kind.INFO))
        speaker.speak(text, then)
    }

    private fun publish(a: Announcement) {
        _spoken.value = Spoken(++counter, a)
    }

    private fun onFix(point: TrackPoint) {
        pending?.let { (d, n) ->
            if (progress == null && inArea(point.coordinate)) { main.post { navigateTo(d, n, anyway = pendingAnyway) }; return }
        }
        val current = _active.value ?: return
        val p = progress ?: return
        val g = guide
        g?.update(point.coordinate, point.speed)?.let { guidance(it) }
        val riding = ridingLift(point.coordinate)
        val t = p.update(point, riding?.id)
        when {
            t.state == RouteProgress.State.ARRIVED -> {
                // The number that tunes the ETAs: what we promised vs how long it really took.
                guidedSince?.let { (t0, eta) ->
                    val actual = point.time - t0
                    Diag.log("guidance", "arrived", mapOf("to" to current.title, "eta" to eta, "actual" to actual,
                        "ratio" to if (eta > 0) actual / eta else null, "profile" to profileTag()))
                }
                guidedSince = null
                progress = null
                _active.value = current.copy(state = RouteProgress.State.ARRIVED, next = null, distanceToNext = null, remainingSeconds = 0.0,
                    remaining = t.remaining, rerouting = false)
                tracker.setNavigating(false)
                headset?.active = false
            }
            t.needsReroute && reroute(point, current, t) -> Unit // replanned, or no way from here
            else -> {
                // The line and the list follow the skier, redrawn every few metres rather than every fix.
                val moved = t.along - lastShownAlong >= 15 || t.stepIndex != lastShownStep
                if (moved) { lastShownAlong = t.along; lastShownStep = t.stepIndex }
                val updated = current.copy(
                    state = RouteProgress.State.ON_ROUTE, next = g?.next, distanceToNext = g?.distanceToNext,
                    remainingSeconds = t.remainingSeconds,
                    remaining = if (moved) t.remaining else current.remaining,
                    rerouting = current.rerouting && app.pistio.core.Time.now() - lastReroute < REROUTING_SHOWN,
                )
                _active.value = updated
                checkForFasterRoute(point.coordinate, updated)
            }
        }
    }

    /** What's left of the itinerary, current line first, for the watch: passed lines are gone. */
    fun upcoming(a: ActiveRoute?, limit: Int = 4): List<String> {
        if (a == null || a.awaitingStart || a.state == RouteProgress.State.ARRIVED) return emptyList()
        val ways = mapState.value?.first?.ways ?: return emptyList()
        return app.pistio.core.routing.Itinerary.legs(a.shown, ways, speech()).take(limit).map { it.title }
    }

    private var lastShownAlong = -1.0
    private var lastShownStep = -1
    /** When the last reroute happened (s). */
    private var lastReroute = 0.0
    /** Holds back replans that give the same way, and "New route" said twice (shared with iOS). */
    private val rerouteGate = app.pistio.core.routing.RerouteGate()

    /**
     * Off the route for long enough, or boarding a lift that isn't on it: plan again from here (from that lift's top
     * when boarding one). "Rerouting…" shows briefly; "New route." is said once per route and at most once a minute
     * ([app.pistio.core.routing.RerouteGate]). A replan that gives the same way back changes nothing and holds further
     * replans for 2 min. Returns false when nothing changed (held back, or the same way): carry on as on the route.
     */
    private fun reroute(point: TrackPoint, current: ActiveRoute, t: app.pistio.core.routing.RouteTrack): Boolean {
        val (map, router) = mapState.value ?: return false
        val now = app.pistio.core.Time.now()
        if (!rerouteGate.mayRequest(now, point.coordinate, boarding = t.liftId != null)) return false
        val boarding = t.liftId?.let { map.ways[it] }
        val r = router.route(point.coordinate, boarding, current.route.destinationNode, profile(), conditions())
        if (r == null) {
            Diag.log("routing", "off_route", mapOf("at" to point.coordinate, "reason" to t.reason, "lift" to t.liftId, "off" to t.offBy, "rerouted" to false))
            _active.value = current.copy(state = RouteProgress.State.OFF_ROUTE)
            return true
        }
        if (!rerouteGate.accept(now, point.coordinate, t.remaining, r)) {
            Diag.log("routing", "off_route", mapOf("at" to point.coordinate, "reason" to t.reason, "off" to t.offBy, "rerouted" to false, "same" to true))
            progress?.resetOffRoute()
            return false
        }
        Diag.log("routing", "off_route", mapOf("at" to point.coordinate, "reason" to t.reason, "lift" to t.liftId, "off" to t.offBy,
            "rerouted" to true, "eta" to r.duration))
        lastReroute = now
        if (rerouteGate.shouldSpeak(now, r)) guidance(VoiceGuide.rerouteIn(speech()))
        follow(r, current.title, announce = false)
        _active.value = _active.value?.copy(rerouting = true)
        main.postDelayed({ _active.value?.let { a -> if (a.rerouting && app.pistio.core.Time.now() - lastReroute >= REROUTING_SHOWN - 0.5) _active.value = a.copy(rerouting = false) } },
            (REROUTING_SHOWN * 1000).toLong())
        return true
    }

    private companion object {
        /** How long "Rerouting…" stays up (s). */
        const val REROUTING_SHOWN = 4.0
    }

    // Voice requests

    /** Says "Yes?" then listens (headset button, mic button with the screen off). */
    fun promptAndListen() = main.post {
        if (voiceInput.listening.value) return@post
        speaker.speak(speech().texts.yesLabelQuestion) { main.post { listen() } }
    }

    fun listen() {
        voiceInput.listen(onResult = { handleVoice(it) }, onError = { answer(it) })
    }

    /** Handles recognised text, from the phone or the watch. Returns the reply. */
    fun handleVoice(text: String): String {
        val map = mapState.value?.first
        val s = speech()
        // The answer to "Go there anyway?"
        if (_anyway.value != null) VoiceCommands.answerYesNo(text)?.let { yes ->
            answerAnyway(yes, announce = false)
            val said = if (yes) guide?.start()?.text ?: _reply.value ?: "OK." else "OK."
            answer(said)
            return said
        }
        // The answer to "Top or bottom?"
        val asked = askedEnd
        askedEnd = null
        val cmd = asked?.let { VoiceCommands.answerEnd(text, it, s) } ?: VoiceCommands.parse(text, map, s, friendFixes().map { it.name })
        Diag.log("voice", "command", mapOf("text" to text, "intent" to cmd.intent.name, "way" to cmd.way?.id, "askEnd" to cmd.askEnd, "dest" to cmd.destinationName))
        val notFollowing = s.texts.youreNotFollowingARoute
        // "Lunch, but no blacks": the colours count from this very route on.
        val colours = if (cmd.intent == VoiceIntent.SET_ROUTE_PREFS) "" else VoiceCommands.coloursReply(cmd, s)
        if (colours.isNotEmpty()) settings.update { it.copy(routePrefs = it.routePrefs.with(cmd.slopeChoices)) }
        val answered: String = when (cmd.intent) {
            VoiceIntent.NAVIGATE -> {
                val (dest, destName) = cmd.village?.let { nearestPart(it) } ?: (cmd.destination to cmd.destinationName)
                when {
                    cmd.askEnd && cmd.way != null -> { askedEnd = cmd.way; cmd.reply }
                    dest == null -> cmd.reply
                    tracker.state.value.lastPoint == null -> s.texts.iDontKnowWhereYou
                    navigateTo(dest, destName ?: s.texts.yourDestination, announce = false) ->
                        guide?.start()?.text ?: cmd.reply
                    _anyway.value != null -> _anyway.value!!.question
                    else -> s.texts.theresNoOpenWayTo(destName ?: s.texts.yourDestination)
                }
            }
            VoiceIntent.STOP_NAVIGATION -> { if (_active.value != null) stop(); cmd.reply }
            VoiceIntent.START_RECORDING -> { if (!tracker.state.value.isRecording) tracker.startRecording(); cmd.reply }
            VoiceIntent.STOP_RECORDING -> if (tracker.state.value.isRecording) { tracker.stopRecording(); cmd.reply } else s.texts.youreNotRecording
            VoiceIntent.REPEAT -> guide?.repeat()?.text ?: notFollowing
            VoiceIntent.ETA -> guide?.eta()?.text ?: notFollowing
            VoiceIntent.WHERE_AM_I -> whereAmI(map, s)
            VoiceIntent.GROUP_STATUS -> groupStatus?.invoke() ?: s.texts.nobodyIsSharingTheirLocation
            VoiceIntent.TEACH_ALIAS -> onTeach?.invoke(cmd) ?: VoiceCommands.taught(cmd.aliasPhrase.orEmpty(), null, cmd.aliasScope, s)
            VoiceIntent.SET_ROUTE_PREFS -> {
                settings.update { it.copy(routePrefs = it.routePrefs.with(cmd.slopeChoices)) }
                // Already on the way somewhere: plan it again with the new colours.
                val a = _active.value
                if (a != null && map != null && a.previewArea == null && map.nodes.indices.contains(a.route.destinationNode)) {
                    navigateTo(map.nodes[a.route.destinationNode], a.title, announce = false, anyway = true)
                    cmd.reply + " " + s.texts.routeUpdated
                } else cmd.reply
            }
            VoiceIntent.MUTE -> { settings.update { it.copy(voiceGuidance = false) }; cmd.reply }
            VoiceIntent.UNMUTE -> { settings.update { it.copy(voiceGuidance = true) }; cmd.reply }
            VoiceIntent.FIND_TOILETS, VoiceIntent.FIND_FOOD, VoiceIntent.FIND_DRINK -> findNearby(cmd.need!!, cmd.stepFree)
            VoiceIntent.SHORTEST_QUEUE -> atResort(s) { router, me -> VoiceAnswers.shortestQueue(router, me, profile(), conditions(), s) }
            VoiceIntent.LIFT_QUEUE -> (cmd.way ?: currentWay()?.takeIf { it.isLift })?.let { VoiceAnswers.liftQueue(it, profile(), conditions(), s) }
                ?: atResort(s) { router, me -> VoiceAnswers.shortestQueue(router, me, profile(), conditions(), s) }
            VoiceIntent.IS_OPEN -> if (map == null) s.texts.thatWorksOnceYoureAt
                else cmd.way?.let { VoiceAnswers.isOpen(it, conditions(), s) } ?: VoiceAnswers.liftHours(conditions(), s)
            VoiceIntent.EASY_WAY_DOWN -> atResort(s) { router, me -> easiestWayDown(router, me, s) }
            VoiceIntent.FIND_FRIEND -> atResort(s) { router, me ->
                VoiceAnswers.friend(cmd.person.orEmpty(), friendFixes(), router, me, app.pistio.core.Time.now(), conditions(), s)
            }
            VoiceIntent.AVOID_WAY, VoiceIntent.USE_WAY -> goRound(cmd, map, s)
            VoiceIntent.UNKNOWN -> cmd.reply
        }
        val reply = if (_anyway.value?.question == answered) answered else colours + answered
        // "Top or bottom?" and "Go there anyway?" wait for the answer right away.
        if (askedEnd != null || _anyway.value?.question == reply) answer(reply) { main.post { listen() } } else answer(reply)
        return reply
    }

    /** Answers that need to know where the skier is on this map. */
    private fun atResort(s: Speech, answer: (Router, Coordinate) -> String): String {
        val router = mapState.value?.second ?: return s.texts.thatWorksOnceYoureAt
        val me = tracker.state.value.lastPoint?.coordinate ?: return s.texts.iDontKnowWhereYou
        return if (inArea(me)) answer(router, me) else s.texts.thatWorksOnceYoureAt
    }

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
    private fun goRound(cmd: VoiceCommand, map: ResortMap?, s: Speech): String {
        val way = cmd.way ?: currentWay()
        if (map == null || way == null) return s.texts.whichSlopeOrLift
        val now = app.pistio.core.Time.now()
        val avoid = cmd.intent == VoiceIntent.AVOID_WAY
        if (avoid) wishes.avoid(way, map, now) else wishes.use(way, map, now)
        val said = if (avoid) s.texts.voiceAvoiding(s.name(way)) else s.texts.voiceNotAvoiding(s.name(way))
        val a = _active.value
        if (a == null || progress == null || a.previewArea != null || !map.nodes.indices.contains(a.route.destinationNode)) return said
        val me = tracker.state.value.lastPoint?.coordinate ?: return said
        val router = mapState.value?.second ?: return said
        val r = router.route(me, ridingLift(me), a.route.destinationNode, profile(), conditions()) ?: return said
        follow(r, a.title, announce = false)
        return said + " " + s.texts.routeUpdated + VoiceAnswers.stillUses(r, wishes.avoided(now), map, s)
    }

    /** The Toilets / Food list on the map. [away]: times measured from the middle of the ski area. */
    data class NearbyPanel(val need: Need, val options: List<app.pistio.core.routing.NearbyOption>, val away: Boolean, val area: String, val summary: String)
    private val _nearbyPanel = MutableStateFlow<NearbyPanel?>(null)
    val nearbyPanel: StateFlow<NearbyPanel?> = _nearbyPanel.asStateFlow()
    fun closeNearby() { _nearbyPanel.value = null }

    /** "Where are the toilets?" By voice it starts guiding to the best; from a chip ([list]) it opens the list instead. */
    fun findNearby(need: Need, stepFree: Boolean = false, list: Boolean = false): String {
        val s = speech()
        val (map, router) = mapState.value ?: return s.texts.thatWorksOnceYoureAt
        // Away from the ski area (or no GPS yet): answer from the middle of the area, without guiding.
        val here = tracker.state.value.lastPoint?.coordinate
        val inside = inArea(here)
        val me = (if (inside) here else map.boundingBox?.center)
            ?: return s.texts.iDontKnowWhereYou
        val result = Nearby.find(router, me, need, profile(), conditions(), s, stepFree, if (list) 5 else 3)
        val area = map.name
        val spoken = when {
            inside -> result.spoken
            result.best == null -> s.texts.nothingLikeThatIsMapped(area)
            else -> s.texts.youreNotInYetFrom(area) + result.spoken
        }
        if (list) {
            _nearbyPanel.value = NearbyPanel(need, result.options, !inside, area, spoken)
        } else if (inside) {
            result.best?.let { best ->
                router.route(me, ridingLift(me), best.poi.nodeId, profile(), conditions())
                    ?.let { r ->
                        val name = s.poiName(best.poi, mapState.value?.first)
                        app.pistio.core.routing.RouteAdvice.askAnyway(r, s)?.let { q ->
                            ask(q) { aloud -> navigateTo(best.poi.coordinate, name, aloud, anyway = true) }
                            return q
                        }
                        wishes.limit = null
                        follow(r, name, announce = false)
                    }
            }
        }
        return spoken
    }

    /** "Take me there" from the list. */
    fun go(option: app.pistio.core.routing.NearbyOption) {
        _nearbyPanel.value = null
        navigateTo(option.poi.coordinate, Nearby.title(option, speech()), overview = true)
    }

    private fun whereAmI(map: ResortMap?, s: Speech): String {
        val p = tracker.state.value.lastPoint ?: return s.texts.iDontHaveAGps
        map ?: return s.texts.thatWorksOnceYoureAt
        val way = map.nearestWay(p.coordinate, 60.0) ?: return s.texts.youreNotOnAMapped
        return s.texts.youreOn(s.name(way))
    }

    /** The lift or slope "this" refers to when teaching a nickname: the one I'm on, else the next one on my route. */
    fun currentWay(): MapWay? {
        val map = mapState.value?.first ?: return null
        val p = tracker.state.value.lastPoint?.coordinate ?: return null
        return map.nearestWay(p, 40.0)
    }
}
