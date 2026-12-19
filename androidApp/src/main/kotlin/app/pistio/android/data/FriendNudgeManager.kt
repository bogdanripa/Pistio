package app.pistio.android.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.pistio.android.Diag
import app.pistio.android.MainActivity
import app.pistio.android.PistioApplication
import app.pistio.android.R
import app.pistio.core.Time
import app.pistio.core.i18n.Speech
import app.pistio.core.social.FriendNudge
import app.pistio.core.social.FriendNudgeCopy
import app.pistio.core.social.FriendNudgePlace
import app.pistio.core.social.FriendNudgeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * "Skiing is better with friends": the add-friends card on Ski, the empty Friends list, the prompt after a
 * finished day, and one gentle local notification. The rules are the shared [FriendNudge] policy; this keeps its
 * state on the phone, schedules the notification (WorkManager) and logs impressions, taps and dismissals (no names).
 */
class FriendNudgeManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val friendCount: () -> Int,
    private val recording: () -> Boolean,
    /** Guests and the store reviewer have demo friends: no nudges for them. */
    private val demo: () -> Boolean,
    private val speech: () -> Speech,
) {
    private val prefs = context.getSharedPreferences("friend-nudge", Context.MODE_PRIVATE)
    private val policy = FriendNudge()
    private val _state = MutableStateFlow(FriendNudgeState.decode(prefs.getString("state", null)))
    val state: StateFlow<FriendNudgeState> = _state.asStateFlow()
    /** Shows "Who did you ski with today?" once a day has been saved. */
    val afterDay = MutableStateFlow(false)

    /** Debug builds only: `adb shell setprop debug.pistio.friendnudge 1` shows the card and empty state whatever the friends. */
    val forced: Boolean get() = app.pistio.android.BuildConfig.DEBUG && runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
            .invoke(null, "debug.pistio.friendnudge") as String == "1"
    }.getOrDefault(false)

    private fun count(real: Int = friendCount()) = if (forced) 0 else real

    /** For screens: pass what they collect, so they recompose when it changes. */
    fun shows(place: FriendNudgePlace, s: FriendNudgeState, friends: Int, isRecording: Boolean): Boolean =
        if (forced) !isRecording
        else policy.showCard(s, place, friends, isRecording, demo(), Time.now())

    fun copy(place: FriendNudgePlace, friends: Int, sp: Speech): FriendNudgeCopy =
        if (place == FriendNudgePlace.AFTER_DAY) policy.afterDayCopy(sp) else policy.cardCopy(count(friends), sp)

    fun shown(place: FriendNudgePlace) {
        save(policy.shown(_state.value, place, Time.now()))
        Diag.log("friend_nudge", "impression", mapOf("place" to place.name.lowercase(), "friends" to count()))
    }

    fun tapped(action: String, place: FriendNudgePlace) {
        Diag.log("friend_nudge", "tap", mapOf("place" to place.name.lowercase(), "action" to action, "friends" to count()))
    }

    fun dismissed(place: FriendNudgePlace) {
        save(policy.dismissed(_state.value, Time.now()))
        Diag.log("friend_nudge", "dismiss", mapOf("place" to place.name.lowercase(), "dismissals" to _state.value.dismissals))
        refresh()
    }

    /** A day was saved: maybe "Who did you ski with today?", once the finish has settled. */
    fun dayFinished() {
        refresh()
        if (!shows(FriendNudgePlace.AFTER_DAY, _state.value, count(), recording())) return
        scope.launch {
            delay(1500)
            if (!recording()) afterDay.value = true
        }
    }

    /**
     * Launch, foreground, background, a day started or ended, friends changed: bring the state up to date and
     * (re)schedule or cancel the notification.
     */
    fun refresh() {
        save(policy.update(_state.value, count(), Time.now()))
        reschedule()
    }

    private fun reschedule() {
        val wm = WorkManager.getInstance(context)
        val at = if (forced) null else policy.nextNotification(_state.value, count(), recording(), demo(), Time.now())
        if (at == null) {
            if (_state.value.pendingAt != null) {
                wm.cancelUniqueWork(WORK)
                save(policy.scheduled(_state.value, null))
                Diag.log("friend_nudge", "notification_cancelled", mapOf("recording" to recording()))
            }
            return
        }
        val pending = _state.value.pendingAt
        if (pending != null && kotlin.math.abs(pending - at) < 60) return
        // Without permission it isn't scheduled; Android asks for it with location, when recording starts.
        if (!canNotify()) return
        val delayMs = ((at - Time.now()) * 1000).toLong().coerceAtLeast(60_000)
        wm.enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE,
            // Battery: one short job at the evening time, at most once a week; no location, no network, and
            // skipped on low battery (Android has no OS-held scheduled notification like iOS).
            OneTimeWorkRequestBuilder<FriendNudgeWorker>().setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setConstraints(androidx.work.Constraints.Builder().setRequiresBatteryNotLow(true).build()).build())
        save(policy.scheduled(_state.value, at))
        Diag.log("friend_nudge", "notification_scheduled", mapOf("inHours" to ((at - Time.now()) / 3600).toInt(),
            "n" to _state.value.notifications + 1))
    }

    /** The worker woke up: post the notification if it's still due (not recording, still no friends). */
    fun deliverIfDue() {
        val now = Time.now()
        val s = _state.value
        if (policy.dueNow(s, count(), recording(), demo(), now) && canNotify()) {
            notify(policy.notificationCopy(s.notifications, speech()))
            save(policy.notified(s, now))
            Diag.log("friend_nudge", "notification_shown", mapOf("n" to s.notifications + 1))
        } else {
            // Not sent (recording, a friend arrived, too late): forget it, the next one is worked out below.
            save(policy.scheduled(s, null))
        }
        refresh()
    }

    /** The notification was tapped (MainActivity goes to Friends). */
    fun opened() {
        Diag.log("friend_nudge", "notification_open", mapOf("friends" to count()))
    }

    private fun canNotify() = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun notify(copy: FriendNudgeCopy) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, speech().t("Friends", "Prieteni"), NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = PendingIntent.getActivity(context, 31,
            Intent(context, MainActivity::class.java).putExtra(EXTRA_OPEN, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        nm.notify(NOTIFICATION, NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_ski)
            .setContentTitle(copy.title).setContentText(copy.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(copy.text))
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setContentIntent(open).setAutoCancel(true)
            .build())
    }

    private fun save(s: FriendNudgeState) {
        if (s == _state.value) return
        _state.value = s
        prefs.edit().putString("state", s.encode()).apply()
    }

    companion object {
        const val EXTRA_OPEN = "pistio.friendNudge"
        private const val CHANNEL = "friends-nudge"
        private const val NOTIFICATION = 43
        private const val WORK = "friend-nudge"
    }
}

class FriendNudgeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as PistioApplication).container
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { runCatching { container.friendNudge.deliverIfDue() } }
        return Result.success()
    }
}
