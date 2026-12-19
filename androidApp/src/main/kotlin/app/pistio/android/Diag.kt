package app.pistio.android

import android.app.Application
import android.os.Build
import app.pistio.android.data.PistioServer
import app.pistio.core.Time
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
            log("crash", "previous_run", mapOf("trace" to f.readText().take(3000)), "error")
            f.delete()
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { crashFile?.writeText("${e.javaClass.name}: ${e.message}\n" + e.stackTraceToString().take(6000)) }
            runCatching { synchronized(buffer) { file?.writeText(buffer.encode()) } }
            previous?.uncaughtException(t, e)
        }
        log("app", "start", mapOf("device" to "${Build.MANUFACTURER} ${Build.MODEL}", "android" to Build.VERSION.RELEASE))
        scope.launch(Dispatchers.IO) {
            // In the pocket, logs go up every 15 minutes instead of every minute (battery).
            while (true) { delay(60_000); if (foreground || Time.now() - lastFlush > 15 * 60) flush() }
        }
    }

    fun log(category: String, event: String, data: Map<String, Any?> = emptyMap(), level: String = "info") {
        val e = runCatching { Telemetry.event(Time.now(), level, category, event, area(), data) }.getOrNull() ?: return
        synchronized(buffer) { buffer.add(e) }
        if (level == "error") android.util.Log.w("Pistio", "$category/$event $data") else android.util.Log.d("Pistio", "$category/$event")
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

    private fun save() { runCatching { synchronized(buffer) { file?.writeText(buffer.encode()) } } }
}
