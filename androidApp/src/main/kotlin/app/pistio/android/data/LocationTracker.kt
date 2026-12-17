package app.pistio.android.data

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.Looper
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
    val activity: ActivityKind = ActivityKind.STOPPED,
    val lastPoint: TrackPoint? = null,
    /** When this ski day's recording started (epoch seconds). */
    val startedAt: Double? = null,
    /** Today's track as of the last stats update, its skiing / lift stretches and its runs (the live drawer and map). */
    val track: List<TrackPoint> = emptyList(),
    val segments: List<app.pistio.core.activity.ActivitySegment> = emptyList(),
    val runs: List<app.pistio.core.activity.RunSummary> = emptyList(),
    /** Started from a made-up demo morning: nothing from it is shared. */
    val demo: Boolean = false,
    /** Barometric altitude anchored by GPS (see AltitudeFusion), or GPS alone on phones without a barometer. */
    val altitude: Double? = null,
)

/**
 * Collects GPS fixes (from the foreground map or the recording service), computes live stats and
 * checkpoints the in-progress day to disk so a crash or a killed process doesn't lose it.
 */
class LocationTracker(private val context: Context, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(RecordingState())
    val state: StateFlow<RecordingState> = _state.asStateFlow()

    var onDayFinished: ((SkiDay) -> Unit)? = null
    /** Every accepted fix (recording or not), for route progress and live sharing. */
    val listeners = mutableListOf<(TrackPoint) -> Unit>()

    private val points = mutableListOf<TrackPoint>()
    private var lastStats = 0L
    private var lastCheckpoint = 0L
    private val checkpoint = File(context.filesDir, "recording/in-progress.json")
    /** GPS also runs in the background while a route is being followed, for voice guidance. */
    var isNavigating = false
        private set
    private var serviceRunning = false

    init {
        // Resume a recording interrupted by the process being killed.
        if (checkpoint.exists()) {
            runCatching { PistioJson.decodePoints(checkpoint.readText()) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let {
                points += it
                _state.value = RecordingState(isRecording = true, pointCount = it.size, lastPoint = it.last(), startedAt = it.first().time)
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
            fusion.barometer(app.pistio.core.activity.AltitudeFusion.pressureAltitude(e.values[0].toDouble()))
        }
        override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) = Unit
    }
    private var baroOn = false
    private fun barometer(on: Boolean) {
        if (on == baroOn) return
        val sensor = sensors?.getDefaultSensor(android.hardware.Sensor.TYPE_PRESSURE) ?: return
        if (on) sensors.registerListener(baroListener, sensor, 1_000_000) else sensors.unregisterListener(baroListener)
        baroOn = on
    }

    fun startRecording() {
        app.pistio.android.Diag.log("recording", "start")
        points.clear()
        barometer(true)
        _state.value = RecordingState(isRecording = true, lastPoint = _state.value.lastPoint, startedAt = System.currentTimeMillis() / 1000.0)
        updateService()
    }

    /** Resumes the foreground service after a restart if a recording was in progress. */
    fun resumeIfNeeded() { if (_state.value.isRecording) barometer(true); updateService() }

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
    fun loadDemo(demo: List<TrackPoint>) {
        if (!_state.value.isRecording || demo.size <= 10) return
        points.clear(); points += demo
        val a = app.pistio.core.PistioCore.analyse(demo)
        _state.update { it.copy(demo = true, pointCount = demo.size, startedAt = demo.first().time, liveStats = a.stats, activity = a.activity,
            track = demo, segments = a.segments, runs = a.runs) }
    }

    fun stopRecording() {
        app.pistio.android.Diag.log("recording", "stop", mapOf("points" to points.size))
        barometer(false)
        val recorded = points.toList()
        points.clear()
        checkpoint.delete()
        _state.update { it.copy(isRecording = false, pointCount = 0, liveStats = SkiDayStats(), startedAt = null,
            track = emptyList(), segments = emptyList(), runs = emptyList(), demo = false) }
        updateService()
        if (recorded.size >= 20) {
            scope.launch {
                val day = withContext(Dispatchers.Default) { SkiDay.create(null, TrackSource.RECORDED, null, recorded) }
                onDayFinished?.invoke(day)
            }
        }
    }

    fun ingest(locations: List<Location>) {
        for (loc in locations) {
            // Discard poor fixes; they ruin speeds and run detection.
            if (!loc.hasAccuracy() || loc.accuracy > 50f) continue
            val p = TrackPoint(
                time = loc.time / 1000.0,
                coordinate = Coordinate(loc.latitude, loc.longitude),
                altitude = if (loc.hasAltitude()) loc.altitude else null,
                horizontalAccuracy = loc.accuracy.toDouble(),
                speed = if (loc.hasSpeed()) loc.speed.toDouble() else null,
            )
            if (_state.value.isRecording) {
                val last = points.lastOrNull()
                if (last == null || p.time > last.time) points += p
            }
            p.altitude?.let { fusion.gps(it, if (android.os.Build.VERSION.SDK_INT >= 26 && loc.hasVerticalAccuracy()) loc.verticalAccuracyMeters.toDouble() else null) }
            _state.update { it.copy(lastPoint = p, pointCount = points.size, altitude = fusion.altitude) }
            listeners.forEach { it(p) }
        }
        if (!_state.value.isRecording) return
        val now = System.currentTimeMillis()
        if (now - lastStats > 10_000 && points.size > 10) {
            lastStats = now
            val snapshot = points.toList()
            scope.launch {
                val a = withContext(Dispatchers.Default) { app.pistio.core.PistioCore.analyse(snapshot) }
                _state.update { it.copy(liveStats = a.stats, activity = a.activity, track = snapshot, segments = a.segments, runs = a.runs) }
            }
        }
        // A demo morning is never written down: after a restart it would pass for a real one.
        if (now - lastCheckpoint > 60_000 && !_state.value.demo) {
            lastCheckpoint = now
            val snapshot = points.toList()
            scope.launch(Dispatchers.IO) {
                checkpoint.parentFile?.mkdirs()
                checkpoint.writeText(PistioJson.encodePoints(snapshot))
            }
        }
    }
}

/** Foreground service that keeps GPS running with the screen off. No reception needed. */
class RecordingService : LifecycleService() {
    private val client by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private val container by lazy { (application as PistioApplication).container }
    private val tracker by lazy { container.tracker }
    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) = tracker.ingest(result.locations)
    }

    override fun onCreate() {
        super.onCreate()
        // A live notification like a lock-screen widget: altitude, elapsed time, distance, where you are.
        // Re-posted only when what it shows changes (stats every ~10 s, altitude in 10 m steps).
        lifecycleScope.launch {
            tracker.state.map { s ->
                listOf(s.isRecording, s.liveStats, s.activity, s.lastPoint?.altitude?.let { (it / 10).roundToInt() }, wayHere(s)?.id)
            }.distinctUntilChanged().collect {
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
            }
        }
    }

    private fun wayHere(s: RecordingState) = s.lastPoint?.let { p -> container.mapState.value?.first?.nearestWay(p.coordinate, 40.0) }

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_FINISH) {
            tracker.stopRecording()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP || !tracker.hasPermission) {
            stopSelf()
            return START_NOT_STICKY
        }
        // Microphone too, so voice requests work with the screen off (when the permission was given).
        val mic = Build.VERSION.SDK_INT >= 30 && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val location = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(),
                if (mic) location or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else location)
        } catch (e: SecurityException) {
            // Microphone use can't start from the background; keep GPS going without it.
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), location)
        }
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000)
            .setMinUpdateDistanceMeters(3f)
            .setWaitForAccurateLocation(false)
            .build()
        client.requestLocationUpdates(request, callback, Looper.getMainLooper())
        return START_STICKY
    }

    override fun onDestroy() {
        client.removeLocationUpdates(callback)
        super.onDestroy()
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.recording_channel), NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val st = tracker.state.value
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_ski)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        if (!st.isRecording) {
            return b.setContentTitle(getString(if (tracker.isNavigating) R.string.guiding_title else R.string.regroup_title)).build()
        }
        val sp = container.speech()
        val stats = st.liveStats
        val resort = container.mapState.value?.first?.name
        val here = wayHere(st)?.let { sp.shortName(it) }
        val activity = when (st.activity) {
            ActivityKind.SKIING -> sp.t("Skiing", "Schiezi")
            ActivityKind.LIFT -> sp.t("On a lift", "Pe instalație")
            else -> sp.t("Stopped", "Oprit")
        }
        val altitude = st.lastPoint?.altitude?.let { "${it.roundToInt()} m" }
        val distance = if (stats.totalDistance >= 1000) "%.1f km".format(stats.totalDistance / 1000) else "${stats.totalDistance.roundToInt()} m"
        val line = listOfNotNull(altitude, distance, sp.t("${stats.runs} runs", "${stats.runs} coborâri"),
            sp.t("top ${(stats.topSpeed * 3.6).roundToInt()} km/h", "maxim ${(stats.topSpeed * 3.6).roundToInt()} km/h")).joinToString(" · ")
        val finish = PendingIntent.getService(this, 1, Intent(this, RecordingService::class.java).setAction(ACTION_FINISH),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return b.setContentTitle(listOfNotNull(activity, here).joinToString(" · "))
            .setContentText(line)
            .setSubText(resort)
            .setStyle(NotificationCompat.BigTextStyle().bigText(line))
            // The system ticks the elapsed time itself, like the lock-screen widget's duration.
            .setUsesChronometer(true)
            .setShowWhen(true)
            .setWhen(((st.startedAt ?: (System.currentTimeMillis() / 1000.0)) * 1000).toLong())
            .addAction(0, sp.t("Finish", "Închei"), finish)
            .build()
    }

    companion object {
        private const val CHANNEL = "recording"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "stop"
        private const val ACTION_FINISH = "finish"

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
