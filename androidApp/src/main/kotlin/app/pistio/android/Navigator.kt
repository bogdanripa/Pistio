package app.pistio.android

import android.os.Handler
import android.os.Looper
import app.pistio.android.data.LocationTracker
import app.pistio.android.data.Settings
import app.pistio.android.ui.Format
import app.pistio.android.voice.HeadsetButton
import app.pistio.android.voice.VoiceInput
import app.pistio.android.voice.VoiceOutput
import app.pistio.core.Coordinate
import app.pistio.core.Time
import app.pistio.core.activity.SkiDayStats
import app.pistio.core.group.FriendFix
import app.pistio.core.guidance.ActiveRoute
import app.pistio.core.guidance.GoAnyway
import app.pistio.core.guidance.Navigation
import app.pistio.core.guidance.NavigationPhone
import app.pistio.core.guidance.NearbyList
import app.pistio.core.guidance.Spoken
import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay
import app.pistio.core.map.ResortMap
import app.pistio.core.routing.EndOption
import app.pistio.core.routing.NearbyOption
import app.pistio.core.routing.Need
import app.pistio.core.routing.PaceBook
import app.pistio.core.routing.Route
import app.pistio.core.routing.RouteAdvice
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import app.pistio.core.routing.SlopeChoice
import app.pistio.core.routing.WayEnd
import app.pistio.core.voice.VoiceCommand
import app.pistio.core.voice.VoiceCommands
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Being guided somewhere, and voice requests: the shared [Navigation] decides (identical to iOS); this gives it the
 * position, the voice, the microphone and the settings, and the screens its answers. Lives in the app container, not a
 * screen, so it keeps working with the phone in a pocket.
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
    /** Friends whose position this phone has, for "where's Ana?". */
    var friendFixes: () -> List<FriendFix> = { emptyList() }
    /** Recorded days, newest first: route times follow how fast you actually ski (see PersonalPace). */
    var recentDays: () -> List<SkiDayStats> = { emptyList() }
    /** Your own pace per colour, walking and lift waits (Waze-style), learned from every recorded day. */
    var paceBook: () -> PaceBook = { PaceBook() }
    /** Set by the regroup controller: answers "where is everyone?". */
    var groupStatus: (() -> String)? = null
    /** Saves a nickname taught by voice ("call this lift N1") and returns the reply. */
    var onTeach: ((VoiceCommand) -> String)? = null

    private val _active = MutableStateFlow<ActiveRoute?>(null)
    val active: StateFlow<ActiveRoute?> = _active.asStateFlow()
    private val _spoken = MutableStateFlow<Spoken?>(null)
    val spoken: StateFlow<Spoken?> = _spoken.asStateFlow()
    private val _reply = MutableStateFlow<String?>(null)
    /** Answer to a tap (Toilets, Food, Wait for group), shown in the bubble for a few seconds. */
    val reply: StateFlow<String?> = _reply.asStateFlow()
    private val _anyway = MutableStateFlow<GoAnyway?>(null)
    /** "Go there anyway?", waiting for a yes or no on screen or by voice. */
    val anyway: StateFlow<GoAnyway?> = _anyway.asStateFlow()
    private val _nearbyPanel = MutableStateFlow<NearbyList?>(null)
    val nearbyPanel: StateFlow<NearbyList?> = _nearbyPanel.asStateFlow()

    private val main = Handler(Looper.getMainLooper())
    private var headset: HeadsetButton? = null
    private val shared = Navigation(Phone(), settings.avoidedToday)

    init {
        tracker.listeners += { shared.onFix(it) }
    }

    fun attachHeadset(button: HeadsetButton) { headset = button }

    fun profile(): SkierProfile = shared.profile()
    fun ridingLift(at: Coordinate? = tracker.state.value.lastPoint?.coordinate): MapWay? = shared.ridingLift(at)
    fun currentWay(): MapWay? = shared.currentWay()

    fun navigateTo(destination: Coordinate, name: String, announce: Boolean = true, overview: Boolean = false, then: () -> Unit = {}): Boolean =
        shared.navigateTo(destination, name, announce, overview, allowed = false, then)
    fun navigateTo(way: MapWay, end: WayEnd, overview: Boolean = true): Boolean = shared.navigateToEnd(way, end, overview)
    fun endOptions(way: MapWay): List<EndOption> = shared.endOptions(way)
    fun answerAnyway(yes: Boolean) = shared.answerAnyway(yes, announce = true)
    fun start() = shared.begin()
    fun follow(route: Route?, title: String) = shared.follow(route, title, announce = true)
    fun stop() = shared.stop()
    fun replanOnNextMap() = shared.replanOnNextMap()
    fun mapChanged() = shared.mapChanged()
    fun takeFaster() = shared.takeFaster()
    fun dismissFaster() = shared.dismissFaster()
    fun upcoming(): List<String> = shared.upcoming(4)

    fun findNearby(need: Need): String = shared.findNearby(need, stepFree = false, list = true)
    fun closeNearby() = shared.closeNearby()
    fun go(option: NearbyOption) = shared.goToNearby(option)

    /** "≈ 18 min · arrive 14:32": now + what's left, so standing still pushes it back by itself. */
    fun arrivalLine(seconds: Double): String = RouteAdvice.etaLine(seconds, Format.time(Time.now() + seconds), speech())

    fun reply(text: String) = shared.reply(text)
    fun announce(text: String, important: Boolean = false) = shared.announce(text, important)
    fun handleVoice(text: String): String = shared.handleVoice(text, aloud = true)

    /** Says "Yes?" then listens (headset button, mic button with the screen off). */
    fun promptAndListen() = main.post {
        if (voiceInput.listening.value) return@post
        speaker.speak(speech().texts.yesLabelQuestion) { main.post { listen() } }
    }

    fun listen() {
        voiceInput.listen(onResult = { handleVoice(it) }, onError = { shared.answer(it) })
    }

    /** What the shared [Navigation] asks of the phone. */
    private inner class Phone : NavigationPhone {
        override val now get() = Time.now()
        override val openRouter get() = mapState.value?.second
        override val openAreaName: String? get() = null
        override val lastPosition get() = tracker.state.value.lastPoint?.coordinate
        override val doing get() = tracker.state.value.mode.activity
        override val sayingIn get() = speech()
        override val skier get() = PaceBook.profile(settings.current.profile, paceBook(), recentDays().take(10))
        override val skierLevel get() = settings.current.let { s -> s.ability.name.lowercase() + (s.sport?.let { " " + it.name.lowercase() } ?: "") }
        override val routingNow get() = conditionsNow()
        override val friendFixes get() = this@Navigator.friendFixes()
        override val recordingDay get() = tracker.state.value.isRecording

        override fun guidanceOn() = settings.current.voiceGuidance
        override fun setGuidance(on: Boolean) = settings.update { it.copy(voiceGuidance = on) }
        override fun setColours(changes: Map<String, SlopeChoice>) = settings.update { it.copy(routePrefs = it.routePrefs.with(changes)) }
        override fun setRecording(on: Boolean) { if (on) tracker.startRecording() else tracker.stopRecording() }
        override fun groupStatus() = this@Navigator.groupStatus?.invoke() ?: speech().texts.nobodyIsSharingTheirLocation
        override fun teach(command: VoiceCommand) =
            onTeach?.invoke(command) ?: VoiceCommands.taught(command.aliasPhrase.orEmpty(), null, command.aliasScope, speech())
        override fun keepAvoided(text: String) { settings.avoidedToday = text }

        override fun say(text: String, then: (() -> Unit)?) = speaker.speak(text, then)
        override fun hush() = speaker.stop()
        override fun listenNow() { main.post { listen() } }
        override fun guiding(on: Boolean) {
            tracker.setNavigating(on)
            headset?.active = on
        }
        override fun later(seconds: Double, action: () -> Unit) { main.postDelayed(action, (seconds * 1000).toLong()) }
        override fun log(category: String, event: String, data: Map<String, Any?>, level: String) = Diag.log(category, event, data, level)
        override fun changed() {
            _active.value = shared.active
            _spoken.value = shared.spoken
            _reply.value = shared.tapReply
            _anyway.value = shared.anyway
            _nearbyPanel.value = shared.nearbyList
        }
    }
}
