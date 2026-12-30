package app.pistio.android.data

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.roundToInt
import app.pistio.android.MainActivity
import app.pistio.android.PistioApplication
import app.pistio.android.R
import app.pistio.core.Coordinate
import app.pistio.core.PistioJson
import app.pistio.core.TrackPoint
import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.ActivitySegmenter
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.SkiDayStats
import app.pistio.core.activity.StatsCalculator
import app.pistio.core.activity.TrackSource
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class RecordingState(
    val isRecording: Boolean = false,
    val pointCount: Int = 0,
    val liveStats: SkiDayStats = SkiDayStats(),
    /** What the skier is doing now ([state]), or STOPPED while that isn't known yet. */
    val activity: ActivityKind = ActivityKind.STOPPED,
    /** The live state (see LiveActivityDetector); null until there's enough data ("Starting…"). */
    val state: ActivityKind? = null,
    val lastPoint: TrackPoint? = null,
    /** When this ski day's recording started (epoch seconds). */
    val startedAt: Double? = null,
    /** Today's track as of the last stats update, its skiing / lift stretches and its runs (the live drawer and map). */
    val track: List<TrackPoint> = emptyList(),
    val segments: List<app.pistio.core.activity.ActivitySegment> = emptyList(),
    val runs: List<app.pistio.core.activity.RunSummary> = emptyList(),
    /** Today's runs and lift rides, oldest first: the drawer's "Today" list (see DayTimeline). */
    val timeline: List<app.pistio.core.activity.TimelineItem> = emptyList(),
    /** Started from a made-up demo morning: nothing from it is shared. */
    val demo: Boolean = false,
    /** Barometric altitude anchored by GPS (see AltitudeFusion), or GPS alone on phones without a barometer. */
    val altitude: Double? = null,
    /** Paused by hand (MANUAL) or after standing still (AUTO, see AutoPause): low-power location, no track. */
    val pause: app.pistio.core.activity.PauseReason? = null,
) {
    val isPaused: Boolean get() = pause != null
    /** The one live mode every surface shows (drawer, notification, watch), from [state] and [pause] (see LiveStatus). */
    val mode: app.pistio.core.activity.LiveMode get() = app.pistio.core.activity.LiveStatus.mode(state, pause)
}

/**
 * Collects GPS fixes (from the foreground map or the recording service), computes live stats and
 * checkpoints the in-progress day to disk so a crash or a killed process doesn't lose it.
 */
class LocationTracker(private val context: Context, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(RecordingState())
    val state: StateFlow<RecordingState> = _state.asStateFlow()

    /** The finished day, and the file that holds its track until the Logbook has it. */
    var onDayFinished: ((SkiDay, File) -> Unit)? = null
    /** Every accepted fix (recording or not), for route progress and live sharing. */
    val listeners = mutableListOf<(TrackPoint) -> Unit>()

    private val points = mutableListOf<TrackPoint>()
    /**
     * Hysteresis for the live state: a new state holds ~50 s before it's shown, except boarding a lift and getting off
     * at its top (see LiveStateHold). Its [app.pistio.core.activity.LiveStateHold.raw] is the detector's own last state, passed back as `previous`.
     */
    private val stateHold = app.pistio.core.PistioCore.liveStateHold()
    private var lastStats = 0L
    private var lastCheckpoint = 0L
    private val checkpoint = RecordingFile(File(context.filesDir, "recording/in-progress.json"))
    /** Finished days' tracks, kept until the Logbook has them: the process can die in between. */
    private val unfiledDir = File(context.filesDir, "unfiled")

    /** Days that were finished but never reached the Logbook, with the file to delete once they do. */
    fun unfiledDays(): List<Pair<File, List<TrackPoint>>> = unfiledDir.listFiles().orEmpty().filter { it.name.endsWith(".json") }
        .mapNotNull { f -> runCatching { f to PistioJson.decodePoints(f.readText()) }.getOrNull() }

    /** The ski area map, for matching a climb to a lift line. */
    var currentMap: () -> app.pistio.core.map.ResortMap? = { null }
    /** Restored from the checkpoint at launch; [resumeRestored] picks it up. */
    private var restored = false
    private var analysing = false
    /** GPS also runs in the background while a route is being followed, for voice guidance. */
    var isNavigating = false
        private set
    private var serviceRunning = false
    /** Ticks while recording: standing still sends no fixes, yet auto-pause and the live state must move on. */
    private var clock: kotlinx.coroutines.Job? = null

    /** Developer replay (tools/replay, debuggable builds): a recorded day stands in for the GPS; real fixes are ignored. */
    private var replay: app.pistio.core.activity.LiveReplay? = null
    private var replayPending = false

    init {
        // Resume a recording interrupted by the process being killed.
        checkpoint.resume().takeIf { it.isNotEmpty() }?.let {
            points += it
            _state.value = RecordingState(isRecording = true, pointCount = it.size, lastPoint = it.last(), startedAt = it.first().time)
            restored = true
        }
        // Updated or killed right after START, before the first fix was saved: still the same day.
        if (!restored) checkpoint.begunLately(System.currentTimeMillis())?.let {
            _state.value = RecordingState(isRecording = true, startedAt = it / 1000.0)
            restored = true
        }
        startReplayIfAsked()
    }

    private fun startReplayIfAsked() {
        val cfg = DemoSwitch.replay(context) ?: return
        // A replay starts the day afresh: a recording left over from an earlier replay is dropped, not resumed.
        if (restored) { points.clear(); restored = false; checkpoint.delete(); _state.value = RecordingState() }
        val f = File(context.getExternalFilesDir(null), cfg.file)
        replayPending = true // real fixes stay out from the start
        scope.launch {
            // Parsed off the main thread: a whole day is thousands of fixes, and launch shouldn't wait for them.
            val pts = withContext(Dispatchers.Default) {
                runCatching { app.pistio.core.activity.LiveReplay.parse(f.name, f.readBytes()) }.getOrNull()
            }?.takeIf { it.isNotEmpty() } ?: run { replayPending = false; return@launch }
            val now = System.currentTimeMillis() / 1000.0
            val r = app.pistio.core.activity.LiveReplay(pts, cfg.from ?: pts.first().time, cfg.wallStart ?: now, cfg.speed, now)
            app.pistio.core.social.QuickMessages.replayClockShiftS = (cfg.from ?: pts.first().time) - (cfg.wallStart ?: now)
            replay = r
            android.util.Log.i("Pistio", "replay: ${pts.size} fixes at ${cfg.speed}x")
            var autoStart = cfg.autoStart
            while (true) {
                kotlinx.coroutines.delay(1_000)
                // A tick after launch, once the app has wired the tracker up.
                if (autoStart && !_state.value.isRecording && hasPermission) { autoStart = false; startRecording() }
                val fixes = r.due(System.currentTimeMillis() / 1000.0).map { p ->
                    Location("replay").apply {
                        time = (p.time * 1000).toLong(); latitude = p.coordinate.latitude; longitude = p.coordinate.longitude
                        accuracy = (p.horizontalAccuracy ?: 5.0).toFloat()
                        p.altitude?.let { altitude = it; if (Build.VERSION.SDK_INT >= 26) verticalAccuracyMeters = 8f }
                        p.speed?.let { speed = it.toFloat() }
                    }
                }
                if (fixes.isNotEmpty()) ingest(fixes, replayed = true)
            }
        }
    }

    /** The points recorded so far today (a copy; call on the main thread). */
    fun recordedPoints(): List<TrackPoint> = points.toList()

    val hasPermission: Boolean
        get() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    // Barometer: smooth, quick altitude; GPS keeps it from drifting with the weather.
    private val fusion = app.pistio.core.activity.AltitudeFusion()
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? android.hardware.SensorManager
    private val baroListener = object : android.hardware.SensorEventListener {
        override fun onSensorChanged(e: android.hardware.SensorEvent) {
            val h = app.pistio.core.activity.AltitudeFusion.pressureAltitude(e.values[0].toDouble())
            fusion.barometer(h)
            // When it was measured, not when it arrived: the sensor hands over a batch after the processor slept.
            val age = (android.os.SystemClock.elapsedRealtimeNanos() - e.timestamp) / 1e9
            unseen.reading(System.currentTimeMillis() / 1000.0 - (if (age in 0.0..3600.0) age else 0.0), h)
            baroCount++; baroLow = minOf(baroLow, h); baroHigh = maxOf(baroHigh, h)
        }
        override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) = Unit
    }
    private var baroOn = false
    /** Runs and lift rides while the GPS is gone, by the pressure sensor (see [app.pistio.core.activity.UnseenRides]). */
    private val unseen = app.pistio.core.activity.UnseenRides()
    private var unseenRuns = 0
    private var unseenLifts = 0
    /** For the logs: does the pressure sensor go on with the screen off, where Battery Saver stops the GPS? */
    private var baroCount = 0
    private var baroLow = Double.MAX_VALUE
    private var baroHigh = -Double.MAX_VALUE
    private fun barometer(on: Boolean) {
        if (on == baroOn) return
        val sensor = sensors?.getDefaultSensor(android.hardware.Sensor.TYPE_PRESSURE) ?: return
        if (on) sensors.registerListener(baroListener, sensor, 1_000_000) else sensors.unregisterListener(baroListener)
        baroOn = on
    }

    private val quality = app.pistio.core.activity.TrackQuality()
    val saver = GpsSaver(context)
    /** The phone's own GPS beside Google's location service, while Battery Saver is on (see [RecordingService]). */
    val backup = app.pistio.core.activity.BackupGps()
    /** A day records at full power with Battery Saver on: it takes more to keep the fixes coming with the screen off. */
    val needsBackup: Boolean get() = _state.value.isRecording && !_state.value.demo && !lowPower && saver.on

    /** How the GPS did since the last time, never where: now and then while recording, and at every pause and the end ([force]). */
    private fun logQuality(force: Boolean = false) {
        if (_state.value.demo) return
        val r = quality.report(System.currentTimeMillis() / 1000.0, force) ?: return
        val more = mapOf("battery_saver" to saver.on, "saver_mode" to saver.mode,
            "backup_fixes" to backup.takeCount(), "pressure_readings" to baroCount,
            "pressure_runs" to unseenRuns, "pressure_lifts" to unseenLifts,
            "pressure_span_m" to if (baroCount > 0) (baroHigh - baroLow).toInt() else -1)
        val onScreen = app.pistio.android.Diag.foreground
        app.pistio.android.Diag.later("recording", "gps_quality") { r + app.pistio.android.Load.sample(onScreen) + more }
        baroCount = 0; baroLow = Double.MAX_VALUE; baroHigh = -Double.MAX_VALUE
        unseenRuns = 0; unseenLifts = 0
    }

    /** For the logs: how many, never where. */
    private fun countUnseen(p: TrackPoint) {
        val rides = p.unseen ?: return
        unseenRuns += rides.count { !it.up }; unseenLifts += rides.count { it.up }
    }

    /** Battery Saver stops the GPS with the screen, but the pressure sensor may go on: a day without fixes is no standing still then, unless
     *  the pressure says so too for longer than a lunch (a forgotten day would keep the processor awake all evening). */
    private fun trustSilence() { autoPause.byItself = !(baroOn && saver.stopsTheDay) || unseen.resting(System.currentTimeMillis() / 1000.0) }

    private val autoPause = app.pistio.core.activity.AutoPause()
    private var autoPauseMap: String? = null

    /** Low-power location: paused, and not guiding or waiting for the group (they need every fix). */
    val lowPower: Boolean get() = _state.value.isRecording && _state.value.isPaused && !isNavigating && !isRegrouping

    /** Pauses the recording by hand: it waits for [resume], whatever the skier does. */
    fun pause() {
        if (!_state.value.isRecording || _state.value.demo) return
        val change = autoPause.pause(System.currentTimeMillis() / 1000.0)
        if (change != null) apply(change) else _state.update { it.copy(pause = autoPause.reason) }
    }

    fun resume() { autoPause.resume(System.currentTimeMillis() / 1000.0)?.let { apply(it) } }

    /** A pause or a resume: logged (never a position), barometer and GPS to low power or back. */
    private fun apply(change: app.pistio.core.activity.PauseChange) {
        if (change.mode == app.pistio.core.activity.RecordingMode.PAUSED) {
            _state.update { it.copy(pause = change.reason) }
            setState(ActivityKind.STOPPED)
            app.pistio.android.Diag.log("recording", "pause", mapOf("reason" to change.reason.name.lowercase()))
            logQuality(force = true)
            barometer(false)
        } else {
            _state.update { it.copy(pause = null) }
            app.pistio.android.Diag.log("recording", "resume", mapOf("reason" to change.reason.name.lowercase(),
                "pausedS" to change.pausedFor.toInt(), "trigger" to change.trigger))
            quality.start(System.currentTimeMillis() / 1000.0)
            barometer(true)
            analyse(force = true)
        }
        updateService()
    }

    fun startRecording() {
        app.pistio.android.Diag.log("recording", "start")
        points.clear()
        checkpoint.begin(System.currentTimeMillis())
        unseen.clear()
        barometer(true)
        restored = false
        autoPause.reset()
        stateHold.reset()
        _state.value = RecordingState(isRecording = true, lastPoint = _state.value.lastPoint, startedAt = System.currentTimeMillis() / 1000.0)
        updateService()
        startClock()
        // A replay's morning so far, as if the day had been recorded since its first fix.
        replay?.let { loadDemo(it.soFar(System.currentTimeMillis() / 1000.0), isDemo = false) }
    }

    /** A setting may have changed that stops the recording: see [GpsSaver]. */
    fun checkProblems(leaving: Boolean = false) {
        if (_state.value.isRecording && !_state.value.isPaused && !_state.value.demo) saver.check(leaving)
    }

    /** Pistio leaves the screen, perhaps to be updated: the day so far is written now, not at the next minute. */
    fun leftScreen() {
        if (!_state.value.isRecording || _state.value.demo) return
        checkProblems(leaving = true)
        lastCheckpoint = System.currentTimeMillis()
        val snapshot = points.toList()
        val recording = checkpoint.recording
        scope.launch(Dispatchers.IO) { checkpoint.save(snapshot, recording) }
    }

    private fun startClock() {
        clock?.cancel()
        quality.start(System.currentTimeMillis() / 1000.0)
        clock = scope.launch {
            while (true) {
                if (!_state.value.isPaused && !_state.value.demo) { saver.check(); logQuality() }
                kotlinx.coroutines.delay(15_000)
                tick()
            }
        }
    }

    /**
     * No fixes for a while (standing still, indoors): auto-pause may still pause, and the live state moves on
     * ("On a lift" becomes "Stopped" a minute after getting off) instead of sticking at the last thing it saw.
     */
    private fun tick() {
        val st = _state.value
        if (!st.isRecording || st.demo || st.isPaused) return
        val now = System.currentTimeMillis() / 1000.0
        trustSilence()
        autoPause.tick(now, st.state)?.let { apply(it); return }
        val last = points.lastOrNull() ?: return
        if (analysing || now - last.time < 20) return
        setState(stateHold.offer(app.pistio.core.PistioCore.liveVerdict(points.toList(), currentMap(), stateHold.raw, now), now))
    }

    /**
     * A recording restored from the checkpoint (the process was killed and restarted): the same day goes on.
     * Logged as a resume, not a new start; stats, track and state come back from the saved points.
     */
    fun resumeRestored() {
        if (!restored || !_state.value.isRecording) return
        restored = false
        val last = points.lastOrNull()
        val gap = last?.let { System.currentTimeMillis() / 1000.0 - it.time }
        app.pistio.android.Diag.log("recording", "resume", mapOf("points" to points.size, "gap" to gap?.toInt()))
        startClock()
        analyse(force = true)
    }

    /** Logs a change of the live state (never every fix, never a position). */
    private fun setState(new: ActivityKind?) {
        val old = _state.value.state
        if (old == new) return
        _state.update { it.copy(state = new, activity = new ?: ActivityKind.STOPPED) }
        if (_state.value.isRecording) app.pistio.android.Diag.log("activity", "state",
            mapOf("from" to app.pistio.core.activity.LiveActivityDetector.label(old), "to" to app.pistio.core.activity.LiveActivityDetector.label(new)))
    }

    /**
     * Stats, segments, runs and the live state, worked out off the main thread. The state is only taken from a
     * recent track: a checkpoint minutes old says nothing about now ("Starting…").
     */
    private fun analyse(force: Boolean = false) {
        if (!_state.value.isRecording || analysing || points.isEmpty() || (!force && points.size <= 10)) return
        analysing = true
        lastStats = System.currentTimeMillis()
        val snapshot = points.toList()
        val map = currentMap()
        val previous = stateHold.raw
        val now = System.currentTimeMillis() / 1000.0
        scope.launch {
            val a = runCatching { withContext(Dispatchers.Default) { app.pistio.core.PistioCore.analyseLive(snapshot, map, previous, now) } }
            analysing = false
            val r = a.getOrNull() ?: return@launch
            if (!_state.value.isRecording) return@launch
            _state.update { it.copy(liveStats = r.stats, track = snapshot, segments = r.segments, runs = r.runs, timeline = r.timeline) }
            // Judged at the clock: a long silence is a stop (assumed for a restored day: never "Starting…" with fixes).
            setState(if (_state.value.isPaused) ActivityKind.STOPPED else stateHold.offer(r.verdict, now))
        }
    }

    /** Resumes the foreground service after a restart if a recording was in progress. */
    fun resumeIfNeeded() {
        if (_state.value.isRecording && !_state.value.isPaused) barometer(true)
        if (_state.value.isRecording && clock == null) startClock()
        updateService()
    }

    fun setNavigating(on: Boolean) {
        isNavigating = on
        updateService()
    }

    /** Waiting for the group at a meeting point: keeps location and alerts going with the screen off. */
    var isRegrouping = false
        private set

    fun setRegrouping(on: Boolean) {
        isRegrouping = on
        updateService()
    }

    /** Runs the location service while recording, navigating or waiting for the group, and refreshes its notification. */
    private fun updateService() {
        val wanted = (_state.value.isRecording || isNavigating || isRegrouping) && hasPermission
        when {
            wanted && serviceRunning -> RecordingService.refresh(context)
            wanted -> { RecordingService.start(context); serviceRunning = true }
            serviceRunning -> { RecordingService.stop(context); serviceRunning = false }
        }
    }

    /** Developer demo: pretend the morning so far was [demo] (see DemoDay). */
    fun loadDemo(demo: List<TrackPoint>, isDemo: Boolean = true) {
        if (!_state.value.isRecording || demo.size <= 10) return
        points.clear(); points += demo
        checkpoint.start()
        // With the map: the demo's lifts named and drawn by kind in the drawer's list.
        val a = app.pistio.core.PistioCore.analyseLive(demo, currentMap(), null, demo.last().time)
        stateHold.reset()
        val shown = stateHold.offer(a.verdict, demo.last().time)
        _state.update { it.copy(demo = isDemo, pointCount = demo.size, startedAt = demo.first().time, liveStats = a.stats, activity = shown ?: ActivityKind.STOPPED,
            state = shown, track = demo, segments = a.segments, runs = a.runs, timeline = a.timeline) }
    }

    /**
     * Automatic start with the app closed: Android 12+ may refuse to start a location service from the background.
     * The service is asked for first; only if that worked does the day start. False: nothing changed.
     */
    fun startRecordingFromBackground(): Boolean {
        if (!hasPermission || _state.value.isRecording) return false
        if (!serviceRunning) {
            val started = runCatching { RecordingService.start(context) }
            if (started.isFailure) {
                app.pistio.android.Diag.log("recording", "background_start_refused", mapOf("error" to started.exceptionOrNull()?.javaClass?.simpleName), "warn")
                return false
            }
            serviceRunning = true
        }
        app.pistio.android.Diag.log("recording", "auto_start")
        startRecording()
        return true
    }

    /** "Undo" on an automatic start: the recording is dropped, never saved. */
    fun discardRecording() {
        app.pistio.android.Diag.log("recording", "discard", mapOf("points" to points.size))
        saver.clear()
        barometer(false)
        autoPause.reset()
        clock?.cancel()
        clock = null
        points.clear()
        checkpoint.delete()
        _state.update { it.copy(isRecording = false, pointCount = 0, liveStats = SkiDayStats(), startedAt = null,
            track = emptyList(), segments = emptyList(), runs = emptyList(), timeline = emptyList(), demo = false, state = null, activity = ActivityKind.STOPPED, pause = null) }
        updateService()
    }

    fun stopRecording() {
        app.pistio.android.Diag.log("recording", "stop", mapOf("points" to points.size))
        // Finished with the phone still blind: the rides since the last fix count too.
        if (!_state.value.demo) points.lastOrNull()?.let { unseen.closing(it, System.currentTimeMillis() / 1000.0, currentMap()) }?.let { countUnseen(it); points += it }
        unseen.clear()
        if (!_state.value.isPaused) logQuality(force = true)
        saver.clear()
        barometer(false)
        autoPause.reset()
        clock?.cancel()
        clock = null
        val recorded = points.toList()
        // A made-up demo morning is never saved to the Logbook (it would pass for a real day).
        val keep = recorded.size >= 20 && !_state.value.demo
        points.clear()
        // Its last checkpoint goes under another name at once; the whole track follows below. A new day may start any moment.
        val unfiled = File(unfiledDir, "${java.util.UUID.randomUUID()}.json")
        if (keep) { unfiledDir.mkdirs(); checkpoint.moveTo(unfiled) }
        checkpoint.delete()
        _state.update { it.copy(isRecording = false, pointCount = 0, liveStats = SkiDayStats(), startedAt = null,
            track = emptyList(), segments = emptyList(), runs = emptyList(), timeline = emptyList(), demo = false, state = null, activity = ActivityKind.STOPPED, pause = null) }
        updateService()
        if (keep) {
            scope.launch {
                withContext(Dispatchers.IO) { unfiled.writeWhole(PistioJson.encodePoints(recorded)) }
                val day = withContext(Dispatchers.Default) { SkiDay.create(null, TrackSource.RECORDED, null, recorded) }
                onDayFinished?.invoke(day, unfiled)
            }
        }
    }

    /**
     * Away from the slopes the app asks for no GPS: one network-grade fix (or the last known one) says where we are,
     * for the "not at a ski area" card, Explore and arriving. Kept even when it's too rough for [ingest]; never
     * while recording (a day takes only real GPS fixes).
     */
    fun ingestCoarse(loc: Location) {
        if (_state.value.isRecording || !loc.hasAccuracy() || loc.accuracy > 3_000f) return
        if (loc.accuracy <= 50f) { ingest(listOf(loc)); return }
        val p = TrackPoint(time = loc.time / 1000.0, coordinate = Coordinate(loc.latitude, loc.longitude),
            altitude = null, horizontalAccuracy = loc.accuracy.toDouble(), speed = null)
        val last = _state.value.lastPoint
        if (last != null && last.time >= p.time) return
        _state.update { it.copy(lastPoint = p) }
        listeners.forEach { it(p) }
    }

    fun ingest(locations: List<Location>, replayed: Boolean = false) {
        if (replayPending && !replayed) return
        if (_state.value.isRecording) currentMap().let { map ->
            trustSilence()
            if (map?.id != autoPauseMap) { autoPauseMap = map?.id; autoPause.useMap(map) }
        }
        for (loc in locations) {
            if (!loc.hasAccuracy()) continue
            val p = TrackPoint(
                time = loc.time / 1000.0,
                coordinate = Coordinate(loc.latitude, loc.longitude),
                altitude = if (loc.hasAltitude()) loc.altitude else null,
                horizontalAccuracy = loc.accuracy.toDouble(),
                speed = if (loc.hasSpeed()) loc.speed.toDouble() else null,
            )
            // Every fix, poor ones too (they weigh less), decides whether to pause or resume.
            if (_state.value.isRecording && !_state.value.demo) autoPause.onFix(p, _state.value.state)?.let { apply(it) }
            if (_state.value.isRecording && !_state.value.isPaused) quality.fix(p.time, loc.accuracy <= 50f, p.altitude)
            // Discard poor fixes; they ruin speeds and run detection.
            if (loc.accuracy > 50f) continue
            if (_state.value.isRecording && !_state.value.isPaused) {
                val last = points.lastOrNull()
                if (last == null) points += p
                else if (p.time > last.time) {
                    val kept = if (_state.value.demo) p else p.copy(unseen = unseen.between(last, p, currentMap()))
                    countUnseen(kept)
                    points += kept
                }
            }
            p.altitude?.let { fusion.gps(it, if (android.os.Build.VERSION.SDK_INT >= 26 && loc.hasVerticalAccuracy()) loc.verticalAccuracyMeters.toDouble() else null) }
            _state.update { it.copy(lastPoint = p, pointCount = points.size, altitude = fusion.altitude) }
            listeners.forEach { it(p) }
        }
        if (!_state.value.isRecording || _state.value.isPaused) return
        val now = System.currentTimeMillis()
        if (now - lastStats > 10_000) analyse()
        // A demo morning is never written down: after a restart it would pass for a real one.
        if (now - lastCheckpoint > 60_000 && !_state.value.demo) {
            lastCheckpoint = now
            val snapshot = points.toList()
            val recording = checkpoint.recording
            scope.launch(Dispatchers.IO) { checkpoint.save(snapshot, recording) }
        }
    }
}

/** Foreground service that keeps GPS running with the screen off. No reception needed. */
class RecordingService : LifecycleService() {
    private val client by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private val container by lazy { (application as PistioApplication).container }
    private val tracker by lazy { container.tracker }
    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            tracker.backup.main(android.os.SystemClock.elapsedRealtime() / 1000.0)
            tracker.ingest(result.locations)
        }
    }

    /**
     * Battery Saver on: Google's location service may slow down with the screen off, and the processor may sleep between
     * fixes. The phone's own GPS listens too, and a wake lock keeps the processor on. Only then, and only while a day
     * records unpaused (battery). Where Battery Saver turns the GPS itself off, nothing helps: [GpsSaver] tells the skier.
     */
    private var backupOn = false
    private val gps by lazy { getSystemService(Context.LOCATION_SERVICE) as LocationManager }
    private val gpsListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (tracker.backup.use(android.os.SystemClock.elapsedRealtime() / 1000.0)) tracker.ingest(listOf(location))
        }
        // Without these, Android 10 and older crash when the GPS is switched off or on.
        override fun onProviderDisabled(provider: String) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        @Deprecated("Called by Android 9 and older")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
    }
    private val wakeLock by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pistio:recording").apply { setReferenceCounted(false) }
    }
    private val saverChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            backup(tracker.needsBackup)
            tracker.checkProblems()
        }
    }

    @SuppressLint("MissingPermission")
    private fun backup(on: Boolean) {
        if (on == backupOn) return
        backupOn = on
        if (on) {
            wakeLock.acquire(LONGEST_DAY_MS)
            // A phone without a GPS throws here.
            runCatching { gps.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 3f, gpsListener, Looper.getMainLooper()) }
                .onFailure { app.pistio.android.Diag.error("recording", "backup_gps_failed", it) }
        } else {
            gps.removeUpdates(gpsListener)
            if (wakeLock.isHeld) wakeLock.release()
        }
        app.pistio.android.Diag.log("recording", "backup_gps", mapOf("on" to on))
    }

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(this, saverChanged, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        // A live notification like a lock-screen widget: altitude, elapsed time, distance, where you are.
        // Re-posted only when what it shows changes (stats every ~10 s, altitude in 10 m steps).
        lifecycleScope.launch {
            tracker.state.map { s ->
                listOf(s.isRecording, s.pause, s.liveStats, s.state, s.lastPoint?.altitude?.let { (it / 10).roundToInt() }, wayHere(s)?.id)
            }.distinctUntilChanged().collect {
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
            }
        }
    }

    private fun wayHere(s: RecordingState) = s.lastPoint?.let { p -> container.mapState.value?.first?.nearestWay(p.coordinate, 40.0) }

    /**
     * On a lift, the status-bar icon is that lift's kind (a gondola, not a generic glyph); otherwise the ski icon.
     * Worked out from the same state as the drawer (LiveStatus.liftKind) when the notification is rebuilt anyway:
     * no extra updates.
     */
    private fun smallIcon(s: RecordingState): Int {
        if (!s.isRecording) return R.drawable.ic_stat_ski
        val kind = app.pistio.core.activity.LiveStatus.liftKind(s.state, s.pause, container.mapState.value?.first, s.lastPoint?.coordinate)
            ?: return R.drawable.ic_stat_ski
        return when (kind) {
            app.pistio.core.map.LiftKind.GONDOLA -> R.drawable.ic_lift_gondola
            app.pistio.core.map.LiftKind.CHAIR -> R.drawable.ic_lift_chair
            app.pistio.core.map.LiftKind.CABLE_CAR -> R.drawable.ic_lift_cable_car
            app.pistio.core.map.LiftKind.DRAG -> R.drawable.ic_lift_drag
            app.pistio.core.map.LiftKind.GENERIC -> R.drawable.ic_lift_generic
        }
    }

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_FINISH) {
            tracker.stopRecording()
            return START_NOT_STICKY
        }
        // From the notification; both end in a refresh, which comes back here with the new request.
        if (intent?.action == ACTION_PAUSE) { tracker.pause(); return START_STICKY }
        if (intent?.action == ACTION_RESUME) { tracker.resume(); return START_STICKY }
        if (intent?.action == ACTION_STOP || !tracker.hasPermission) {
            stopSelf()
            return START_NOT_STICKY
        }
        // Location only: voice requests listen while the app is on screen (no microphone service type).
        val location = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        // Started from the background (automatic start) where Android doesn't allow it: stop quietly rather than crash.
        val fg = runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), location) }
        if (fg.isFailure) {
            app.pistio.android.Diag.error("recording", "foreground_refused", fg.exceptionOrNull()!!)
            stopSelf()
            return START_NOT_STICKY
        }
        LocationUse.foreground("recording", true)
        // Paused: network-grade fixes every 30-60 s and only after moving 30 m (GPS mostly off), enough to notice
        // the skier moving off. Same foreground service and permission (no background location).
        val request = if (tracker.lowPower) {
            LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 45_000)
                .setMinUpdateIntervalMillis(30_000)
                .setMaxUpdateDelayMillis(60_000)
                .setMinUpdateDistanceMeters(30f)
                .build()
        } else {
            LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000)
                .setMinUpdateDistanceMeters(3f)
                .setWaitForAccurateLocation(false)
                .build()
        }
        client.requestLocationUpdates(request, callback, Looper.getMainLooper())
        backup(tracker.needsBackup)
        LocationUse.updating("recording", true)
        return START_STICKY
    }

    override fun onDestroy() {
        unregisterReceiver(saverChanged)
        backup(false)
        client.removeLocationUpdates(callback)
        LocationUse.updating("recording", false)
        LocationUse.foreground("recording", false)
        super.onDestroy()
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(Channels.offIcon(CHANNEL, texts.skiDayRecording, NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val st = tracker.state.value
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(smallIcon(st))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        if (!st.isRecording) {
            return b.setContentTitle(if (tracker.isNavigating) texts.guidingYouDownTheMountain else texts.waitingForYourGroup).build()
        }
        val sp = container.speech()
        val stats = st.liveStats
        val resort = container.mapState.value?.first?.name
        val here = wayHere(st)?.let { sp.shortName(it) }
        // The same state as the drawer and the watch (LiveStatus).
        val activity = if (st.isPaused) app.pistio.core.activity.LiveStatus.paused(st.pause, sp)
            else app.pistio.core.activity.LiveStatus.label(st.mode, sp)
        val altitude = (st.altitude ?: st.lastPoint?.altitude)?.takeIf { kotlin.math.abs(it) >= 0.5 }?.let { "${it.roundToInt()} m" }
        // Ski distance (runs only), the same value as the drawer's "Skied" and the watch.
        val distance = app.pistio.android.ui.Format.distance(stats.downhillDistance)
        val line = listOfNotNull(altitude, distance, sp.texts.runsWithRuns(stats.runs),
            sp.texts.topKmH((stats.topSpeed * 3.6).roundToInt())).joinToString(" · ")
        val finish = PendingIntent.getService(this, 1, Intent(this, RecordingService::class.java).setAction(ACTION_FINISH),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val pauseOrResume = PendingIntent.getService(this, 2,
            Intent(this, RecordingService::class.java).setAction(if (st.isPaused) ACTION_RESUME else ACTION_PAUSE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return b.setContentTitle(listOfNotNull(activity, here).joinToString(" · "))
            .setContentText(line)
            .setSubText(resort)
            .setStyle(NotificationCompat.BigTextStyle().bigText(line))
            // The system ticks the elapsed time itself, like the lock-screen widget's duration.
            .setUsesChronometer(true)
            .setShowWhen(true)
            .setWhen(((st.startedAt ?: (System.currentTimeMillis() / 1000.0)) * 1000).toLong())
            .addAction(0, if (st.isPaused) sp.texts.resume else sp.texts.pause, pauseOrResume)
            .addAction(0, sp.texts.finish, finish)
            .build()
    }

    companion object {
        private const val CHANNEL = Channels.RECORDING
        /** The wake lock lets go by itself after this, whatever happens. */
        private const val LONGEST_DAY_MS = 12 * 3_600_000L
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "stop"
        private const val ACTION_FINISH = "finish"
        private const val ACTION_PAUSE = "pause"
        private const val ACTION_RESUME = "resume"

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, RecordingService::class.java))

        /** Already running: update its notification (allowed from the background). */
        fun refresh(context: Context) {
            runCatching { context.startService(Intent(context, RecordingService::class.java)) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, RecordingService::class.java))
        }
    }
}
