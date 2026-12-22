package app.pistio.android

import android.app.Application
import android.os.Build
import app.pistio.android.data.PistioServer
import app.pistio.core.Time
import app.pistio.core.telemetry.CrashTrace
import app.pistio.core.telemetry.LogBuffer
import app.pistio.core.telemetry.Telemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Diagnostic logging: structured events kept on disk and sent in batches every minute and when the app goes
 * to the background. Offline, or before the server knows /api/logs (404), they simply wait. No GPS tracks
 * (positions only rounded to ~100 m), no tokens or emails (see [Telemetry]). A crash is written to disk as
 * it happens and sent on the next launch.
 */
object Diag {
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
        file = File(app.filesDir, "diag-buffer.json").also { f -> synchronized(buffer) { buffer.load(runCatching { f.readText() }.getOrNull()) } }
        crashFile = File(app.filesDir, "diag-crash.txt")
        // Last run's crash, if any.
        crashFile?.takeIf { it.exists() }?.let { f ->
            log("crash", "previous_run", mapOf("trace" to f.readText()), "error")
            f.delete()
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { crashFile?.writeText("build $build ($version)\n" + CrashTrace.clean(e.stackTraceToString())) }
            runCatching { synchronized(buffer) { file?.writeText(buffer.encode()) } }
            previous?.uncaughtException(t, e)
        }
        log("app", "start", mapOf("device" to "${Build.MANUFACTURER} ${Build.MODEL}", "android" to Build.VERSION.RELEASE))
        runCatching { exitReasons(app) }
        scope.launch(Dispatchers.IO) {
            // In the pocket, logs go up every 15 minutes instead of every minute (battery).
            while (true) { delay(60_000); if (foreground || Time.now() - lastFlush > 15 * 60) flush() }
        }
    }

    fun log(category: String, event: String, data: Map<String, Any?> = emptyMap(), level: String = "info") {
        val e = runCatching { Telemetry.event(Time.now(), level, category, event, area(), data) }.getOrNull() ?: return
        synchronized(buffer) { buffer.add(e) }
        // Logcat gets the sanitized event (positions rounded as for the server), never the raw data.
        if (level == "error") android.util.Log.w("Pistio", "$category/$event ${e.data}") else android.util.Log.d("Pistio", if (BuildConfig.DEBUG) "$category/$event ${e.data}" else "$category/$event")
    }

    fun error(category: String, event: String, t: Throwable, data: Map<String, Any?> = emptyMap()) =
        log(category, event, data + mapOf("error" to "${t.javaClass.simpleName}: ${t.message}", "at" to t.stackTrace.take(4).joinToString(" < ")), "error")

    /** On background, and every minute. */
    fun flushSoon() { scope?.launch(Dispatchers.IO) { flush() } }

    /**
     * Sends what's waiting, one batch at a time (the lock and [LogBuffer.claim] keep it to one send at once).
     * A batch leaves the buffer only after a 2xx, and the buffer is saved right after each one, so neither a
     * retry nor a restart sends it again (the server drops repeats by id too).
     */
    /** The app is on screen. */
    @Volatile var foreground = true
    @Volatile private var lastFlush = 0.0

    suspend fun flush() = lock.withLock {
        val s = server ?: return@withLock
        lastFlush = Time.now()
        while (true) {
            val batch = synchronized(buffer) { buffer.claim(100) }
            if (batch.isEmpty()) break
            val ok = runCatching { s.postLogs(Telemetry.logsBody(batch, deviceId, "android", version, build)) }.getOrDefault(false)
            synchronized(buffer) { if (ok) buffer.sent(batch) else buffer.failed(batch) }
            save()
            if (!ok) break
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

    private fun save() { runCatching { synchronized(buffer) { file?.writeText(buffer.encode()) } } }
}


/** Product analytics through [Diag]: screens, their time on screen, and one summary per session. No positions. */
object Usage {
    @Volatile private var sessionStart = 0.0
    @Volatile private var screens = 0
    private val open = java.util.concurrent.ConcurrentHashMap<String, Double>()

    fun sessionStarted() { sessionStart = Time.now(); screens = 0 }

    fun sessionEnded() {
        if (sessionStart <= 0) return
        Diag.log("app", "session", mapOf("duration_s" to (Time.now() - sessionStart).toInt(), "screens" to screens))
        sessionStart = 0.0
    }

    fun opened(name: String, from: String?) {
        screens++
        open[name] = Time.now()
        Diag.log("ui", "screen", mapOf("name" to name, "from" to from))
    }

    fun closed(name: String) {
        val at = open.remove(name) ?: return
        Diag.log("ui", "screen_close", mapOf("name" to name, "duration_s" to (Time.now() - at).toInt()))
    }

    fun tap(control: String, data: Map<String, Any?> = emptyMap()) = Diag.log("ui", "tap", mapOf("control" to control) + data)
}
