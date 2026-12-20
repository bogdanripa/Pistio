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
 * - At a ski area in skiing hours, day not started, automatic start on ("low"): network-grade fixes
 *   (PRIORITY_BALANCED_POWER_ACCURACY, ~100 m) every few minutes, each with one barometer reading for altitude, plus a
 *   250 m "step" geofence; [SkiStartDetector] watches for the first lift ride or run. At most 2 hours.
 * - The detector says yes ("confirm"): one precise GPS fix (up to 45 s) to make sure, then the day starts:
 *   "Started your ski day at X" with Undo.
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

    /** Background monitoring runs: "Allow all the time" and automatic start (or the reminders) on. */
    val monitoring: Boolean get() = hasBackgroundPermission && (settings.autoStartDay || settings.skiDayReminders)

    private fun today() = LocalDate.now().toString()

    private var autoStartedDay: String?
        get() = prefs.getString("autoStartedDay", null)
        set(v) { prefs.edit().putString("autoStartedDay", v).apply() }

    /** away | low | confirm | recording: what the phone is asked for now. Logged on every change. */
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
        if (!monitoring) {
            if (prefs.getBoolean("armed", false) || prefs.getLong("watchSince", 0) != 0L) {
                wm.cancelUniqueWork(PERIODIC)
                runCatching { LocationServices.getGeofencingClient(context).removeGeofences(geofenceIntent()) }
                stopWatch("off")
                prefs.edit().putBoolean("armed", false).apply()
            }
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
        val moved = here != null && (center == null || center.distanceTo(here) > 15_000)
        val rearm = !prefs.getBoolean("armed", false) || stale || moved || reason == "boot" || reason == "updated" || reason == "permission"
        // Several screens notice a permission change at once: one arming is enough.
        val justArmed = System.currentTimeMillis() - prefs.getLong("armedAtMs", 0) < 30_000 && prefs.getBoolean("armed", false)
        if (rearm && !justArmed) armGeofences(here, reason)
        Diag.log("presence", "refresh", mapOf("reason" to reason, "on" to true, "rearmed" to rearm, "mode" to prefs.getString("mode", "away")))
    }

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
            .setCircularRegion(here.latitude, here.longitude, MOVED_RADIUS)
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

    /** Check right now (boot, a debug hook). */
    fun checkSoon() {
        WorkManager.getInstance(context).enqueueUniqueWork(ONCE, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<PresenceWorker>().build())
    }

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
        when {
            ev.geofenceTransition == Geofence.GEOFENCE_TRANSITION_EXIT && STEP in ids -> watchStep()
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

    /** Decides from one fix: arrival notices, starting to watch, stopping a day that started by itself. Main thread. */
    fun handle(sample: PresenceSample, reason: String): PresenceDecision {
        lastHandled = System.currentTimeMillis()
        val day = today()
        val hour = LocalTime.now().hour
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
        watchForSkiing(decision, hour, day, reason)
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
        val center = armedCenter()
        if (monitoring && (before == null || before.distanceTo(sample.coordinate) > 15_000 || center == null ||
                center.distanceTo(sample.coordinate) > 15_000)) armGeofences(sample.coordinate, "moved")
        return decision
    }

    // ---------------------------------------------------------------- watching for the first lift

    /** At the ski area in the morning, not recording, automatic start on: watch (low power, 2 h at most) for a lift or a run. */
    private fun watchForSkiing(d: PresenceDecision, hour: Int, day: String, reason: String) {
        val wanted = settings.autoStartDay && hasBackgroundPermission && !container.tracker.state.value.isRecording &&
            d.zone == PresenceZone.AT_RESORT && hour in 7 until 15 && autoStartedDay != day && memory.quietDay != day
        val since = prefs.getLong("watchSince", 0)
        when {
            wanted && since == 0L -> startWatch(d.resort, reason)
            !wanted && since != 0L -> stopWatch(when {
                d.zone != PresenceZone.AT_RESORT -> "left_area"
                hour !in 7 until 15 -> "hours"
                memory.quietDay == day -> "not_today"
                else -> "not_wanted"
            })
        }
    }

    @SuppressLint("MissingPermission")
    private fun startWatch(resort: ResortInfo?, reason: String) {
        prefs.edit().putLong("watchSince", System.currentTimeMillis()).putString("watchArea", resort?.id).remove("samples").apply()
        // Network-grade (~100 m, Wi-Fi and cell), every few minutes, batched: no GPS.
        val request = LocationRequest.Builder(DemoSwitch.coarse(), 3 * 60_000L)
            .setMinUpdateIntervalMillis(2 * 60_000L)
            .setMaxUpdateDelayMillis(6 * 60_000L)
            .build()
        runCatching { LocationServices.getFusedLocationProviderClient(context).requestLocationUpdates(request, watchIntent()) }
            .onFailure { Diag.error("presence", "watch_failed", it) }
        memory.last?.coordinate?.let { armStep(it) }
        setMode("low", reason)
        Diag.log("presence", "watch_start", mapOf("area" to resort?.id, "reason" to reason, "barometer" to hasBarometer))
    }

    fun stopWatch(reason: String) {
        val since = prefs.getLong("watchSince", 0)
        if (since == 0L) return
        prefs.edit().putLong("watchSince", 0).remove("samples").remove("stepLat").apply()
        runCatching { LocationServices.getFusedLocationProviderClient(context).removeLocationUpdates(watchIntent()) }
        runCatching { LocationServices.getGeofencingClient(context).removeGeofences(listOf(STEP)) }
        Diag.log("presence", "watch_stop", mapOf("reason" to reason, "minutes" to ((System.currentTimeMillis() - since) / 60_000)))
        if (!container.tracker.state.value.isRecording) setMode("away", reason)
    }

    /** A 250 m circle around where we are while watching: walking or riding out of it wakes us at once. */
    @SuppressLint("MissingPermission")
    private fun armStep(c: Coordinate) {
        val last = if (prefs.contains("stepLat")) Coordinate(prefs.getFloat("stepLat", 0f).toDouble(), prefs.getFloat("stepLon", 0f).toDouble()) else null
        if (last != null && last.distanceTo(c) < 150) return
        prefs.edit().putFloat("stepLat", c.latitude.toFloat()).putFloat("stepLon", c.longitude.toFloat()).apply()
        val fence = Geofence.Builder().setRequestId(STEP).setCircularRegion(c.latitude, c.longitude, 250f)
            .setExpirationDuration(3 * 3600_000L).setTransitionTypes(Geofence.GEOFENCE_TRANSITION_EXIT)
            .setNotificationResponsiveness(60_000).build()
        runCatching { LocationServices.getGeofencingClient(context).addGeofences(GeofencingRequest.Builder().setInitialTrigger(0).addGeofence(fence).build(), geofenceIntent()) }
    }

    private val watching: Boolean get() = prefs.getLong("watchSince", 0) != 0L

    /** Low-power fixes while watching (a PendingIntent: they arrive with the app closed too). */
    suspend fun onWatchFixes(locations: List<Location>) {
        if (!watching) {
            runCatching { LocationServices.getFusedLocationProviderClient(context).removeLocationUpdates(watchIntent()) }
            return
        }
        val baro = readBarometer()
        withContext(Dispatchers.Main) { watched(locations, baro, debug = false) }
    }

    /** Moved 250 m while watching: one precise fix (for altitude) into the detector. */
    private suspend fun watchStep() {
        if (!watching) return
        val loc = fix(Priority.PRIORITY_HIGH_ACCURACY, 30_000, 30_000, "step") ?: return
        val baro = readBarometer()
        withContext(Dispatchers.Main) { watched(listOf(loc), baro, debug = false) }
    }

    private suspend fun watched(locations: List<Location>, baro: Double?, debug: Boolean) {
        val since = prefs.getLong("watchSince", 0)
        if (since == 0L) return
        if (container.tracker.state.value.isRecording) { stopWatch("recording"); return }
        if (System.currentTimeMillis() - since > WATCH_FOR_MS) { stopWatch("timeout"); return }
        var newest: PresenceSample? = null
        for (l in locations.sortedBy { it.time }) {
            // The barometer reading is "now": only for a fix from the last minute. Otherwise GPS altitude, if it's good.
            val fresh = System.currentTimeMillis() - l.time < 60_000
            val gpsAlt = if (l.hasAltitude() && (Build.VERSION.SDK_INT < 26 || (l.hasVerticalAccuracy() && l.verticalAccuracyMeters < 30))) l.altitude else null
            val (alt, src) = when {
                baro != null && fresh -> baro to "baro"
                gpsAlt != null -> gpsAlt to "gps"
                else -> null to "none"
            }
            val s = sample(l, null).copy(altitude = alt)
            newest = s
            val sign = addSample(s, src)
            if (sign != SkiStartDetector.Sign.NONE) {
                Diag.log("presence", "detector", mapOf("sign" to sign.name.lowercase(), "src" to src, "accuracyM" to l.accuracy.roundToInt()))
                confirm(sign, src, debug, l)
                return
            }
        }
        newest?.let { s ->
            armStep(s.coordinate)
            // Fixes come every few minutes while watching: the usual check every 5 minutes is plenty.
            if (System.currentTimeMillis() - lastHandled > 5 * 60_000) handle(s, "watch")
        }
    }

    /** Keeps the last 25 minutes of watch samples (on the device only) and asks the detector about the newest. */
    private fun addSample(s: PresenceSample, src: String): SkiStartDetector.Sign {
        val list = loadSamples().filter { s.time - it.first.time < 25 * 60 } + (s to src)
        prefs.edit().putString("samples", list.joinToString(";") { (p, k) ->
            "${p.time},${p.coordinate.latitude},${p.coordinate.longitude},${p.altitude ?: ""},$k" }).apply()
        if (s.altitude == null) return SkiStartDetector.Sign.NONE
        val detector = SkiStartDetector()
        var sign = SkiStartDetector.Sign.NONE
        list.filter { it.second == src }.forEach { sign = detector.add(it.first) }
        return sign
    }

    private fun loadSamples(): List<Pair<PresenceSample, String>> = prefs.getString("samples", null).orEmpty().split(';').mapNotNull { r ->
        val f = r.split(',')
        if (f.size < 5) return@mapNotNull null
        runCatching { PresenceSample(f[0].toDouble(), Coordinate(f[1].toDouble(), f[2].toDouble()), f[3].toDoubleOrNull()) to f[4] }.getOrNull()
    }

    /** The detector said yes: a short precise check (one GPS fix) that we're really on the slopes, then start. */
    private suspend fun confirm(sign: SkiStartDetector.Sign, src: String, debug: Boolean, trigger: Location) {
        setMode("confirm", sign.name.lowercase())
        // Android may answer a closed app's GPS request with nothing: then the fix that showed the lift ride, if it's
        // recent and good enough, has to do.
        val gps = fix(Priority.PRIORITY_HIGH_ACCURACY, 15_000, 45_000, "confirm")
            // Not older than the fix that showed the lift ride (a cached answer says nothing new).
            ?.takeIf { System.currentTimeMillis() - it.time < 2 * 60_000 && it.time >= trigger.time }
        val loc = gps ?: trigger.takeIf { System.currentTimeMillis() - it.time < 5 * 60_000 && it.accuracy <= 150 }
        val source = if (gps != null) "gps" else if (loc != null) "watch_fix" else "none"
        val maxAccuracy = if (gps != null) 50f else 150f
        val zone = loc?.let { policy(Coordinate(it.latitude, it.longitude)).zoneOf(Coordinate(it.latitude, it.longitude)) }
        val earliest = loadSamples().filter { it.second == src }.minByOrNull { it.first.time }?.first?.altitude
        val altNow = when {
            src == "baro" -> readBarometer()
            gps != null -> gps.takeIf { it.hasAltitude() }?.altitude
            else -> trigger.takeIf { it.hasAltitude() }?.altitude
        }
        val climbed = debug || (earliest != null && altNow != null && abs(altNow - earliest) >= 60)
        val why = when {
            loc == null -> "no_fix"
            loc.accuracy > maxAccuracy -> "inaccurate"
            zone?.first != PresenceZone.AT_RESORT -> "not_at_area"
            !climbed -> "altitude"
            else -> null
        }
        Diag.log("presence", "confirm", mapOf("sign" to sign.name.lowercase(), "ok" to (why == null), "why" to why, "source" to source,
            "accuracyM" to loc?.accuracy?.roundToInt(), "deltaM" to if (earliest != null && altNow != null) (altNow - earliest).roundToInt() else null))
        if (why != null) { if (watching) setMode("low", "confirm_failed") ; return }
        autoStart(zone!!.second, sign.name.lowercase())
    }

    /** Starts the day by itself. Android may not let a closed app start the GPS service: then it asks instead. */
    private fun autoStart(resort: ResortInfo?, sign: String) {
        val day = today()
        val sp = container.speech()
        stopWatch("starting")
        val ok = container.tracker.startRecordingFromBackground()
        Diag.log("presence", "auto_start", mapOf("ok" to ok, "area" to resort?.id, "sign" to sign, "reason" to if (ok) "detector" else "fgs_not_allowed"))
        if (!ok) {
            autoStartedDay = day // no second try today; the reminder below does the rest
            memory = memory.copy(nudgedDay = day)
            notify(NudgeKind.START, resort?.let { sp.t("Skiing at ${it.name}?", "Schiezi la ${it.name}?") } ?: sp.t("Skiing?", "Schiezi?"),
                sp.t("Looks like you're on the slopes. Tap Start to record your day.", "Se pare că ești pe pârtie. Atinge Pornește ca să înregistrezi ziua."))
            return
        }
        autoStartedDay = day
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

    /** The recording started or stopped (by hand or by itself): what the phone is asked for follows. */
    fun recordingChanged(recording: Boolean) {
        if (recording) { stopWatch("recording"); setMode("recording", "started") }
        else setMode("away", "stopped")
    }

    // ---------------------------------------------------------------- barometer

    private val sensors get() = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    val hasBarometer: Boolean get() = sensors?.getDefaultSensor(Sensor.TYPE_PRESSURE) != null

    /** One pressure reading (≤ 2 s), as an altitude: steady between fixes where network fixes have none. */
    private suspend fun readBarometer(): Double? {
        val sm = sensors ?: return null
        val sensor = sm.getDefaultSensor(Sensor.TYPE_PRESSURE) ?: return null
        return withTimeoutOrNull(2_000) {
            suspendCancellableCoroutine { cont ->
                val l = object : SensorEventListener {
                    override fun onSensorChanged(e: SensorEvent) {
                        sm.unregisterListener(this)
                        if (cont.isActive) cont.resume(app.pistio.core.activity.AltitudeFusion.pressureAltitude(e.values[0].toDouble()))
                    }
                    override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
                }
                sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_NORMAL)
                cont.invokeOnCancellation { sm.unregisterListener(l) }
            }
        }
    }

    // ---------------------------------------------------------------- debug (debug builds only)

    /**
     * Video and tests: a lift ride at the current position, through the same detector and confirmation. Sent with
     * `adb shell am broadcast -a app.pistio.DEBUG_LIFT -n app.pistio.android/.data.PresenceDebugReceiver`.
     */
    suspend fun debugLift() {
        val here = memory.last ?: return
        withContext(Dispatchers.Main) {
            if (!watching) startWatch(policy(here.coordinate).zoneOf(here.coordinate).second, "debug")
            val now = System.currentTimeMillis()
            val base = here.coordinate
            fun loc(dLat: Double, ageS: Int, alt: Double) = Location("debug").apply {
                latitude = base.latitude + dLat; longitude = base.longitude; time = now - ageS * 1000L; altitude = alt; accuracy = 20f
                if (Build.VERSION.SDK_INT >= 26) verticalAccuracyMeters = 10f
            }
            watched(listOf(loc(0.0, 600, 1000.0), loc(0.004, 300, 1080.0), loc(0.008, 5, 1180.0)), null, debug = true)
        }
    }

    // ---------------------------------------------------------------- notifications

    /**
     * Arrived at [r] (the background check, or the app opening an area because you got there): "Bogdan is also
     * skiing here", a separate notification from POST /api/arrival (5 s at most; nothing offline). Once per area a day.
     */
    suspend fun announceFriendsHere(r: ResortInfo, at: Coordinate) {
        if (!container.notificationSettings.current.value.arrival || !container.settings.current.shareLiveLocation || !container.server.hasSession) return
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
        stopWatch("not_today")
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

    private fun open(extra: String, code: Int, friendId: String? = null) = PendingIntent.getActivity(context, code,
        Intent(context, MainActivity::class.java).putExtra(extra, true).apply { friendId?.let { putExtra(EXTRA_SHOW_FRIEND, it) } }
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun broadcast(action: String, code: Int) = PendingIntent.getBroadcast(context, code,
        Intent(context, PresenceReceiver::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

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
        when (kind) {
            NudgeKind.START -> b.setContentIntent(open(EXTRA_START, 1))
                .addAction(0, sp.t("Start", "Pornește"), open(EXTRA_START, 2))
                .addAction(0, sp.t("Not today", "Nu azi"), broadcast(ACTION_NOT_TODAY, 3))
            NudgeKind.WELCOME -> b.setContentIntent(open(EXTRA_WELCOME, 7))
            NudgeKind.FRIENDS -> b.setContentIntent(open(EXTRA_WELCOME, 8, friendId))
            NudgeKind.FINISH -> b.setContentIntent(open(EXTRA_FINISH, 4))
                .addAction(0, sp.t("Finish", "Închei"), open(EXTRA_FINISH, 5))
                .addAction(0, sp.t("Keep going", "Continui"), broadcast(ACTION_DISMISS, 6))
        }
        context.getSystemService(NotificationManager::class.java).notify(if (kind == NudgeKind.FRIENDS) NOTIFICATION + 1 else NOTIFICATION, b.build())
    }

    companion object {
        const val EXTRA_START = "pistio.start"
        const val EXTRA_FINISH = "pistio.finish"
        const val EXTRA_WELCOME = "pistio.welcome"
        /** "Started your ski day" / "Saved your ski day" tapped: the Ski tab. */
        const val EXTRA_AUTO = "pistio.auto"
        /** "Bogdan is also skiing here" tapped: the map, on him. */
        const val EXTRA_SHOW_FRIEND = "pistio.showFriend"
        const val ACTION_GEOFENCE = "app.pistio.GEOFENCE"
        const val ACTION_WATCH = "app.pistio.WATCH_FIX"
        const val ACTION_NOT_TODAY = "app.pistio.NOT_TODAY"
        const val ACTION_DISMISS = "app.pistio.DISMISS"
        const val ACTION_UNDO = "app.pistio.UNDO_AUTO_START"
        private const val CHANNEL = "reminders"
        private const val NOTIFICATION = 42
        private const val PERIODIC = "presence"
        private const val ONCE = "presence-now"
        private const val MOVED = "moved"
        private const val STEP = "step"
        private const val MOVED_RADIUS = 30_000f
        private const val MAX_AREAS = 20
        private const val WATCH_FOR_MS = 2 * 3600_000L
    }
}

/** The ~6-hour safety net (and "check now"): one network-grade fix, battery not low. */
class PresenceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val presence = (applicationContext as PistioApplication).container.presence
        val d = runCatching { presence.check(if ("periodic" in tags) "periodic" else "now") }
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
            PresenceManager.ACTION_NOT_TODAY -> { Diag.log("ui", "notification_action", mapOf("type" to "start", "action" to "not_today")); presence.notTodayPressed(); return }
            PresenceManager.ACTION_DISMISS -> { Diag.log("ui", "notification_action", mapOf("type" to "finish", "action" to "keep_going")); presence.cancelNotification(); return }
            PresenceManager.ACTION_UNDO -> { Diag.log("ui", "notification_action", mapOf("type" to "auto_start", "action" to "undo")); presence.undoAutoStart(); return }
        }
        val pending = goAsync()
        container.scope.launch {
            try {
                withTimeoutOrNull(55_000) {
                    when (intent.action) {
                        PresenceManager.ACTION_GEOFENCE -> presence.onGeofence(intent)
                        PresenceManager.ACTION_WATCH -> LocationResult.extractResult(intent)?.locations?.takeIf { it.isNotEmpty() }
                            ?.let { presence.onWatchFixes(it) }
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
