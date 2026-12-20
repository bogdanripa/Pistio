package app.pistio.android.data

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.pistio.android.MainActivity
import app.pistio.android.PistioApplication
import app.pistio.android.R
import app.pistio.core.Coordinate
import app.pistio.core.PistioJson
import app.pistio.core.map.ResortInfo
import app.pistio.core.presence.LocationMode
import app.pistio.core.presence.NudgeKind
import app.pistio.core.presence.PresenceDecision
import app.pistio.core.presence.PresenceMemory
import app.pistio.core.presence.PresencePolicy
import app.pistio.core.presence.PresenceSample
import app.pistio.core.presence.PresenceZone
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.tasks.await
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * Knows roughly where the skier is without draining the battery, so it can say
 * "Skiing at Campiglio? Start recording" on the mornings they forget to open the app.
 *
 * - Far from any ski area: one coarse fix every 6 hours (WorkManager), plus geofences that wake us on approach.
 * - Within 40 km: a coarse fix every 15 minutes.
 * - At a ski area in skiing hours: every 15 minutes (Android's floor for background work) and the
 *   "at" geofence's entry; the nudge fires on leaving the hotel, moving, climbing or arriving.
 * - Recording: the foreground service already has continuous precise GPS; we only watch for the
 *   end of the day to offer "Finish and save".
 *
 * Needs "Allow all the time" location; without it nothing runs and the toggle in More explains why.
 */
class PresenceManager(private val context: Context) {
    private val prefs = context.getSharedPreferences("presence", Context.MODE_PRIVATE)

    val hasBackgroundPermission: Boolean get() =
        granted(Manifest.permission.ACCESS_COARSE_LOCATION) &&
            (Build.VERSION.SDK_INT < 29 || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION))

    private fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    private val container get() = (context.applicationContext as PistioApplication).container

    private val known get() = (ResortInfo.presets + container.resorts.downloaded.value).distinctBy { it.id }

    /** Known areas plus every ski area in the world near [here] (bundled catalog): a first visit still gets "Welcome to …". */
    fun policy(here: Coordinate? = memory.last?.coordinate): PresencePolicy =
        PresencePolicy(here?.let { catalog.around(it, known, 60_000.0) + catalog.nearest(it, 10) }?.distinctBy { it.id } ?: known)

    private val catalog get() = SkiAreas.catalog(context)

    var memory: PresenceMemory
        get() = prefs.getString("memory", null)?.let { runCatching { PistioJson.decodePresence(it) }.getOrNull() } ?: PresenceMemory()
        set(v) { prefs.edit().putString("memory", PistioJson.encodePresence(v)).apply() }

    /** Re-arms geofences and the periodic check to match the setting, permission and last known zone. */
    fun refresh() { runCatching { rearm() } }

    private fun rearm() {
        val on = ENABLED && container.settings.current.skiDayReminders && hasBackgroundPermission
        val wm = WorkManager.getInstance(context)
        if (!on) {
            wm.cancelUniqueWork(PERIODIC)
            runCatching { LocationServices.getGeofencingClient(context).removeGeofences(geofenceIntent()) }
            return
        }
        armGeofences()
        schedule(lastMode())
    }

    private fun lastMode(): LocationMode {
        val last = memory.last ?: return LocationMode.OCCASIONAL
        return when (policy().zoneOf(last.coordinate).first) {
            PresenceZone.FAR -> LocationMode.OCCASIONAL
            else -> LocationMode.NEAR
        }
    }

    fun schedule(mode: LocationMode) {
        val minutes = (mode.intervalSeconds / 60).coerceAtLeast(15)
        val request = PeriodicWorkRequestBuilder<PresenceWorker>(minutes, TimeUnit.MINUTES).addTag(mode.name).build()
        val wm = WorkManager.getInstance(context)
        // Only replace the schedule when the cadence changes, so a 6-hour timer isn't reset every refresh.
        val current = runCatching { wm.getWorkInfosForUniqueWork(PERIODIC).get() }.getOrNull()
            ?.firstOrNull { !it.state.isFinished }
        if (current != null && mode.name in current.tags) return
        wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** Check right now (geofence entry, boot). */
    fun checkSoon() {
        WorkManager.getInstance(context).enqueueUniqueWork(ONCE, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<PresenceWorker>().build())
    }

    @SuppressLint("MissingPermission")
    private fun armGeofences() {
        if (!hasBackgroundPermission) return
        // Android allows 100 geofences per app; two per ski area, nearest first.
        val here = memory.last?.coordinate
        val regions = policy().regions().sortedBy { r -> here?.distanceTo(r.center) ?: 0.0 }.take(100)
        if (regions.isEmpty()) return
        val fences = regions.map { r ->
            Geofence.Builder().setRequestId(r.id)
                .setCircularRegion(r.center.latitude, r.center.longitude, r.radius.toFloat().coerceAtMost(100_000f))
                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER)
                .setNotificationResponsiveness(5 * 60_000)
                .build()
        }
        val request = GeofencingRequest.Builder().setInitialTrigger(0).addGeofences(fences).build()
        runCatching { LocationServices.getGeofencingClient(context).addGeofences(request, geofenceIntent()) }
    }

    private fun geofenceIntent(): PendingIntent = PendingIntent.getBroadcast(context, 10,
        Intent(context, PresenceReceiver::class.java).setAction(ACTION_GEOFENCE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)

    /** One background check: where am I, what should I do, and how often should I look next. */
    @SuppressLint("MissingPermission")
    suspend fun check(): PresenceDecision? {
        if (!hasBackgroundPermission) return null
        val recording = container.tracker.state.value.isRecording
        val priority = if (recording) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY
        val location = runCatching {
            LocationServices.getFusedLocationProviderClient(context)
                .getCurrentLocation(CurrentLocationRequest.Builder().setPriority(priority).setMaxUpdateAgeMillis(5 * 60_000).build(), null)
                .await()
        }.getOrNull() ?: return null
        val sample = PresenceSample(location.time / 1000.0, Coordinate(location.latitude, location.longitude),
            if (location.hasAltitude()) location.altitude else null, if (location.hasSpeed()) location.speed.toDouble() else null)
        val decision = policy(sample.coordinate).decide(sample, memory, recording, LocalTime.now().hour, LocalDate.now().toString(),
            container.speech(), container.settings.current.skiDayReminders)
        memory = decision.memory
        decision.nudge?.let { n ->
            // Arrived: get the ski area's map ready before they open the app.
            if (n.kind != NudgeKind.FINISH) decision.resort?.let { container.autoResort.open(it) }
            // "Welcome to Sinaia" is an arrival notice: More > Notifications can turn it off (start reminders stay).
            val arrival = container.notificationSettings.current.value.arrival
            if (n.kind != NudgeKind.WELCOME || arrival) notify(n.kind, n.title, n.text)
            // "Bogdan is also skiing here": a second notification, from POST /api/arrival (5 s at most; nothing offline).
            if (n.kind != NudgeKind.FINISH) decision.resort?.let { announceFriendsHere(it, sample.coordinate) }
        }
        schedule(decision.mode)
        return decision
    }

    /**
     * Arrived at [r] (the background check, or the app opening an area because you got there): "Bogdan is also
     * skiing here", a separate notification from POST /api/arrival (5 s at most; nothing offline). Once per area a day.
     */
    suspend fun announceFriendsHere(r: app.pistio.core.map.ResortInfo, at: Coordinate) {
        if (!container.notificationSettings.current.value.arrival || !container.settings.current.shareLiveLocation) return
        val p = context.getSharedPreferences("arrivalAnnounced", Context.MODE_PRIVATE)
        val key = r.id + "|" + LocalDate.now()
        if (p.getBoolean(key, false)) return
        val skiing = runCatching {
            kotlinx.coroutines.withTimeout(5_000) { container.server.arrival(r.id, at) }
        }.getOrNull() ?: return
        p.edit().clear().putBoolean(key, true).apply()
        app.pistio.core.presence.friendsSkiingNudge(skiing.map { app.pistio.core.social.FriendsSkiing.firstName(it.name) }, r, container.speech())
            ?.let { notify(it.kind, it.title, it.text, skiing.first().id) }
    }

    fun notTodayPressed() {
        memory = policy().quietToday(memory, LocalDate.now().toString())
        cancelNotification()
    }

    fun cancelNotification() {
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION)
    }

    /** Started from the watch while the phone app is in the background: one tap opens the app and starts. */
    fun askToStart() {
        val sp = container.speech()
        notify(NudgeKind.START, sp.t("Start your ski day?", "Pornești ziua de schi?"),
            sp.t("Tap to start recording on your phone.", "Atinge ca să pornești înregistrarea pe telefon."))
    }

    private fun notify(kind: NudgeKind, title: String, text: String, friendId: String? = null) {
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) return
        val nm = context.getSystemService(NotificationManager::class.java)
        val sp = container.speech()
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, sp.t("Ski day reminders", "Mementouri pentru ziua de schi"),
                NotificationManager.IMPORTANCE_DEFAULT))
        }
        fun open(extra: String, code: Int) = PendingIntent.getActivity(context, code,
            Intent(context, MainActivity::class.java).putExtra(extra, true).apply { friendId?.let { putExtra(EXTRA_SHOW_FRIEND, it) } }
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        fun broadcast(action: String, code: Int) = PendingIntent.getBroadcast(context, code,
            Intent(context, PresenceReceiver::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_ski)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
        when (kind) {
            NudgeKind.START -> b.setContentIntent(open(EXTRA_START, 1))
                .addAction(0, sp.t("Start", "Pornește"), open(EXTRA_START, 2))
                .addAction(0, sp.t("Not today", "Nu azi"), broadcast(ACTION_NOT_TODAY, 3))
            NudgeKind.WELCOME -> b.setContentIntent(open(EXTRA_WELCOME, 7))
            NudgeKind.FRIENDS -> b.setContentIntent(open(EXTRA_WELCOME, 8))
            NudgeKind.FINISH -> b.setContentIntent(open(EXTRA_FINISH, 4))
                .addAction(0, sp.t("Finish", "Închei"), open(EXTRA_FINISH, 5))
                .addAction(0, sp.t("Keep going", "Continui"), broadcast(ACTION_DISMISS, 6))
        }
        nm.notify(if (kind == NudgeKind.FRIENDS) NOTIFICATION + 1 else NOTIFICATION, b.build())
    }

    companion object {
        const val EXTRA_START = "pistio.start"
        const val EXTRA_FINISH = "pistio.finish"
        const val EXTRA_WELCOME = "pistio.welcome"
        /** "Bogdan is also skiing here" tapped: the map, on him. */
        const val EXTRA_SHOW_FRIEND = "pistio.showFriend"
        const val ACTION_GEOFENCE = "app.pistio.GEOFENCE"
        const val ACTION_NOT_TODAY = "app.pistio.NOT_TODAY"
        const val ACTION_DISMISS = "app.pistio.DISMISS"
        /**
         * Automatic ski-day reminders need "Allow all the time" location (geofences and periodic checks).
         * Off for the first Play release, which ships without background location; recording and
         * navigation with the screen off use the foreground service and don't need it.
         */
        const val ENABLED = false
        private const val CHANNEL = "reminders"
        private const val NOTIFICATION = 42
        private const val PERIODIC = "presence"
        private const val ONCE = "presence-now"
    }
}

class PresenceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val presence = (applicationContext as PistioApplication).container.presence
        runCatching { presence.check() }
        return Result.success()
    }
}

class PresenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val presence = (context.applicationContext as PistioApplication).container.presence
        when (intent.action) {
            PresenceManager.ACTION_GEOFENCE -> presence.checkSoon()
            PresenceManager.ACTION_NOT_TODAY -> presence.notTodayPressed()
            PresenceManager.ACTION_DISMISS -> presence.cancelNotification()
        }
    }
}

class PresenceBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        (context.applicationContext as PistioApplication).container.presence.refresh()
    }
}
