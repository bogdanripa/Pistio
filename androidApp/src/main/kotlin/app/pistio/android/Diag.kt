package app.pistio.android

import android.app.Application
import android.os.Build
import app.pistio.android.data.LogUpload
import app.pistio.android.data.PistioServer
import app.pistio.core.Time
import app.pistio.core.routing.RoutePreview
import app.pistio.core.telemetry.CrashTrace
import app.pistio.core.telemetry.FirstSteps
import app.pistio.core.telemetry.LagMeter
import app.pistio.core.telemetry.LogBuffer
import app.pistio.core.telemetry.Telemetry
import app.pistio.core.telemetry.UsageTrail
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Diagnostic logging: structured events kept on disk and sent in batches every minute and when the app goes
 * to the background. Offline, or before the server knows /api/logs (404), they simply wait. No GPS tracks
 * (positions only rounded to ~100 m), no tokens or emails (see [Telemetry]). A crash is written to disk as
 * it happens and sent on the next launch. The main thread never waits for any of it: it notes the time and hands the
 * event to [thread], which does the rest (Bogdan, 30 Dec 2026: "all logs should be async. Should not impact performance").
 */
object Diag {
    /** Every event is made and kept here, in the order they happened. */
    private val thread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "pistio-log").apply { isDaemon = true } }

    private val buffer = LogBuffer()
    private var file: File? = null
    private var crashFile: File? = null
    private var server: PistioServer? = null
    private var scope: CoroutineScope? = null
    private val lock = Mutex()
    private var deviceId = "unknown"
    private var version = "?"
    private var build = "?"
    /** The ski area the app is at, for every event. */
    var area: () -> String? = { null }

    fun init(app: Application, server: PistioServer, deviceId: String, scope: CoroutineScope) {
        this.server = server; this.scope = scope; this.deviceId = deviceId
        runCatching {
            val info = app.packageManager.getPackageInfo(app.packageName, 0)
            version = info.versionName ?: "?"
            build = (if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()).toString()
        }
        val left = File(app.filesDir, "diag-buffer.json")
        file = left
        // Thousands of events after a day offline: read off the main thread, before what's logged meanwhile.
        scope.launch(Dispatchers.IO) {
            val text = runCatching { left.readText() }.getOrNull()
            val before = LogBuffer().also { it.load(text) }.snapshot()
            synchronized(buffer) { buffer.putBefore(before) }
            loaded.complete(Unit)
            saveSoon()
        }
        val crash = File(app.filesDir, "diag-crash.txt")
        crashFile = crash
        // Last run's crash, if any.
        onThread {
            if (crash.exists()) {
                log("crash", "previous_run", mapOf("trace" to crash.readText()), "error")
                crash.delete()
            }
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { crashFile?.writeText("build $build ($version)\n" + CrashTrace.clean(e.stackTraceToString())) }
            // What was logged just before it is kept too.
            settle(1)
            // A crash in the first moments: what the last run left is read first, or this run's events couldn't be kept.
            runCatching { runBlocking { withTimeoutOrNull(2_000) { loaded.await() } } }
            save()
            previous?.uncaughtException(t, e)
        }
        this.app = app
        onThread { started(app) }
        scope.launch(Dispatchers.IO) {
            // In the pocket, logs go up every 15 minutes instead of every minute (battery).
            while (true) { delay(60_000); if (foreground || Time.now() - lastFlush > 15 * 60) flush(slowly = foreground) }
        }
    }

    private fun started(app: Application) {
        val known = app.getSharedPreferences("first_steps", android.content.Context.MODE_PRIVATE)
        val fresh = !known.contains("openedAt") && runCatching {
            app.packageManager.getPackageInfo(app.packageName, 0).let { it.firstInstallTime == it.lastUpdateTime }
        }.getOrDefault(false)
        if (!known.contains("openedAt")) known.edit().putLong("openedAt", System.currentTimeMillis()).putBoolean("fresh", fresh).apply()
        log("app", "start", mapOf("device" to "${Build.MANUFACTURER} ${Build.MODEL}", "android" to Build.VERSION.RELEASE, "fresh" to fresh,
            "signed_in" to app.getSharedPreferences("account", android.content.Context.MODE_PRIVATE).contains("account"),
            "language" to java.util.Locale.getDefault().toLanguageTag(),
            "low_power" to (app.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true)))
        runCatching { exitReasons(app) }
    }

    /** Runs [work] on the log thread, after everything logged so far. A failure there never reaches the app. */
    fun onThread(work: () -> Unit) { runCatching { thread.execute { runCatching(work) } } }

    /** Waits (at most [seconds]) until everything logged so far is in the buffer. Never on the main thread, but for a crash. */
    private fun settle(seconds: Long) { runCatching { thread.submit {}.get(seconds, java.util.concurrent.TimeUnit.SECONDS) } }

    fun log(category: String, event: String, data: Map<String, Any?> = emptyMap(), level: String = "info") = later(category, event, level) { data }

    /** The same with [data] worked out on the log thread, for what takes a moment to measure or put together. Null: nothing to log after all. */
    fun later(category: String, event: String, level: String = "info", data: () -> Map<String, Any?>?) {
        val at = Time.now()
        val place = runCatching { area() }.getOrNull()
        onThread { data()?.let { add(at, level, category, event, place, it) } }
    }

    private fun add(at: Double, level: String, category: String, event: String, place: String?, data: Map<String, Any?>) {
        val e = Telemetry.event(at, level, category, event, place, data)
        synchronized(buffer) { buffer.add(e) }
        saveSoon()
        FirstSteps.of(category, event, data)?.let(::first)
        // Logcat gets the sanitized event (positions rounded as for the server), never the raw data.
        if (level == "error") android.util.Log.w("Pistio", "$category/$event ${e.data}") else android.util.Log.d("Pistio", if (BuildConfig.DEBUG) "$category/$event ${e.data}" else "$category/$event")
    }

    fun error(category: String, event: String, t: Throwable, data: Map<String, Any?> = emptyMap()) =
        later(category, event, "error") { data + mapOf("error" to "${t.javaClass.simpleName}: ${t.message}", "at" to t.stackTrace.take(4).joinToString(" < ")) }

    /** On background, and every minute. */
    fun flushSoon() { scope?.launch(Dispatchers.IO) { flush(slowly = foreground) } }

    /** The app is on screen. */
    @Volatile var foreground = true
    @Volatile private var lastFlush = 0.0
    /** What the last run left is in [buffer]: before that nothing is sent, and its file isn't written over. */
    private val loaded = CompletableDeferred<Unit>()

    /**
     * Sends what's waiting, one batch at a time (the lock and [LogBuffer.claim] keep it to one send at once).
     * A batch leaves the buffer only after a 2xx, and the buffer is saved after it, so neither a retry nor a
     * restart sends it again (the server drops repeats by id too).
     * [slowly], while the app is on screen: a few at a time, with a rest in between. In the background all at once, so
     * the phone can go back to sleep. True when nothing is left waiting.
     */
    suspend fun flush(slowly: Boolean = false): Boolean {
        val s = server ?: return false
        loaded.await()
        lastFlush = Time.now()
        while (true) {
            // The rest is outside the lock: leaving the app sends what's left without waiting for it.
            val slow = slowly && foreground
            val ok = lock.withLock {
                val batch = synchronized(buffer) { buffer.claim(if (slow) LogBuffer.SLOW_BATCH else 100) }
                if (batch.isEmpty()) return true
                val sent = runCatching { s.postLogs(Telemetry.logsBody(batch, deviceId, "android", version, build)) }.getOrDefault(false)
                synchronized(buffer) { if (sent) buffer.sent(batch) else buffer.failed(batch) }
                if (slow) saveSoon() else save()
                sent
            }
            if (!ok) return false
            if (slow) delay(LogBuffer.SLOW_REST * 1000L)
        }
    }

    /**
     * Crashes and ANRs Android recorded since the last launch (ApplicationExitInfo, Android 11+): each reported once,
     * an ANR with its trace from the main thread on. Our own handler catches Kotlin crashes; this also sees ANRs,
     * native crashes and the system killing us.
     */
    private fun exitReasons(app: Application) {
        if (Build.VERSION.SDK_INT < 30) return
        val am = app.getSystemService(android.app.ActivityManager::class.java) ?: return
        val prefs = app.getSharedPreferences("diag", android.content.Context.MODE_PRIVATE)
        val since = prefs.getLong("exitSeen", 0)
        val infos = am.getHistoricalProcessExitReasons(app.packageName, 0, 10).filter { it.timestamp > since }
        if (infos.isEmpty()) {
            // A fresh install has no history: count from now, so its very first crash is reported.
            if (since == 0L) prefs.edit().putLong("exitSeen", System.currentTimeMillis()).apply()
            return
        }
        prefs.edit().putLong("exitSeen", infos.maxOf { it.timestamp }).apply()
        // The first launch with this code: remember where we are, don't dump history.
        if (since == 0L) return
        for (i in infos) {
            val kind = when (i.reason) {
                android.app.ApplicationExitInfo.REASON_CRASH -> "crash"
                android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "crash_native"
                android.app.ApplicationExitInfo.REASON_ANR -> "anr"
                android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "low_memory"
                android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive_resources"
                android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "init_failure"
                else -> continue
            }
            val trace = if (kind == "anr") runCatching { i.traceInputStream?.bufferedReader()?.use { r -> CrashTrace.mainThread(r.readText()) } }.getOrNull() else null
            log("crash", "exit", mapOf("kind" to kind, "description" to i.description?.take(200), "importance" to i.importance,
                "agoS" to ((System.currentTimeMillis() - i.timestamp) / 1000), "pss" to i.pss, "trace" to trace), if (kind == "low_memory") "warn" else "error")
        }
    }

    private var app: Application? = null
    private val saving = java.util.concurrent.atomic.AtomicBoolean(false)

    /** On disk within a few seconds, so what led up to the phone ending the app isn't lost with it. */
    private fun saveSoon() {
        val s = scope ?: return
        if (!saving.compareAndSet(false, true)) return
        s.launch(Dispatchers.IO) { delay(LogBuffer.saveDelay(synchronized(buffer) { buffer.size }) * 1000L); saving.set(false); save() }
    }

    /**
     * The first time this install gets this far ([FirstSteps]): once, with how long it took. `fresh`: installed with this,
     * not updated from a build that didn't count yet.
     */
    private fun first(step: String) {
        val known = app?.getSharedPreferences("first_steps", android.content.Context.MODE_PRIVATE) ?: return
        val nth = synchronized(this) {
            if (known.contains("step_$step")) return
            val n = known.getInt("count", 0) + 1
            known.edit().putBoolean("step_$step", true).putInt("count", n).apply()
            n
        }
        log(FirstSteps.CATEGORY, "step", mapOf("step" to step, "since_open_s" to ((System.currentTimeMillis() - known.getLong("openedAt", 0)) / 1000).toInt(),
            "fresh" to known.getBoolean("fresh", false), "nth" to nth))
    }

    /**
     * The app left the screen: sends now, and if there was no signal, Android sends the rest once there is one, also when
     * nobody opens Pistio again (LogUpload).
     */
    fun flushOnLeaving() {
        val s = scope ?: return
        s.launch(Dispatchers.IO) {
            settle(2) // the visit's own summary was logged just now
            save()
            flush()
            if (synchronized(buffer) { buffer.size } > 0) app?.let { LogUpload.schedule(it) }
        }
    }

    /** Never on the main thread, but for a crash. */
    private fun save() {
        if (!loaded.isCompleted) return
        runCatching { synchronized(saving) { val events = synchronized(buffer) { buffer.snapshot() }; file?.writeText(LogBuffer.encode(events)) } }
    }
}


/**
 * What people do, through [Diag]: screens, their time on screen, the controls used on them, one summary per visit.
 * The same names and fields as on the iPhone ([UsageTrail]). No positions, no texts.
 */
object Usage {
    /** Both only on the log thread. */
    private val trail = UsageTrail()
    private val lag = LagMeter()
    @Volatile private var lastMove = 0.0

    /** The screen on top. Only on the log thread ([Diag.later]). */
    val screen: String get() = trail.screen

    fun sessionStarted() { val now = Time.now(); Diag.onThread { trail.sessionStarted(now) } }

    fun sessionEnded() {
        val now = Time.now()
        Lag.left()
        Diag.later("app", "session") { trail.sessionEnded(now) }
        Diag.later("perf", "response") { lag.visitEnded() }
    }

    fun opened(name: String, from: String?) { val now = Time.now(); Diag.later("ui", "screen") { trail.opened(name, now, from) } }

    fun closed(name: String) { val now = Time.now(); Diag.later("ui", "screen_close") { trail.closed(name, now) } }

    /** A control used, with the screen it's on. Every button, row and tap area says so (tools/usage/check.py). How fast the app answered is timed too ([Lag]). */
    fun tap(control: String, data: Map<String, Any?> = emptyMap()) {
        Lag.tapped(control)
        Diag.later("ui", "tap") { data + trail.tap(control) }
    }

    /** The same in a route preview: under its own name, which never carries the ski area. Not timed: "perf" events do carry it. */
    fun previewTap(control: String) = Diag.later(RoutePreview.LOG, "tap") { trail.tap(control) }

    /** [control] was answered on screen [ms] after the tap: logged by itself only when slow, and in the visit's summary. */
    fun answered(control: String, ms: Int, waited: Int?) = Diag.later("perf", "slow_tap", "warn") { lag.tap(control, trail.screen, ms, waited) }

    /** The app stood still for [ms]. */
    fun froze(ms: Int, control: String?, sinceTap: Int?) = Diag.later("perf", "freeze", "warn") { lag.freeze(ms, trail.screen, control, sinceTap) }

    /** Android's share sheet opened with an "invite", "group", "event", "badge" or "day" (it doesn't say if it was sent; the iPhone's does). */
    fun shareOpened(what: String) = Diag.log("share_sheet", "opened", mapOf("what" to what))

    /** A setting changed: what it is now, never a name or another text of theirs. */
    fun setting(name: String, value: Any?) = Diag.later("ui", "setting") { mapOf("name" to UsageTrail.snake(name), "value" to value) }

    /** The map moved by hand: at most every 20 seconds, and how far in, not where. */
    fun mapMoved(metresAcross: Double) {
        val now = Time.now()
        if (now - lastMove < 20) return
        lastMove = now
        Diag.log("ui", "map_moved", mapOf("across_km" to metresAcross / 1000))
    }
}
