package app.pistio.android.watch

import android.content.Context
import android.os.SystemClock
import app.pistio.android.ActiveRoute
import app.pistio.android.Navigator
import app.pistio.android.PistioApplication
import app.pistio.android.Spoken
import app.pistio.android.data.RecordingState
import app.pistio.core.PistioJson
import app.pistio.core.account.Account
import app.pistio.core.routing.RouteProgress
import app.pistio.core.watch.WatchPaths
import app.pistio.core.watch.WatchState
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
    navigator: Navigator,
    tracker: StateFlow<RecordingState>,
    account: StateFlow<Account?>,
    resortName: StateFlow<String?>,
) {
    private val data = Wearable.getDataClient(context)
    private var lastPush = 0L
    private var lastAnnouncement = 0L

    init {
        scope.launch {
            combine(navigator.active, navigator.spoken, tracker, account, resortName) { route, spoken, rec, acct, resort ->
                state(route, spoken, rec, acct, resort)
            }.collect { push(it) }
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
        recording = rec.isRecording,
        activity = rec.activity.name,
        runs = rec.liveStats.runs,
        verticalMetres = rec.liveStats.verticalDescent,
        topSpeed = rec.liveStats.topSpeed,
        lastAnnouncement = spoken?.announcement?.text,
        announcementId = spoken?.id ?: 0,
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
            when (event.path) {
                WatchPaths.VOICE -> navigator.handleVoice(text)
                WatchPaths.ACTION -> when (text) {
                    "STOP_NAVIGATION" -> navigator.stop()
                    "START_RECORDING" -> if (!tracker.state.value.isRecording) tracker.startRecording()
                    "STOP_RECORDING" -> if (tracker.state.value.isRecording) tracker.stopRecording()
                    "REPEAT" -> navigator.handleVoice("repeat")
                }
            }
        }
    }
}
