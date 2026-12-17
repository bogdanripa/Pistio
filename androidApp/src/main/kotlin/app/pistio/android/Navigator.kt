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
)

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
    private val conditions: () -> RoutingConditions,
    /** Language and nicknames, read fresh each time so a settings change applies at once. */
    private val speech: () -> Speech,
) {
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

    private var progress: RouteProgress? = null
    private var guide: VoiceGuide? = null
    private var counter = 0L
    private val main = Handler(Looper.getMainLooper())
    private var headset: HeadsetButton? = null

    init {
        tracker.listeners += { onFix(it) }
    }

    fun attachHeadset(button: HeadsetButton) { headset = button }

    /** Routes from the current position to [destination]. Returns false if there's no position or no way there. */
    /** Away from the ski area: where to start guiding once the skier gets there. */
    private var pending: Pair<Coordinate, String>? = null

    private fun inArea(c: Coordinate?): Boolean = c != null && mapState.value?.first?.boundingBox?.contains(c) == true

    /**
     * Routes from the current position, or previews from the middle of the ski area when the skier isn't there
     * yet (guidance then starts on arrival). Always answers on screen: a route, or why there isn't one.
     */
    fun navigateTo(destination: Coordinate, name: String, announce: Boolean = true, overview: Boolean = false): Boolean {
        val s = speech()
        val (map, router) = mapState.value ?: run { reply(s.t("That works once you're at a ski area.", "Merge când sunteți într-o zonă de schi.")); return false }
        val node = map.nearestNode(destination) ?: run { reply(s.t("I can't find $name on the map.", "Nu găsesc $name pe hartă.")); return false }
        val me = tracker.state.value.lastPoint?.coordinate
        if (inArea(me)) {
            val route = router.directions(me!!, node, profile(), conditions())
                ?: run { reply(s.t("I can't find a way to $name from here.", "Nu găsesc o cale spre $name de aici.")); return false }
            pending = null
            if (overview) {
                stop()
                _active.value = ActiveRoute(route, name, remainingSeconds = route.duration, awaitingStart = true)
            } else follow(route, name, announce && !route.liftsClosed)
            if (route.liftsClosed) reply(s.t("The lifts have closed for today. Here's the way to $name for when they open.",
                "Instalațiile s-au închis azi. Iată drumul spre $name pentru când se redeschid."))
            else if (route.avoidedSlopes.isNotEmpty()) reply(s.t("Only way there includes ${route.avoidedSlopes.joinToString()}.",
                "Singurul drum include ${route.avoidedSlopes.joinToString()}."))
            return true
        }
        val route = router.routeFromBase(node, profile(), conditions())
            ?: run { reply(s.t("I can't find a way to $name on the map.", "Nu găsesc o cale spre $name pe hartă.")); return false }
        stop()
        pending = destination to name
        _active.value = ActiveRoute(route, name, previewArea = map.name)
        reply(s.t("Directions to $name start once you're at ${map.name}. Here's the way from the main lifts.",
            "Indicațiile spre $name încep când ajungeți în ${map.name}. Iată drumul de la telescaunele principale."))
        return true
    }

    /** A lift is joined at its bottom station, a slope at its start. */
    fun navigateTo(way: MapWay, overview: Boolean = true): Boolean =
        speech().let { s -> navigateTo(way.geometry.first(), s.nickname(way) ?: s.shortName(way), overview = overview) }

    /** "Go" on the itinerary: guidance starts. */
    fun start() {
        val a = _active.value ?: return
        if (a.awaitingStart) follow(a.route, a.title, announce = !a.route.liftsClosed)
    }

    fun follow(route: Route?, title: String, announce: Boolean = true) {
        if (route == null) { stop(); return }
        progress = RouteProgress(route)
        guide = mapState.value?.first?.let { VoiceGuide.create(route, it, title, speech()) }
        _active.value = ActiveRoute(route, title, next = guide?.next, distanceToNext = guide?.distanceToNext)
        tracker.setNavigating(true)
        headset?.active = true
        if (announce) guide?.start()?.let { guidance(it) }
    }

    private var lastFasterCheck = 0.0

    /** Recorded days, newest first: route times follow how fast you actually ski (see PersonalPace). */
    var recentDays: () -> List<app.pistio.core.activity.SkiDayStats> = { emptyList() }
    private fun profile() = app.pistio.core.routing.PersonalPace.apply(settings.current.profile, recentDays().take(10))

    /** "Take it" on the faster-route banner. */
    fun takeFaster() {
        val a = _active.value ?: return
        val f = a.faster ?: return
        follow(f, a.title, announce = false)
    }

    fun dismissFaster() {
        _active.value = _active.value?.copy(faster = null, fasterLine = null)
        lastFasterCheck = app.pistio.core.Time.now() + 600
    }

    /** "≈ 18 min · arrive 14:32": now + what's left, so standing still pushes it back by itself. */
    fun arrivalLine(seconds: Double): String =
        app.pistio.core.routing.RouteAdvice.etaLine(seconds, app.pistio.android.ui.Format.time(app.pistio.core.Time.now() + seconds), speech())

    /** Once a minute while guiding: would another way now be clearly faster (live queues, closures, where you are)? */
    private fun checkForFasterRoute(here: Coordinate, current: ActiveRoute) {
        val now = app.pistio.core.Time.now()
        if (current.faster != null || now - lastFasterCheck < 60) return
        lastFasterCheck = now
        val router = mapState.value?.second ?: return
        val alt = router.route(here, current.route.destinationNode, profile(), conditions()) ?: return
        val A = app.pistio.core.routing.RouteAdvice
        val saved = A.savings(current.remainingSeconds, current.route, alt) ?: return
        _active.value = _active.value?.copy(faster = alt, fasterLine = A.fasterLine(saved, A.via(current.route, alt), speech()))
    }

    fun stop() {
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

    /** Called with every understood-or-not request, for usage metering (see docs/voice-costs.md). */
    var onVoiceParsed: ((app.pistio.core.voice.VoiceCommand) -> Unit)? = null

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
            if (progress == null && inArea(point.coordinate)) { main.post { navigateTo(d, n) }; return }
        }
        val current = _active.value ?: return
        val p = progress ?: return
        val g = guide
        g?.update(point.coordinate, point.speed)?.let { guidance(it) }
        when (p.update(point.coordinate, point.time)) {
            RouteProgress.State.ARRIVED -> {
                progress = null
                _active.value = current.copy(state = RouteProgress.State.ARRIVED, next = null, distanceToNext = null, remainingSeconds = 0.0)
                tracker.setNavigating(false)
                headset?.active = false
            }
            RouteProgress.State.OFF_ROUTE -> {
                val router = mapState.value?.second
                val r = router?.route(point.coordinate, current.route.destinationNode, profile(), conditions())
                if (r != null) {
                    guidance(VoiceGuide.rerouteIn(speech()))
                    follow(r, current.title, announce = false)
                } else {
                    _active.value = current.copy(state = RouteProgress.State.OFF_ROUTE)
                }
            }
            RouteProgress.State.ON_ROUTE -> {
                val updated = current.copy(
                    state = RouteProgress.State.ON_ROUTE, next = g?.next, distanceToNext = g?.distanceToNext,
                    remainingSeconds = g?.remainingSeconds ?: current.remainingSeconds,
                )
                _active.value = updated
                checkForFasterRoute(point.coordinate, updated)
            }
        }
    }

    // Voice requests

    /** Says "Yes?" then listens (headset button, mic button with the screen off). */
    fun promptAndListen() = main.post {
        if (voiceInput.listening.value) return@post
        speaker.speak(speech().t("Yes?", "Da?")) { main.post { listen() } }
    }

    fun listen() {
        voiceInput.listen(onResult = { handleVoice(it) }, onError = { answer(it) })
    }

    /** Handles recognised text, from the phone or the watch. Returns the reply. */
    fun handleVoice(text: String): String {
        val map = mapState.value?.first
        val s = speech()
        val cmd = VoiceCommands.parse(text, map, s)
        onVoiceParsed?.invoke(cmd)
        val notFollowing = s.t("You're not following a route.", "Nu urmați niciun traseu.")
        val reply: String = when (cmd.intent) {
            VoiceIntent.NAVIGATE -> {
                val dest = cmd.destination
                when {
                    dest == null -> cmd.reply
                    tracker.state.value.lastPoint == null -> s.t("I don't know where you are yet. Wait for GPS.", "Încă nu știu unde sunteți. Așteptați semnalul GPS.")
                    navigateTo(dest, cmd.destinationName ?: "your destination", announce = false) ->
                        guide?.start()?.text ?: cmd.reply
                    else -> s.t("There's no open way to ${cmd.destinationName} at your level right now.",
                        "Acum nu există un drum deschis spre ${cmd.destinationName} pe nivelul dumneavoastră.")
                }
            }
            VoiceIntent.STOP_NAVIGATION -> { if (_active.value != null) stop(); cmd.reply }
            VoiceIntent.START_RECORDING -> { if (!tracker.state.value.isRecording) tracker.startRecording(); cmd.reply }
            VoiceIntent.STOP_RECORDING -> if (tracker.state.value.isRecording) { tracker.stopRecording(); cmd.reply } else s.t("You're not recording.", "Nu înregistrați.")
            VoiceIntent.REPEAT -> guide?.repeat()?.text ?: notFollowing
            VoiceIntent.ETA -> guide?.eta()?.text ?: notFollowing
            VoiceIntent.WHERE_AM_I -> whereAmI(map, s)
            VoiceIntent.GROUP_STATUS -> groupStatus?.invoke() ?: s.t("Nobody is sharing their location with you.", "Niciun prieten nu își partajează locația cu tine.")
            VoiceIntent.TEACH_ALIAS -> onTeach?.invoke(cmd) ?: VoiceCommands.taught(cmd.aliasPhrase.orEmpty(), null, cmd.aliasScope, s)
            VoiceIntent.SET_ROUTE_PREFS -> {
                settings.update { it.copy(routePrefs = it.routePrefs.with(cmd.slopeChoices)) }
                // Already on the way somewhere: plan it again with the new colours.
                val a = _active.value
                if (a != null && map != null && a.previewArea == null && map.nodes.indices.contains(a.route.destinationNode)) {
                    navigateTo(map.nodes[a.route.destinationNode], a.title, announce = false)
                    cmd.reply + " " + s.t("Route updated.", "Traseu actualizat.")
                } else cmd.reply
            }
            VoiceIntent.MUTE -> { settings.update { it.copy(voiceGuidance = false) }; cmd.reply }
            VoiceIntent.UNMUTE -> { settings.update { it.copy(voiceGuidance = true) }; cmd.reply }
            VoiceIntent.FIND_TOILETS, VoiceIntent.FIND_FOOD, VoiceIntent.FIND_DRINK -> findNearby(cmd.need!!, cmd.stepFree)
            VoiceIntent.UNKNOWN -> cmd.reply
        }
        answer(reply)
        return reply
    }

    /** The Toilets / Food list on the map. [away]: times measured from the middle of the ski area. */
    data class NearbyPanel(val need: Need, val options: List<app.pistio.core.routing.NearbyOption>, val away: Boolean, val area: String, val summary: String)
    private val _nearbyPanel = MutableStateFlow<NearbyPanel?>(null)
    val nearbyPanel: StateFlow<NearbyPanel?> = _nearbyPanel.asStateFlow()
    fun closeNearby() { _nearbyPanel.value = null }

    /** "Where are the toilets?" By voice it starts guiding to the best; from a chip ([list]) it opens the list instead. */
    fun findNearby(need: Need, stepFree: Boolean = false, list: Boolean = false): String {
        val s = speech()
        val (map, router) = mapState.value ?: return s.t("That works once you're at a ski area.", "Merge când sunteți într-o zonă de schi.")
        // Away from the ski area (or no GPS yet): answer from the middle of the area, without guiding.
        val here = tracker.state.value.lastPoint?.coordinate
        val inside = inArea(here)
        val me = (if (inside) here else map.boundingBox?.center)
            ?: return s.t("I don't know where you are yet. Wait for GPS.", "Încă nu știu unde sunteți. Așteptați semnalul GPS.")
        val result = Nearby.find(router, me, need, profile(), conditions(), s, stepFree, if (list) 5 else 3)
        val area = map.name
        val spoken = when {
            inside -> result.spoken
            result.best == null -> s.t("Nothing like that is mapped in $area.", "Nu e nimic de acest fel pe harta $area.")
            else -> s.t("You're not in $area yet. From the middle of it: ", "Nu sunteți încă în $area. Din mijlocul domeniului: ") + result.spoken
        }
        if (list) {
            _nearbyPanel.value = NearbyPanel(need, result.options, !inside, area, spoken)
        } else if (inside) {
            result.best?.let { best ->
                router.route(me, best.poi.nodeId, profile(), conditions())
                    ?.let { follow(it, best.poi.name ?: best.poi.displayName, announce = false) }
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
        val p = tracker.state.value.lastPoint ?: return s.t("I don't have a GPS position yet.", "Încă nu am o poziție GPS.")
        map ?: return s.t("That works once you're at a ski area.", "Merge când sunteți într-o zonă de schi.")
        val way = map.nearestWay(p.coordinate, 60.0) ?: return s.t("You're not on a mapped slope or lift.", "Nu sunteți pe o pârtie sau instalație din hartă.")
        return s.t("You're on ${s.name(way)}.", "Sunteți pe ${s.name(way)}.")
    }

    /** The lift or slope "this" refers to when teaching a nickname: the one I'm on, else the next one on my route. */
    fun currentWay(): MapWay? {
        val map = mapState.value?.first ?: return null
        val p = tracker.state.value.lastPoint?.coordinate ?: return null
        return map.nearestWay(p, 40.0)
    }
}
