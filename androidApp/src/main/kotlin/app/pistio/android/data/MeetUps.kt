package app.pistio.android.data

import android.content.Context
import app.pistio.android.Diag
import app.pistio.android.Navigator
import app.pistio.core.PistioJson
import app.pistio.core.Time
import app.pistio.core.activity.ActivityKind
import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortMap
import app.pistio.core.net.ServerCall
import app.pistio.core.routing.MeetUpPlan
import app.pistio.core.routing.Router
import app.pistio.core.social.MeetUp
import app.pistio.core.social.MeetUpBook
import app.pistio.core.social.MeetUpPerson
import app.pistio.core.social.MeetUpPhone
import app.pistio.core.social.MeetUpNow
import app.pistio.core.social.MeetUps
import app.pistio.core.social.QuickMessage
import app.pistio.core.social.QuickMessages
import app.pistio.core.social.SharePerson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Meet-ups everyone gets (shared [MeetUpBook] has the rules): I pick a place and my friends' phones each guide them
 * there; theirs reach me the same way. They come with friends' rides, and what I do waits for a signal in [actions].
 * On the main thread only.
 */
class MeetUpController(
    context: Context,
    private val actions: UploadStore,
    private val navigator: Navigator,
    private val mapState: StateFlow<Pair<ResortMap, Router>?>,
    private val tracker: LocationTracker,
    private val speech: () -> Speech,
    private val isDemo: () -> Boolean,
    private val me: () -> SharePerson,
    private val messages: QuickMessageRepository,
) {
    private val prefs = context.getSharedPreferences("meet-ups", Context.MODE_PRIVATE)
    private val _view = MutableStateFlow(MeetUpNow())
    val view: StateFlow<MeetUpNow> = _view.asStateFlow()

    private val book = MeetUpBook(prefs.getString("memory", null), object : MeetUpPhone {
        override val now get() = Time.now()
        override val sayingIn get() = speech()
        override val openMap get() = mapState.value?.first
        override fun keep(memory: String) { prefs.edit().putString("memory", memory).apply() }
        override fun send(call: ServerCall) = actions.add(call)
        override fun say(text: String) = navigator.announce(text, important = true)
        override fun reply(text: String) { navigator.reply(text) }
        override fun changed(view: MeetUpNow) { _view.value = view }
        override fun post(line: QuickMessage) = messages.post(line)
        override fun posted(lineId: String, sent: Boolean) = messages.posted(lineId, sent)
        override fun log(event: String, about: Map<String, Any>) = Diag.log("meetup", event, about)
    })

    init { _view.value = book.view }

    fun place(m: MeetUp): String = MeetUps.place(m, mapState.value?.first, speech())

    /** "Guide everyone there": the plan goes to [people], and my own guidance starts. [groupId]: into that group's chat too. */
    fun guideEveryone(plan: MeetUpPlan, people: List<MeetUpPerson>, groupId: String?) {
        val map = mapState.value?.first ?: return
        book.make(QuickMessages.newId(), me(), MeetUps.destination(plan, map), map.id, people, groupId, local = isDemo())
    }

    /** "Take me there": my own way there, with my own preferences. */
    fun go(m: MeetUp) {
        val joined = { if (!m.joined) book.answer(m, MeetUps.GOING) }
        if (navigator.navigateTo(m.destination.coordinate, place(m), announce = false, then = joined)) joined()
    }

    fun cantMakeIt(m: MeetUp) = book.answer(m, MeetUps.DECLINED)
    fun end(m: MeetUp) = book.end(m)

    fun took(list: List<MeetUp>) = book.took(list, tracker.state.value.isRecording)

    /** With every position. */
    fun moved() {
        val rec = tracker.state.value
        book.round(rec.lastPoint?.coordinate, rec.lastPoint?.time ?: 0.0, onRun = rec.isRecording && !rec.isPaused && rec.activity == ActivityKind.SKIING)
    }

    /** The server has a meet-up of mine. */
    fun sent(body: String) = book.sent(body)

    /** The server's answer to a meet-up of mine that it won't take. */
    fun refused(body: String) = book.refused(body)

    fun clear() = book.clear()

    /** The screen tour: a made-up friend's meet-up. Never sent. */
    fun demoOffer() = book.demoOffer("Ana", tracker.state.value.lastPoint?.coordinate)
}
