package app.pistio.android.watch

import android.content.Context
import android.os.SystemClock
import app.pistio.android.Diag
import app.pistio.core.guidance.ActiveRoute
import app.pistio.android.Navigator
import app.pistio.android.PistioApplication
import app.pistio.core.guidance.Spoken
import app.pistio.android.data.RecordingState
import app.pistio.core.PistioJson
import app.pistio.core.account.Account
import app.pistio.core.routing.RouteProgress
import app.pistio.core.watch.WatchPaths
import app.pistio.core.watch.WatchState
import app.pistio.core.watch.WatchGroup
import app.pistio.core.group.RegroupStatus
import app.pistio.core.group.RegroupSummary
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlin.math.roundToInt

/**
 * Keeps the Wear OS watch up to date. The phone does GPS, routing and speech; the watch shows the next
 * instruction, taps the wrist on each announcement and sends voice requests back.
 */
class WatchBridge(
    context: Context,
    scope: CoroutineScope,
    private val navigator: Navigator,
    tracker: StateFlow<RecordingState>,
    account: StateFlow<Account?>,
    resortName: StateFlow<String?>,
    group: StateFlow<RegroupSummary?>,
    private val speech: () -> app.pistio.core.i18n.Speech,
    /** "Following Bogdan → Rifugio Graffer" while following a friend's shared ride. */
    following: StateFlow<String?>,
    /** The kind of lift being ridden (LiveStatus.liftKind), for the watch's lift icon; null off a lift. */
    private val liftKind: (RecordingState) -> app.pistio.core.map.LiftKind? = { null },
) {
    private val data = Wearable.getDataClient(context)
    private var lastPush = 0L
    private var lastAnnouncement = 0L

    init {
        scope.launch {
            combine(navigator.active, navigator.spoken, tracker, account, resortName) { route, spoken, rec, acct, resort ->
                state(route, spoken, rec, acct, resort)
            }.combine(group) { s, g -> withGroup(s, g) }.combine(following) { s, f -> s.copy(following = f) }.collect { push(it) }
        }
    }

    private fun state(route: ActiveRoute?, spoken: Spoken?, rec: RecordingState, account: Account?, resort: String?) = WatchState(
        signedIn = account != null,
        resort = resort,
        navigating = route != null && route.state != RouteProgress.State.ARRIVED,
        destination = route?.title,
        nextShort = route?.next?.short,
        nextText = route?.next?.text,
        nextTurn = route?.next?.turn,
        // Rounded so the watch isn't woken for every metre.
        distanceToNext = route?.distanceToNext?.let { (it / 10).roundToInt() * 10.0 },
        remainingSeconds = route?.remainingSeconds?.let { (it / 30).roundToInt() * 30.0 },
        offRoute = route?.state == RouteProgress.State.OFF_ROUTE,
        rerouting = route?.rerouting == true,
        upcoming = navigator.upcoming(),
        recording = rec.isRecording,
        paused = rec.isPaused,
        activity = rec.mode.activity.name,
        status = app.pistio.core.activity.LiveStatus.label(rec.mode, speech()),
        lift = if (rec.isRecording) liftKind(rec)?.key else null,
        runs = rec.liveStats.runs,
        verticalMetres = rec.liveStats.verticalDescent,
        skiedMetres = (rec.liveStats.downhillDistance / 100).roundToInt() * 100.0,
        topSpeed = rec.liveStats.topSpeed,
        lastAnnouncement = spoken?.announcement?.text,
        arrived = spoken?.announcement?.kind == app.pistio.core.guidance.Announcement.Kind.ARRIVE,
        announcementId = spoken?.spokenNumber ?: 0,
        lang = speech().lang.tag,
    )

    private fun withGroup(s: WatchState, g: RegroupSummary?) = if (g == null) s else s.copy(
        groupWaiting = true,
        groupHere = g.members.count { it.status == RegroupStatus.HERE },
        groupTotal = g.members.size,
        groupTogetherIn = g.allTogetherIn?.let { (it / 30).roundToInt() * 30.0 },
        groupConcern = WatchGroup.concern(g, speech().lang),
    )

    private suspend fun push(s: WatchState) {
        val now = SystemClock.elapsedRealtime()
        val urgent = s.announcementId != lastAnnouncement
        if (!urgent && now - lastPush < 2_000) return
        lastPush = now
        lastAnnouncement = s.announcementId
        val request = PutDataMapRequest.create(WatchPaths.STATE).apply {
            dataMap.putString("json", PistioJson.encodeWatchState(s))
        }.asPutDataRequest().setUrgent()
        // No watch or no Play services: nothing to do.
        runCatching { data.putDataItem(request).await() }
    }
}

/** Receives voice requests and actions from the watch, even when the phone app isn't open. */
class PhoneWearService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        val app = application as PistioApplication
        val navigator = app.container.navigator
        val tracker = app.container.tracker
        val text = event.data.decodeToString()
        android.os.Handler(mainLooper).post {
            if (event.path == WatchPaths.VOICE) Diag.log("watch", "voice")
            if (event.path == WatchPaths.ACTION) Diag.log("watch", "action", mapOf("action" to text.take(40).lowercase()))
            when (event.path) {
                WatchPaths.VOICE -> navigator.handleVoice(text)
                WatchPaths.ACTION -> when (text) {
                    "STOP_NAVIGATION" -> navigator.stop()
                    // Android only lets the app start GPS while it's on screen (no background location),
                    // so from the background the phone shows a one-tap "Start" notification instead.
                    "START_RECORDING" -> if (!tracker.state.value.isRecording) {
                        if (app.isVisible) tracker.startRecording() else app.container.presence.askToStart()
                    }
                    "STOP_RECORDING" -> if (tracker.state.value.isRecording) tracker.stopRecording()
                    "PAUSE_RECORDING" -> tracker.pause()
                    "RESUME_RECORDING" -> tracker.resume()
                    "REPEAT" -> navigator.handleVoice("repeat")
                    "GROUP_START" -> navigator.handleVoice("where is everyone")
                    "GROUP_STOP" -> app.container.regroup.stop()
                }
            }
        }
    }
}
