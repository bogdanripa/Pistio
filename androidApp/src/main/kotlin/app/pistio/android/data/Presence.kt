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
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.pistio.android.Diag
import app.pistio.android.MainActivity
import app.pistio.android.PistioApplication
import app.pistio.android.R
import app.pistio.core.Coordinate
import app.pistio.core.PistioJson
import app.pistio.core.TrackPoint
import app.pistio.core.map.ResortInfo
import app.pistio.core.presence.NudgeKind
import app.pistio.core.presence.PresenceDecision
import app.pistio.core.presence.PresenceMemory
import app.pistio.core.presence.PresencePolicy
import app.pistio.core.presence.PresenceSample
import app.pistio.core.presence.PresenceZone
import app.pistio.core.presence.SkiStartDetector
import app.pistio.core.presence.LiftBases
import app.pistio.core.presence.Stays
import app.pistio.core.presence.stayArea
import kotlinx.coroutines.flow.first
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Knows roughly where the skier is without draining the battery, and starts the ski day by itself (iPhone parity,
 * see Pistio/Services/PresenceMonitor.swift). Needs "Allow all the time" location; without it nothing here runs and
 * the app works as before (START by hand, arrival noticed when the app is opened).
 *
 * - Away from the slopes ("away"): no location requests at all. Geofences (Play services) around the nearest
 *   20 ski areas wake us on arrival, one 30 km "moved away" geofence re-picks those 20 after a long drive, and
 *   WorkManager takes ONE network-grade fix every ~6 h (battery not low) as a safety net.
 * - At a ski area in skiing hours (7-15), day not started, automatic start on ("fences"): still no location requests.
 *   Geofences around up to 20 lift bases ([LiftBases], 150 m) wake us when the skier gets to one or leaves it.
 * - A lift-base transition ("burst"): precise GPS for at most 5 minutes in a short foreground service, ending as soon
 *   as [SkiStartDetector] sees a lift ride or a run; then the day starts: "Started your ski day at X" with Undo.
 *   Nothing seen: back to the fences. The same fence and transition again within 10 minutes: no new burst.
 * - Recording: the foreground service's precise GPS ([LocationTracker]); auto-pause is its own. Leaving the ski area
 *   stops and saves a day that started by itself ("Saved your ski day").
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

    private val settings get() = container.settings.current

    /** OS access and user choices only. No fix or geofence registration required. */
    fun logAccess() {
        val notifications = runCatching {
            if (context.getSystemService(NotificationManager::class.java).areNotificationsEnabled())
                "granted" else "not_granted"
        }.getOrDefault("unknown")
        Diag.log("presence", "access", mapOf(
            "background" to if (hasBackgroundPermission) "granted" else "not_granted",
            "notifications" to notifications, "monitoring" to monitoring,
            "autoStart" to settings.autoStartDay, "reminders" to settings.skiDayReminders,
            "arrival" to container.notificationSettings.current.value.arrival
        ))
    }

    /** Background monitoring runs: "Allow all the time" and automatic start (or the reminders) on. */
    val monitoring: Boolean get() = hasBackgroundPermission && (settings.autoStartDay || settings.skiDayReminders)

    private fun today() = LocalDate.now().toString()

    private var autoStartedDay: String?
        get() = prefs.getString("autoStartedDay", null)
        set(v) { prefs.edit().putString("autoStartedDay", v).apply() }

    /** away | fences | burst | recording: what the phone is asked for now. Logged on every change. */
    private fun setMode(mode: String, reason: String) {
        val old = prefs.getString("mode", "away")
        if (old == mode) return
        prefs.edit().putString("mode", mode).apply()
        Diag.log("presence", "watch_mode", mapOf("mode" to mode, "from" to old, "reason" to reason))
    }

    // ---------------------------------------------------------------- arming

    /** Re-arms geofences and the 6-hour check to match the settings, the permission and where we last were. */
    fun refresh(reason: String = "app") {
        runCatching { rearm(reason) }.onFailure { Diag.error("presence", "refresh_failed", it, mapOf("reason" to reason)) }
    }

    private fun rearm(reason: String) {
        val wm = WorkManager.getInstance(context)
        cleanupStale()
        if (!monitoring) {
            if (prefs.getBoolean("armed", false) || liftArea != null) {
                wm.cancelUniqueWork(PERIODIC)
                runCatching { LocationServices.getGeofencingClient(context).removeGeofences(geofenceIntent()) }
                prefs.edit().putBoolean("armed", false).apply()
            }
            disarmLiftFences("off")
            Diag.log("presence", "refresh", mapOf("reason" to reason, "on" to false, "background" to hasBackgroundPermission,
                "autoStart" to settings.autoStartDay))
            return
        }
        wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<PresenceWorker>(6, TimeUnit.HOURS).addTag("periodic")
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build())
        val here = memory.last?.coordinate
        val center = armedCenter()
        val stale = System.currentTimeMillis() - prefs.getLong("armedAtMs", 0) > 24 * 3600_000L
        val moved = here != null && (center == null || center.distanceTo(here) > moveLimit)
        val rearm = !prefs.getBoolean("armed", false) || stale || moved || reason == "boot" || reason == "updated" || reason == "permission"
        // Several screens notice a permission change at once: one arming is enough.
        val justArmed = System.currentTimeMillis() - prefs.getLong("armedAtMs", 0) < 30_000 && prefs.getBoolean("armed", false)
        if (rearm && !justArmed) armGeofences(here, reason)
        if (!settings.autoStartDay && liftArea != null) disarmLiftFences("off")
        Diag.log("presence", "refresh", mapOf("reason" to reason, "on" to true, "rearmed" to rearm, "mode" to prefs.getString("mode", "away")))
    }

    /** At (or close to) a ski area at the last check. */
    private var staying: Boolean
        get() = prefs.getBoolean("staying", false)
        set(v) { prefs.edit().putBoolean("staying", v).apply() }

    /** Moved this far (m) from where the geofences were armed: armed again around here. Inside the "moved away" circle. */
    private val moveLimit: Double get() = if (staying) 8_000.0 else 15_000.0

    private fun armedCenter(): Coordinate? = if (!prefs.contains("armedLat")) null
        else Coordinate(prefs.getFloat("armedLat", 0f).toDouble(), prefs.getFloat("armedLon", 0f).toDouble())

    /** The nearest 20 ski areas ("at" circles, ENTER) and one 30 km "moved away" circle around [here] (EXIT). */
    @SuppressLint("MissingPermission")
    private fun armGeofences(here: Coordinate?, reason: String) {
        if (!hasBackgroundPermission) return
        val areas = (here?.let { catalog.around(it, known, 0.0) + catalog.nearest(it, 20) } ?: known).distinctBy { it.id }
        val regions = PresencePolicy(areas).regions().filter { it.zone == PresenceZone.AT_RESORT }
            .sortedBy { r -> here?.distanceTo(r.center) ?: 0.0 }.take(MAX_AREAS)
        val fences = regions.map { r ->
            Geofence.Builder().setRequestId(r.id)
                .setCircularRegion(r.center.latitude, r.center.longitude, r.radius.toFloat().coerceIn(300f, 60_000f))
                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER)
                .setNotificationResponsiveness(5 * 60_000)
                .build()
        }.toMutableList()
        if (here != null) fences += Geofence.Builder().setRequestId(MOVED)
            .setCircularRegion(here.latitude, here.longitude, if (staying) Stays.LEAVE_RADIUS_M.toFloat() else MOVED_RADIUS)
            .setExpirationDuration(Geofence.NEVER_EXPIRE)
            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_EXIT)
            .setNotificationResponsiveness(10 * 60_000)
            .build()
        if (fences.isEmpty()) return
        val client = LocationServices.getGeofencingClient(context)
        val request = GeofencingRequest.Builder().setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER).addGeofences(fences).build()
        val nearestKm = regions.firstOrNull()?.let { r -> here?.let { ((it.distanceTo(r.center) - r.radius).coerceAtLeast(0.0) / 1000).roundToInt() } }
        // Marked at once: several screens may ask within the same second (permission granted).
        prefs.edit().putLong("armedAtMs", System.currentTimeMillis()).putBoolean("armed", true).apply()
        client.removeGeofences(geofenceIntent()).continueWithTask { client.addGeofences(request, geofenceIntent()) }
            .addOnSuccessListener {
                prefs.edit().putBoolean("armed", true).putLong("armedAtMs", System.currentTimeMillis()).apply {
                    if (here != null) putFloat("armedLat", here.latitude.toFloat()).putFloat("armedLon", here.longitude.toFloat())
                }.apply()
                Diag.log("presence", "armed", mapOf("regions" to regions.size, "moved" to (here != null), "reason" to reason, "nearestKm" to nearestKm))
            }
            .addOnFailureListener { e -> prefs.edit().putBoolean("armed", false).apply(); Diag.log("presence", "arm_failed", mapOf("reason" to reason, "error" to e.javaClass.simpleName, "code" to e.message?.take(40)), "error") }
    }

    private fun geofenceIntent(): PendingIntent = PendingIntent.getBroadcast(context, 10,
        Intent(context, PresenceReceiver::class.java).setAction(ACTION_GEOFENCE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)

    private fun watchIntent(): PendingIntent = PendingIntent.getBroadcast(context, 11,
        Intent(context, PresenceReceiver::class.java).setAction(ACTION_WATCH),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)

    // ---------------------------------------------------------------- events

    /** A geofence fired (Play services). Its triggering location is used when there is one: no extra fix. */
    suspend fun onGeofence(intent: Intent) {
        val ev = GeofencingEvent.fromIntent(intent) ?: return
        if (ev.hasError()) { Diag.log("presence", "geofence_error", mapOf("code" to ev.errorCode), "error"); return }
        val ids = ev.triggeringGeofences?.map { it.requestId }.orEmpty()
        val transition = when (ev.geofenceTransition) {
            Geofence.GEOFENCE_TRANSITION_ENTER -> "enter"
            Geofence.GEOFENCE_TRANSITION_EXIT -> "exit"
            else -> "dwell"
        }
        Diag.log("presence", "geofence", mapOf("transition" to transition, "n" to ids.size,
            "ids" to ids.joinToString(",") { it.substringBefore(':') }.take(200)))
        val loc = ev.triggeringLocation?.takeIf { System.currentTimeMillis() - it.time < 10 * 60_000 }
        val lift = ids.firstOrNull { it.startsWith(LiftBases.PREFIX) }
        if (lift != null) {
            if (ev.geofenceTransition != Geofence.GEOFENCE_TRANSITION_DWELL)
                withContext(Dispatchers.Main) { onLiftFence(transition, lift) }
            return
        }
        when {
            ev.geofenceTransition == Geofence.GEOFENCE_TRANSITION_EXIT && MOVED in ids -> check("moved_away", loc)
            ev.geofenceTransition == Geofence.GEOFENCE_TRANSITION_ENTER && ids.any { it != MOVED && it != STEP } -> check("geofence_enter", loc)
        }
    }

    /** One background check: where am I (one network-grade fix unless [given]), and what to do about it. */
    @SuppressLint("MissingPermission")
    suspend fun check(reason: String, given: Location? = null): PresenceDecision? {
        if (!hasBackgroundPermission && reason != "debug") { Diag.log("presence", "check_skipped", mapOf("reason" to reason, "why" to "no_background")); return null }
        val location = given ?: fix(DemoSwitch.coarse(), 5 * 60_000, 30_000, reason)
        if (location == null) { Diag.log("presence", "check_no_fix", mapOf("reason" to reason), "warn"); return null }
        return withContext(Dispatchers.Main) { handle(sample(location, null), reason) }
    }

    @SuppressLint("MissingPermission")
    private suspend fun fix(priority: Int, maxAgeMs: Long, durationMs: Long, reason: String): Location? {
        val client = LocationServices.getFusedLocationProviderClient(context)
        val l = runCatching {
            client.getCurrentLocation(CurrentLocationRequest.Builder().setPriority(priority).setMaxUpdateAgeMillis(if (DemoSwitch.emulatorGps()) 0 else maxAgeMs)
                .setDurationMillis(durationMs).build(), null).await()
        }.onFailure { Diag.log("presence", "fix_failed", mapOf("reason" to reason, "error" to it.javaClass.simpleName), "error") }.getOrNull()
            // Nothing new (Android often answers a closed app with nothing): the last known one, if recent enough. A
            // precise check only takes a fix as fresh as it asked for.
            ?: runCatching { client.lastLocation.await() }.getOrNull()?.takeIf {
                System.currentTimeMillis() - it.time < if (priority == Priority.PRIORITY_HIGH_ACCURACY) maxAgeMs else 30 * 60_000L
            }
        if (l != null) Diag.log("presence", "fix", mapOf("reason" to reason, "precise" to (priority == Priority.PRIORITY_HIGH_ACCURACY),
            "accuracyM" to l.accuracy.roundToInt(), "ageS" to ((System.currentTimeMillis() - l.time) / 1000)))
        return l
    }

    private fun sample(l: Location, altitude: Double?): PresenceSample = PresenceSample(l.time / 1000.0, Coordinate(l.latitude, l.longitude),
        altitude ?: if (l.hasAltitude()) l.altitude else null, if (l.hasSpeed()) l.speed.toDouble() else null)

    private var lastHandled = 0L

    /** Decides from one fix: arrival notices, lift fences, stopping a day that started by itself. Main thread. */
    fun handle(sample: PresenceSample, reason: String): PresenceDecision {
        lastHandled = System.currentTimeMillis()
        container.scope.launch { runCatching { container.stays.seen(sample.coordinate, sample.time) } }
        val day = today()
        val hour = hour()
        val recording = container.tracker.state.value.isRecording
        val before = memory.last?.coordinate
        val pol = policy(sample.coordinate)
        val decision = pol.decide(sample, memory, recording, hour, day, container.speech(), settings.skiDayReminders)
        memory = decision.memory
        val km = decision.resort?.let { (pol.distanceTo(it, sample.coordinate) / 1000).roundToInt() }
        Diag.log("presence", "check", mapOf("reason" to reason, "zone" to decision.zone.name.lowercase(), "area" to decision.resort?.id,
            "km" to km, "nudge" to decision.nudge?.kind?.name?.lowercase(), "recording" to recording))
        // Started by itself today and now well away from the ski area: stop and save, and say so.
        if (recording && autoStartedDay == day && decision.zone == PresenceZone.FAR) {
            autoStop("left_area")
            return decision
        }
        liftFences(decision, sample.coordinate, hour, day, reason)
        decision.nudge?.let { n ->
            // Arrived: get the ski area's map ready before they open the app.
            if (n.kind != NudgeKind.FINISH) decision.resort?.let { container.autoResort.open(it) }
            // "Welcome to Sinaia" is an arrival notice: More > Notifications can turn it off (start reminders stay).
            val arrival = container.notificationSettings.current.value.arrival
            if (n.kind != NudgeKind.WELCOME || arrival) notify(n.kind, n.title, n.text)
            Diag.log("presence", "nudge", mapOf("kind" to n.kind.name.lowercase(), "area" to n.resortId, "shown" to (n.kind != NudgeKind.WELCOME || arrival)))
            if (n.kind != NudgeKind.FINISH) decision.resort?.let { r -> container.scope.launch { announceFriendsHere(r, sample.coordinate) } }
        }
        // Re-pick the 20 nearest ski areas after a long move.
        // Staying at a ski area: a smaller "moved away" circle, so leaving ends the 7 AM briefing soon.
        val stay = container.notificationSettings.current.value.briefing && pol.stayArea(sample.coordinate, null) != null
        val changed = stay != staying
        staying = stay
        val center = armedCenter()
        if (monitoring && (changed || before == null || before.distanceTo(sample.coordinate) > moveLimit || center == null ||
                center.distanceTo(sample.coordinate) > moveLimit)) armGeofences(sample.coordinate, "moved")
        return decision
    }

    // ---------------------------------------------------------------- lift-base geofences, then a short burst

    private fun hour(): Int = hourOverride ?: LocalTime.now().hour

    /** Lift fences make sense: at the ski area, automatic start on, not recording, not started (or undone) today. Hours apart. */
    private fun liftFencesWanted(zone: PresenceZone, day: String): Boolean =
        settings.autoStartDay && hasBackgroundPermission && !container.tracker.state.value.isRecording &&
            zone == PresenceZone.AT_RESORT && autoStartedDay != day && memory.quietDay != day

    /** Area whose lift fences are armed (today), or null. */
    private val liftArea: String? get() = prefs.getString("liftArea", null)

    /** Lift-base fences armed now (0: none). For tests and logs. */
    val liftFenceCount: Int get() = if (liftArea != null) prefs.getInt("liftCount", 0) else 0

    /** Their ids (tests: the debug hook fires one of them). */
    val liftFenceIds: List<String> get() = if (liftArea != null) prefs.getString("liftIds", null).orEmpty().split(',').filter { it.isNotEmpty() } else emptyList()

    /** An arming in flight (the map may still be loading): no second one for the same area. */
    private var arming: String? = null

    /**
     * At the ski area in skiing hours, not recording, automatic start on: geofences around the lift bases (no location
     * requests of our own). Anything else: none. Before 7:00 at the area: one check at 7:00 arms them.
     */
    private fun liftFences(d: PresenceDecision, near: Coordinate, hour: Int, day: String, reason: String) {
        val base = liftFencesWanted(d.zone, day)
        val wanted = base && hour in START_HOURS
        val r = d.resort
        when {
            wanted && r != null && (liftArea != r.id || prefs.getString("liftDay", null) != day) -> armLiftFences(r, near, reason)
            !wanted && liftArea != null -> disarmLiftFences(when {
                container.tracker.state.value.isRecording -> "recording"
                d.zone != PresenceZone.AT_RESORT -> "left_area"
                hour !in START_HOURS -> "hours"
                memory.quietDay == day -> "not_today"
                autoStartedDay == day -> "auto_started"
                else -> "not_wanted"
            })
        }
        if (base && hour < START_HOURS.first) morningCheck()
    }

    /** One background check (a network fix) just after 7:00, when the lift fences may be armed. */
    private fun morningCheck() {
        val now = java.time.LocalDateTime.now()
        val at = now.toLocalDate().atTime(START_HOURS.first, 1)
        val delay = java.time.Duration.between(now, at).toMillis().coerceAtLeast(0)
        WorkManager.getInstance(context).enqueueUniqueWork(MORNING, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<PresenceWorker>().addTag("morning").setInitialDelay(delay, TimeUnit.MILLISECONDS).build())
    }

    private fun armLiftFences(r: ResortInfo, near: Coordinate, reason: String) {
        if (arming == r.id) return
        arming = r.id
        container.scope.launch {
            try {
                // The open map if it's this area, else the phone's copy; else wait a little for the one an arrival opens.
                val map = container.mapState.value?.first?.takeIf { it.id == r.id } ?: container.resorts.cached(r.id, r.name)
                    ?: withTimeoutOrNull(120_000) { container.mapState.first { it?.first?.id == r.id } }?.first
                if (map == null) {
                    Diag.log("presence", "lift_fences", mapOf("count" to 0, "area" to r.id, "why" to "no_map"))
                    return@launch
                }
                val day = today()
                // Things may have changed while the map loaded.
                if (container.tracker.state.value.isRecording || memory.quietDay == day || autoStartedDay == day || !settings.autoStartDay) return@launch
                addLiftFences(r, map, near, reason)
            } catch (e: Exception) {
                Diag.error("presence", "lift_fences_failed", e, mapOf("area" to r.id))
            } finally { arming = null }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun addLiftFences(r: ResortInfo, map: app.pistio.core.map.ResortMap, near: Coordinate, reason: String) {
        if (!hasBackgroundPermission) return
        val bases = LiftBases.of(map, near, MAX_LIFT_FENCES)
        if (bases.isEmpty()) { Diag.log("presence", "lift_fences", mapOf("count" to 0, "area" to r.id, "why" to "no_lifts")); return }
        // They end by themselves when skiing hours do, even if nothing takes them down.
        val now = java.time.LocalDateTime.now()
        val until = java.time.Duration.between(now, now.toLocalDate().atTime(START_HOURS.last + 1, 0)).toMillis().coerceAtLeast(30 * 60_000L)
        val fences = bases.map { b ->
            Geofence.Builder().setRequestId(b.id)
                .setCircularRegion(b.center.latitude, b.center.longitude, LiftBases.RADIUS_METRES.toFloat())
                .setExpirationDuration(until)
                .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
                // Up to a minute late is fine (a lift ride takes longer) and lets Play services save power.
                .setNotificationResponsiveness(60_000)
                .build()
        }
        val client = LocationServices.getGeofencingClient(context)
        runCatching { client.removeGeofences(liftIntent()).await() }
        // Standing at a lift base already when they're armed counts as arriving there (INITIAL_TRIGGER_ENTER).
        val request = GeofencingRequest.Builder().setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER).addGeofences(fences).build()
        runCatching { client.addGeofences(request, liftIntent()).await() }
            .onSuccess {
                prefs.edit().putString("liftArea", r.id).putString("liftDay", today()).putInt("liftCount", fences.size)
                    .putString("liftIds", bases.joinToString(",") { it.id }).apply()
                cooldowns.edit().clear().apply()
                Diag.log("presence", "lift_fences", mapOf("count" to fences.size, "area" to r.id, "reason" to reason,
                    "main" to bases.count { it.main }))
                if (burst == null && !container.tracker.state.value.isRecording) setMode("fences", reason)
            }
            .onFailure { e -> Diag.log("presence", "lift_fences_failed", mapOf("area" to r.id, "error" to e.javaClass.simpleName, "code" to e.message?.take(40)), "error") }
    }

    /** Takes the lift fences down (only those: the ski-area circles and any recording are left alone). */
    fun disarmLiftFences(why: String) {
        val area = liftArea
        runCatching { LocationServices.getGeofencingClient(context).removeGeofences(liftIntent()) }
        if (area == null) return
        prefs.edit().remove("liftArea").remove("liftDay").remove("liftCount").remove("liftIds").apply()
        Diag.log("presence", "lift_fences_off", mapOf("area" to area, "reason" to why))
        if (burst == null && !container.tracker.state.value.isRecording) setMode("away", why)
    }

    private fun liftIntent(): PendingIntent = PendingIntent.getBroadcast(context, 13,
        Intent(context, PresenceReceiver::class.java).setAction(ACTION_LIFT_FENCE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)

    private val cooldowns get() = context.getSharedPreferences("liftCooldown", Context.MODE_PRIVATE)

    /**
     * The same fence and the same transition within 10 minutes: no new burst (a fence's edge flapping). Arriving
     * at a lift (ENTER) and riding away from it (EXIT) are different: after a long queue, riding up still counts.
     */
    private fun cooling(fence: String, transition: String): Boolean =
        System.currentTimeMillis() - cooldowns.getLong("$fence|$transition", 0) < COOLDOWN_MS

    private class Burst(val reason: String, val fence: String) {
        val since = System.currentTimeMillis()
        val detector = SkiStartDetector()
        var fixes = 0
        var job: kotlinx.coroutines.Job? = null
    }

    /** The short precise check after a lift-base transition (main thread). */
    private var burst: Burst? = null
    val bursting: Boolean get() = burst != null

    /**
     * Got to (ENTER) or left (EXIT) a lift base: unless it's not the time, a short precise burst (≤ 5 min) looks for a
     * lift ride or a run. Main thread; also what the debug hook calls.
     */
    fun onLiftFence(transition: String, fence: String) {
        val day = today()
        val skip = when {
            container.tracker.state.value.isRecording -> "recording"
            !settings.autoStartDay || !hasBackgroundPermission -> "off"
            autoStartedDay == day || memory.quietDay == day -> "not_today"
            hour() !in START_HOURS -> "hours"
            burst != null -> "running"
            cooling(fence, transition) -> "cooldown"
            else -> null
        }
        if (skip != null) {
            Diag.log("presence", "burst_skip", mapOf("reason" to transition, "fence" to fence.removePrefix(LiftBases.PREFIX), "why" to skip))
            if (skip == "recording" || skip == "off" || skip == "not_today" || skip == "hours") disarmLiftFences(skip)
            return
        }
        cooldowns.edit().putLong("$fence|$transition", System.currentTimeMillis()).apply()
        val b = Burst(transition, fence)
        burst = b
        setMode("burst", transition)
        Diag.log("presence", "burst_start", mapOf("reason" to transition, "fence" to fence.removePrefix(LiftBases.PREFIX)))
        // A geofence transition lets a background app start a foreground service (Android 12+): the burst runs in
        // one, as the system throttles a background app's location to a few fixes an hour.
        val started = runCatching { BurstService.start(context) }
        if (started.isFailure) { burstRefused(started.exceptionOrNull()); return }
        b.job = container.scope.launch {
            kotlinx.coroutines.delay(burstTimeoutMs)
            if (burst === b) endBurst("timeout")
        }
    }

    /** Android didn't let the burst's service start: no burst, the "Skiing? Start" nudge instead (once a day). */
    fun burstRefused(e: Throwable?) {
        Diag.log("presence", "burst_refused", mapOf("error" to e?.javaClass?.simpleName), "warn")
        val b = burst ?: return
        burst = null
        b.job?.cancel()
        runCatching { BurstService.stop(context) }
        val day = today()
        if (memory.nudgedDay != day && !container.tracker.state.value.isRecording) {
            memory = memory.copy(nudgedDay = day)
            val sp = container.speech()
            val r = burstArea()
            notify(NudgeKind.START, r?.let { sp.t("Skiing at ${it.name}?", "Schiezi la ${it.name}?") } ?: sp.t("Skiing?", "Schiezi?"),
                sp.t("Looks like you're at the lifts. Tap Start to record your day.", "Se pare că ești la teleschi. Atinge Pornește ca să înregistrezi ziua."))
        }
        setMode(if (liftArea != null) "fences" else "away", "burst_refused")
    }

    private fun burstArea(): ResortInfo? {
        val c = memory.last?.coordinate
        val id = liftArea
        return (c?.let { policy(it).zoneOf(it).second }) ?: id?.let { i -> (known + (c?.let { catalog.nearest(it, 10) } ?: emptyList())).firstOrNull { it.id == i } }
    }

    /** Precise fixes during a burst (main thread): the detector decides; a lift ride or a run starts the day. */
    fun onBurstFixes(locations: List<Location>) {
        val b = burst ?: return
        var newest: PresenceSample? = null
        try {
        for (l in locations.sortedBy { it.time }) {
            if (!l.hasAccuracy() || l.accuracy > 50f || l.time < b.since - 60_000) continue
            val alt = if (l.hasAltitude() && (Build.VERSION.SDK_INT < 26 || (l.hasVerticalAccuracy() && l.verticalAccuracyMeters < 30))) l.altitude else null
            b.fixes++
            val s = sample(l, null).copy(altitude = alt)
            newest = s
            val sign = b.detector.add(s)
            if (sign != SkiStartDetector.Sign.NONE) {
                val c = s.coordinate
                val resort = policy(c).zoneOf(c).second ?: burstArea()
                Diag.log("presence", "detector", mapOf("sign" to sign.name.lowercase(), "src" to "burst", "accuracyM" to l.accuracy.roundToInt()))
                // The burst ends first (starting the recording ends any burst as "none"), but its service stops only
                // after the recording service has started: that one starts while the burst's is in the foreground.
                endBurst(sign.name.lowercase(), stopService = false)
                autoStart(resort, sign.name.lowercase())
                runCatching { BurstService.stop(context) }
                return
            }
        }
        } finally {
            // Where I was last seen, once per batch (not a write per fix).
            newest?.let { n -> memory = memory.copy(last = n) }
        }
    }

    /** The burst ends: lift | run (the day started) | none (started by hand, not today) | timeout. */
    private fun endBurst(result: String, stopService: Boolean = true) {
        val b = burst ?: return
        burst = null
        b.job?.cancel()
        Diag.log("presence", "burst_end", mapOf("result" to result, "reason" to b.reason, "fence" to b.fence.removePrefix(LiftBases.PREFIX),
            "fixes" to b.fixes, "s" to ((System.currentTimeMillis() - b.since) / 1000)))
        if (stopService) runCatching { BurstService.stop(context) }
        if (!container.tracker.state.value.isRecording) setMode(if (liftArea != null) "fences" else "away", "burst_$result")
    }

    /**
     * At launch: what an earlier run (or an older build) left behind. Builds ≤ 32 watched at the ski area with
     * low-power updates and a "step" geofence: removed. Lift fences from another day (or now unwanted): removed.
     * Never anything of a recording: the recording service restores itself from its checkpoint.
     */
    private fun cleanupStale() {
        if (!prefs.getBoolean("legacyCleaned", false) || prefs.getLong("watchSince", 0) != 0L) {
            runCatching { LocationServices.getFusedLocationProviderClient(context).removeLocationUpdates(watchIntent()) }
            runCatching { LocationServices.getGeofencingClient(context).removeGeofences(listOf(STEP)) }
            prefs.edit().remove("watchSince").remove("samples").remove("stepLat").remove("stepLon").remove("watchArea")
                .putBoolean("legacyCleaned", true).apply()
        }
        val area = liftArea ?: return
        val why = when {
            prefs.getString("liftDay", null) != today() -> "stale_day"
            container.tracker.state.value.isRecording -> "recording"
            !settings.autoStartDay || !hasBackgroundPermission -> "off"
            memory.quietDay == today() || autoStartedDay == today() -> "not_today"
            else -> null
        } ?: return
        Diag.log("presence", "cleanup", mapOf("area" to area, "why" to why))
        disarmLiftFences(why)
    }

    /** A legacy fix (builds ≤ 32 asked for low-power fixes at the ski area): those updates are removed. */
    fun onWatchFixes() {
        runCatching { LocationServices.getFusedLocationProviderClient(context).removeLocationUpdates(watchIntent()) }
        Diag.log("presence", "legacy_watch_removed")
    }

    /**
     * The app went to the background (ProcessLifecycleOwner ON_STOP): which location requests and foreground services
     * are still on, and why. A request with no day recording, no burst, no route guidance or regrouping is a bug.
     */
    fun logBgState() {
        val t = container.tracker
        val recording = t.state.value.isRecording
        val bursting = burst != null
        val updating = LocationUse.updating
        val fgs = LocationUse.fgs
        val allowed = recording || bursting || t.isNavigating || t.isRegrouping
        val reason = when {
            recording -> "recording"
            bursting -> "burst"
            t.isNavigating -> "navigating"
            t.isRegrouping -> "regrouping"
            else -> LocationUse.names().joinToString(",").ifEmpty { "none" }
        }
        val data = mapOf("updating" to updating, "fgs" to fgs, "recording" to recording, "burst" to bursting, "reason" to reason,
            "liftFences" to liftFenceCount)
        val bad = (updating || fgs) && !allowed
        Diag.log("location", "bg_state", data + mapOf("using" to LocationUse.names().joinToString(",")),
            if (bad) (if (app.pistio.android.BuildConfig.DEBUG) "error" else "warn") else "info")
        if (app.pistio.android.BuildConfig.DEBUG) LocationUse.lastBgState = data
    }

    /** Starts the day by itself. Android may not let a closed app start the GPS service: then it asks instead. */
    private fun autoStart(resort: ResortInfo?, sign: String) {
        val day = today()
        val sp = container.speech()
        val ok = container.tracker.startRecordingFromBackground()
        Diag.log("presence", "auto_start", mapOf("ok" to ok, "area" to resort?.id, "sign" to sign, "reason" to if (ok) "detector" else "fgs_not_allowed"))
        autoStartedDay = day // no second try today
        disarmLiftFences("auto_started")
        if (!ok) {
            memory = memory.copy(nudgedDay = day)
            notify(NudgeKind.START, resort?.let { sp.t("Skiing at ${it.name}?", "Schiezi la ${it.name}?") } ?: sp.t("Skiing?", "Schiezi?"),
                sp.t("Looks like you're on the slopes. Tap Start to record your day.", "Se pare că ești pe pârtie. Atinge Pornește ca să înregistrezi ziua."))
            return
        }
        setMode("recording", "auto_start")
        resort?.let { container.autoResort.open(it) }
        cancelNotification()
        notifyAuto(resort?.let { sp.t("Started your ski day at ${it.name}", "Ziua de schi a început la ${it.name}") } ?: sp.t("Started your ski day", "Ziua de schi a început"),
            sp.t("You're on the slopes, so Pistio is recording your runs. Not skiing? Tap Undo.",
                "Ești pe pârtie, așa că Pistio îți înregistrează coborârile. Nu schiezi? Atinge Anulează."), undo = true)
    }

    private fun autoStop(reason: String) {
        Diag.log("presence", "auto_stop", mapOf("reason" to reason, "points" to container.tracker.state.value.pointCount))
        container.tracker.stopRecording()
        autoStartedDay = null
        val sp = container.speech()
        notifyAuto(sp.t("Saved your ski day", "Ziua de schi a fost salvată"),
            sp.t("You left the ski area, so Pistio stopped recording. It's in your Logbook.",
                "Ai plecat din zona de schi, așa că Pistio a oprit înregistrarea. E în Jurnal."), undo = false)
    }

    /** "Undo" on "Started your ski day": not skiing after all. The recording goes, and nothing more starts today. */
    fun undoAutoStart() {
        Diag.log("presence", "auto_undo", mapOf("points" to container.tracker.state.value.pointCount))
        if (container.tracker.state.value.isRecording) container.tracker.discardRecording()
        memory = policy().quietToday(memory, today())
        disarmLiftFences("undo")
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION + 2)
    }

    private var lastRecordingCheck = 0L

    /** Every fix while recording (in-process GPS): every 10 minutes, the usual check (finish reminder, leaving the area). */
    fun onRecordingFix(p: TrackPoint) {
        val now = System.currentTimeMillis()
        if (now - lastRecordingCheck < 10 * 60_000) return
        lastRecordingCheck = now
        if (!hasBackgroundPermission && autoStartedDay != today()) return
        runCatching { handle(PresenceSample(p.time, p.coordinate, p.altitude, p.speed), "recording") }
    }

    /** The recording started or stopped (by hand or by itself): no lift fences or burst while it runs. */
    fun recordingChanged(recording: Boolean) {
        if (recording) {
            endBurst("none")
            disarmLiftFences("recording")
            setMode("recording", "started")
        } else setMode("away", "stopped")
    }

    // ---------------------------------------------------------------- debug (debug builds only)

    /**
     * Video and tests: a lift-base transition (the geofence's own path), then, with [ride], a lift ride at the current
     * position fed to the burst like GPS fixes. `adb shell am broadcast -a app.pistio.DEBUG_LIFT -n
     * app.pistio.android/.data.PresenceDebugReceiver` (a ride) or `-a app.pistio.DEBUG_LIFT_FENCE [--es transition exit]
     * [--el timeoutMs 20000]` (only the transition: real or mock fixes decide).
     */
    suspend fun debugLift(transition: String = "exit", ride: Boolean = true, timeoutMs: Long? = null) = withContext(Dispatchers.Main) {
        timeoutMs?.let { burstTimeoutMs = it }
        val fence = liftFenceIds.firstOrNull() ?: (LiftBases.PREFIX + "debug")
        cooldowns.edit().remove("$fence|$transition").apply()
        onLiftFence(transition, fence)
        val here = memory.last ?: return@withContext
        if (!ride || burst == null) return@withContext
        val now = System.currentTimeMillis()
        val base = here.coordinate
        fun loc(dLat: Double, ageS: Int, alt: Double) = Location("debug").apply {
            latitude = base.latitude + dLat; longitude = base.longitude; time = now - ageS * 1000L; altitude = alt; accuracy = 10f
            if (Build.VERSION.SDK_INT >= 26) verticalAccuracyMeters = 8f
        }
        onBurstFixes(listOf(loc(0.0, 50, 1000.0), loc(0.002, 25, 1080.0), loc(0.004, 0, 1180.0)))
    }

    // ---------------------------------------------------------------- notifications

    /**
     * Arrived at [r] (the background check, or the app opening an area because you got there): "Bogdan is also
     * skiing here", a separate notification from POST /api/arrival (5 s at most; nothing offline). Once per area a day.
     */
    suspend fun announceFriendsHere(r: ResortInfo, at: Coordinate) {
        if (!container.notificationSettings.current.value.arrival || !container.settings.current.shareLiveLocation || !container.server.hasSession ||
            !container.friends.hasAudience()) return
        val p = context.getSharedPreferences("arrivalAnnounced", Context.MODE_PRIVATE)
        val key = r.id + "|" + LocalDate.now()
        if (p.getBoolean(key, false)) return
        val skiing = runCatching {
            kotlinx.coroutines.withTimeout(5_000) { container.server.arrival(r.id, at) }
        }.onFailure { Diag.log("presence", "arrival_failed", mapOf("error" to it.javaClass.simpleName), "error") }.getOrNull() ?: return
        p.edit().clear().putBoolean(key, true).apply()
        Diag.log("presence", "friends_here", mapOf("area" to r.id, "n" to skiing.size))
        app.pistio.core.presence.friendsSkiingNudge(skiing.map { app.pistio.core.social.FriendsSkiing.firstName(it.name) }, r, container.speech())
            ?.let { notify(it.kind, it.title, it.text, skiing.first().id) }
    }

    fun notTodayPressed() {
        Diag.log("presence", "not_today")
        memory = policy().quietToday(memory, today())
        endBurst("none")
        disarmLiftFences("not_today")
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

    private fun channel() {
        val sp = container.speech()
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL,
            // High: arriving, the day starting by itself (with Undo) and it being saved are worth a banner (once a day at most).
            sp.t("Ski day", "Ziua de schi"), NotificationManager.IMPORTANCE_HIGH))
    }

    private fun open(extra: String, code: Int, friendId: String? = null, notice: String? = null) = PendingIntent.getActivity(context, code,
        Intent(context, MainActivity::class.java).putExtra(extra, true).putExtra(EXTRA_NOTICE, notice).apply { friendId?.let { putExtra(EXTRA_SHOW_FRIEND, it) } }
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun broadcast(action: String, code: Int, notice: String? = null) = PendingIntent.getBroadcast(context, code,
        Intent(context, PresenceReceiver::class.java).setAction(action).putExtra(EXTRA_NOTICE, notice), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private val canNotify get() = Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS)

    /** "Started your ski day at Sinaia" (Undo) and "Saved your ski day". */
    private fun notifyAuto(title: String, text: String, undo: Boolean) {
        if (!canNotify) { Diag.log("presence", "notify_blocked", mapOf("kind" to if (undo) "auto_start" else "auto_stop"), "warn"); return }
        channel()
        val sp = container.speech()
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_ski)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open(EXTRA_AUTO, 9))
            .setAutoCancel(true)
        if (undo) b.addAction(0, sp.t("Undo", "Anulează"), broadcast(ACTION_UNDO, 12))
        context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION + 2, b.build())
    }

    private fun notify(kind: NudgeKind, title: String, text: String, friendId: String? = null) {
        if (!canNotify) { Diag.log("presence", "notify_blocked", mapOf("kind" to kind.name.lowercase()), "warn"); return }
        channel()
        val sp = container.speech()
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_ski)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
        val notice = if (kind == NudgeKind.FINISH) null else java.util.UUID.randomUUID().toString()
        when (kind) {
            NudgeKind.START -> b.setContentIntent(open(EXTRA_START, 1, notice = notice))
                .addAction(0, sp.t("Start", "Pornește"), open(EXTRA_START, 2, notice = notice))
                .addAction(0, sp.t("Not today", "Nu azi"), broadcast(ACTION_NOT_TODAY, 3, notice))
            NudgeKind.WELCOME -> b.setContentIntent(open(EXTRA_WELCOME, 7, notice = notice))
            NudgeKind.FRIENDS -> b.setContentIntent(open(EXTRA_WELCOME, 8, friendId, notice))
            NudgeKind.FINISH -> b.setContentIntent(open(EXTRA_FINISH, 4))
                .addAction(0, sp.t("Finish", "Închei"), open(EXTRA_FINISH, 5))
                .addAction(0, sp.t("Keep going", "Continui"), broadcast(ACTION_DISMISS, 6))
        }
        try {
            context.getSystemService(NotificationManager::class.java).notify(if (kind == NudgeKind.FRIENDS) NOTIFICATION + 1 else NOTIFICATION, b.build())
            if (notice != null) Diag.log("presence", "scheduled", mapOf("kind" to kind.name.lowercase(), "noticeId" to notice))
        } catch (_: SecurityException) {
            Diag.log("presence", "failed", mapOf("kind" to kind.name.lowercase()))
        }
    }

    companion object {
        const val EXTRA_START = "pistio.start"
        const val EXTRA_FINISH = "pistio.finish"
        const val EXTRA_WELCOME = "pistio.welcome"
        /** "Started your ski day" / "Saved your ski day" tapped: the Ski tab. */
        const val EXTRA_AUTO = "pistio.auto"
        /** "Bogdan is also skiing here" tapped: the map, on him. */
        const val EXTRA_SHOW_FRIEND = "pistio.showFriend"
        private const val EXTRA_NOTICE = "app.pistio.NOTICE_ID"

        fun interaction(intent: Intent, kind: String, action: String) {
            val id = intent.getStringExtra(EXTRA_NOTICE) ?: return
            intent.removeExtra(EXTRA_NOTICE)
            if (runCatching { java.util.UUID.fromString(id) }.isSuccess)
                Diag.log("presence", "interaction", mapOf("noticeId" to id, "kind" to kind, "action" to action))
        }

        const val ACTION_GEOFENCE = "app.pistio.GEOFENCE"
        const val ACTION_WATCH = "app.pistio.WATCH_FIX"
        const val ACTION_LIFT_FENCE = "app.pistio.LIFT_FENCE"
        const val ACTION_NOT_TODAY = "app.pistio.NOT_TODAY"
        const val ACTION_DISMISS = "app.pistio.DISMISS"
        const val ACTION_UNDO = "app.pistio.UNDO_AUTO_START"
        private const val CHANNEL = "reminders"
        private const val NOTIFICATION = 42
        private const val PERIODIC = "presence"
        private const val MOVED = "moved"
        private const val STEP = "step"
        private const val MOVED_RADIUS = 30_000f
        private const val MAX_AREAS = 20
        private const val MORNING = "presence-morning"
        private const val MAX_LIFT_FENCES = 20
        private const val COOLDOWN_MS = 10 * 60_000L
        /** Lift fences and bursts only in these hours (local), as the automatic start always was. */
        private val START_HOURS = 7 until 15
        /** A burst lasts at most this long (tests make it shorter). */
        @Volatile var burstTimeoutMs = 5 * 60_000L
        /** Tests: the hour of day presence decisions use (skiing hours without changing the phone's clock). */
        @Volatile var hourOverride: Int? = null
    }
}

/** The ~6-hour safety net (and "check now"): one network-grade fix, battery not low. */
class PresenceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val presence = (applicationContext as PistioApplication).container.presence
        val d = runCatching { presence.check(when { "periodic" in tags -> "periodic"; "morning" in tags -> "morning"; else -> "now" }) }
            .onFailure { Diag.error("presence", "worker_failed", it) }.getOrNull()
        Diag.log("presence", "worker_done", mapOf("zone" to d?.zone?.name?.lowercase(), "area" to d?.resort?.id, "ok" to (d != null)))
        return Result.success()
    }
}

class PresenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val container = (context.applicationContext as PistioApplication).container
        val presence = container.presence
        when (intent.action) {
            PresenceManager.ACTION_NOT_TODAY -> { PresenceManager.interaction(intent, "start", "decline"); Diag.log("ui", "notification_action", mapOf("type" to "start", "action" to "not_today")); presence.notTodayPressed(); return }
            PresenceManager.ACTION_DISMISS -> { Diag.log("ui", "notification_action", mapOf("type" to "finish", "action" to "keep_going")); presence.cancelNotification(); return }
            PresenceManager.ACTION_UNDO -> { Diag.log("ui", "notification_action", mapOf("type" to "auto_start", "action" to "undo")); presence.undoAutoStart(); return }
        }
        val pending = goAsync()
        container.scope.launch {
            try {
                withTimeoutOrNull(55_000) {
                    when (intent.action) {
                        PresenceManager.ACTION_GEOFENCE, PresenceManager.ACTION_LIFT_FENCE -> presence.onGeofence(intent)
                        PresenceManager.ACTION_WATCH -> presence.onWatchFixes()
                    }
                }
            } catch (e: Exception) {
                Diag.error("presence", "receiver_failed", e, mapOf("action" to intent.action))
            } finally { pending.finish() }
        }
    }
}

/** Geofences don't survive a reboot or an app update: armed again. */
class PresenceBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reason = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> "boot"
            Intent.ACTION_MY_PACKAGE_REPLACED -> "updated"
            else -> return
        }
        (context.applicationContext as PistioApplication).container.presence.refresh(reason)
    }
}

/** Debug builds only (declared in src/debug): `adb shell am broadcast -a app.pistio.DEBUG_LIFT|DEBUG_CHECK -n app.pistio.android/.data.PresenceDebugReceiver`. */
class PresenceDebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!app.pistio.android.BuildConfig.DEBUG) return
        val container = (context.applicationContext as PistioApplication).container
        val pending = goAsync()
        container.scope.launch {
            try {
                Diag.log("presence", "debug", mapOf("action" to intent.action))
                when (intent.action) {
                    "app.pistio.DEBUG_LIFT" -> container.presence.debugLift()
                    "app.pistio.DEBUG_LIFT_FENCE" -> container.presence.debugLift(intent.getStringExtra("transition") ?: "exit", ride = false,
                        timeoutMs = intent.getLongExtra("timeoutMs", 0L).takeIf { it > 0 })
                    // `--ef lat 45.3493 --ef lon 25.5133 [--ef alt 1000]`: as if a geofence fired there (its triggering fix).
                    "app.pistio.DEBUG_CHECK" -> container.presence.check("debug", intent.takeIf { it.hasExtra("lat") }?.let { i ->
                        Location("debug").apply {
                            latitude = i.getFloatExtra("lat", 0f).toDouble(); longitude = i.getFloatExtra("lon", 0f).toDouble()
                            altitude = i.getFloatExtra("alt", 1000f).toDouble(); accuracy = 30f; time = System.currentTimeMillis()
                        }
                    })
                }
            } finally { pending.finish() }
        }
    }
}

/**
 * The burst's short foreground service: precise GPS for at most 5 minutes after a lift-base geofence (a background
 * app gets only a few fixes an hour otherwise). [PresenceManager] decides and stops it; it never touches the
 * recording service.
 */
class BurstService : android.app.Service() {
    private val container by lazy { (application as PistioApplication).container }
    private val client by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private var requested = false
    private val callback = object : com.google.android.gms.location.LocationCallback() {
        override fun onLocationResult(result: LocationResult) = container.presence.onBurstFixes(result.locations)
    }

    override fun onBind(intent: Intent?): android.os.IBinder? = null

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= 29) android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        val fg = runCatching { androidx.core.app.ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type) }
        if (fg.isFailure) {
            container.presence.burstRefused(fg.exceptionOrNull())
            stopSelf()
            return START_NOT_STICKY
        }
        LocationUse.foreground("burst", true)
        foreground = true
        // Started for a burst that has already ended (a race): nothing to do.
        if (!container.presence.bursting) { stopSelf(); return START_NOT_STICKY }
        if (!requested) {
            requested = true
            client.requestLocationUpdates(LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2_000)
                .setMinUpdateIntervalMillis(1_000).build(), callback, android.os.Looper.getMainLooper())
            LocationUse.updating("burst", true)
            Diag.log("presence", "burst_gps")
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        foreground = false
        client.removeLocationUpdates(callback)
        LocationUse.updating("burst", false)
        LocationUse.foreground("burst", false)
        super.onDestroy()
    }

    private fun notification(): android.app.Notification {
        val sp = container.speech()
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL,
            sp.t("Ski day start", "Începutul zilei de schi"), NotificationManager.IMPORTANCE_MIN))
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_ski)
            .setContentTitle(sp.t("At the lifts", "La teleschi"))
            .setContentText(sp.t("Checking for a few minutes whether your ski day has started.",
                "Verific câteva minute dacă a început ziua de schi."))
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "burst"
        private const val NOTIFICATION_ID = 4301

        fun start(context: Context) { ContextCompat.startForegroundService(context, Intent(context, BurstService::class.java)) }
        /**
         * Stopping a foreground service before it has called startForeground crashes the app
         * (ForegroundServiceDidNotStartInTime). Not running yet: it sees no burst when it starts and stops itself.
         */
        fun stop(context: Context) { if (foreground) context.stopService(Intent(context, BurstService::class.java)) }
        @Volatile private var foreground = false
    }
}
