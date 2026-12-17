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
import app.pistio.core.voice.VoiceCommands
import app.pistio.core.voice.VoiceIntent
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
) {
    private val _active = MutableStateFlow<ActiveRoute?>(null)
    val active: StateFlow<ActiveRoute?> = _active.asStateFlow()
    private val _spoken = MutableStateFlow<Spoken?>(null)
    val spoken: StateFlow<Spoken?> = _spoken.asStateFlow()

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
    fun navigateTo(destination: Coordinate, name: String, announce: Boolean = true): Boolean {
        val (map, router) = mapState.value ?: return false
        val me = tracker.state.value.lastPoint?.coordinate ?: return false
        val node = map.nearestNode(destination) ?: return false
        val route = router.route(me, node, settings.current.ability.profile, conditions()) ?: return false
        follow(route, name, announce)
        return true
    }

    /** A lift is joined at its bottom station, a slope at its start. */
    fun navigateTo(way: MapWay): Boolean = navigateTo(way.geometry.first(), way.displayName)

    fun follow(route: Route?, title: String, announce: Boolean = true) {
        if (route == null) { stop(); return }
        progress = RouteProgress(route)
        guide = mapState.value?.first?.let { VoiceGuide.create(route, it, title) }
        _active.value = ActiveRoute(route, title, next = guide?.next, distanceToNext = guide?.distanceToNext)
        tracker.setNavigating(true)
        headset?.active = true
        if (announce) guide?.start()?.let { guidance(it) }
    }

    fun stop() {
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
        val current = _active.value ?: return
        val p = progress ?: return
        val g = guide
        g?.update(point.coordinate, point.speed)?.let { guidance(it) }
        when (p.update(point.coordinate)) {
            RouteProgress.State.ARRIVED -> {
                progress = null
                _active.value = current.copy(state = RouteProgress.State.ARRIVED, next = null, distanceToNext = null, remainingSeconds = 0.0)
                tracker.setNavigating(false)
                headset?.active = false
            }
            RouteProgress.State.OFF_ROUTE -> {
                val router = mapState.value?.second
                val r = router?.route(point.coordinate, current.route.destinationNode, settings.current.ability.profile, conditions())
                if (r != null) {
                    guidance(VoiceGuide.reroute)
                    follow(r, current.title, announce = false)
                } else {
                    _active.value = current.copy(state = RouteProgress.State.OFF_ROUTE)
                }
            }
            RouteProgress.State.ON_ROUTE -> _active.value = current.copy(
                state = RouteProgress.State.ON_ROUTE, next = g?.next, distanceToNext = g?.distanceToNext,
                remainingSeconds = g?.remainingSeconds ?: current.remainingSeconds,
            )
        }
    }

    // Voice requests

    /** Says "Yes?" then listens (headset button, mic button with the screen off). */
    fun promptAndListen() = main.post {
        if (voiceInput.listening.value) return@post
        speaker.speak("Yes?") { main.post { listen() } }
    }

    fun listen() {
        voiceInput.listen(onResult = { handleVoice(it) }, onError = { answer(it) })
    }

    /** Handles recognised text, from the phone or the watch. Returns the reply. */
    fun handleVoice(text: String): String {
        val map = mapState.value?.first
        val cmd = VoiceCommands.parse(text, map)
        onVoiceParsed?.invoke(cmd)
        val reply: String = when (cmd.intent) {
            VoiceIntent.NAVIGATE -> {
                val dest = cmd.destination
                when {
                    dest == null -> cmd.reply
                    tracker.state.value.lastPoint == null -> "I don't know where you are yet. Wait for GPS."
                    navigateTo(dest, cmd.destinationName ?: "your destination", announce = false) ->
                        guide?.start()?.text ?: cmd.reply
                    else -> "There's no open way to ${cmd.destinationName} at your level right now."
                }
            }
            VoiceIntent.STOP_NAVIGATION -> { if (_active.value != null) stop(); cmd.reply }
            VoiceIntent.START_RECORDING -> { if (!tracker.state.value.isRecording) tracker.startRecording(); cmd.reply }
            VoiceIntent.STOP_RECORDING -> if (tracker.state.value.isRecording) { tracker.stopRecording(); cmd.reply } else "You're not recording."
            VoiceIntent.REPEAT -> guide?.repeat()?.text ?: "You're not following a route."
            VoiceIntent.ETA -> guide?.eta()?.text ?: "You're not following a route."
            VoiceIntent.WHERE_AM_I -> whereAmI(map)
            VoiceIntent.GROUP_STATUS -> groupStatus?.invoke() ?: "Nobody is sharing their location with you."
            VoiceIntent.MUTE -> { settings.update { it.copy(voiceGuidance = false) }; cmd.reply }
            VoiceIntent.UNMUTE -> { settings.update { it.copy(voiceGuidance = true) }; cmd.reply }
            VoiceIntent.UNKNOWN -> cmd.reply
        }
        answer(reply)
        return reply
    }

    private fun whereAmI(map: ResortMap?): String {
        val p = tracker.state.value.lastPoint ?: return "I don't have a GPS position yet."
        map ?: return "Choose a ski area first."
        val way = map.nearestWay(p.coordinate, 60.0) ?: return "You're not on a mapped slope or lift."
        return "You're on ${way.displayName}."
    }
}
