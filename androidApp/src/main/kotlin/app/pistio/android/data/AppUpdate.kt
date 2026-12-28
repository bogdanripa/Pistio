package app.pistio.android.data

import android.content.Context
import android.os.Build
import app.pistio.android.BuildConfig
import app.pistio.android.Diag
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "A new version is available": this build and where it came from (Google Play, or the website's APK), and the
 * newest build on that channel (GET /api/app/latest). Asked when the app comes to the front, at most every few
 * hours, never on a timer (battery).
 */
class AppUpdate(private val context: Context, private val server: PistioServer) {
    data class Available(val version: String, val build: Int, val url: String)

    private val prefs = context.getSharedPreferences("update", Context.MODE_PRIVATE)
    private val _available = MutableStateFlow<Available?>(null)
    val available: StateFlow<Available?> = _available.asStateFlow()
    private var lastCheck = 0L

    /** The banner was closed: not again for this build. */
    fun dismiss() {
        _available.value?.let { prefs.edit().putInt("dismissed", it.build).apply() }
        _available.value = null
    }

    /** Instrumented UI tests only (debug builds never ask the server): the banner as if a newer build were out. */
    @androidx.annotation.VisibleForTesting
    fun showForTest(a: Available) { _available.value = a }

    suspend fun check() {
        val channel = channel(context) ?: return
        if (System.currentTimeMillis() - lastCheck < 4 * 3600_000L || Connectivity.forcedOffline) return
        // No answer (no signal yet): asked again the next time the app comes to the front.
        val latest = server.latestBuild(channel) ?: return
        lastCheck = System.currentTimeMillis()
        val (version, build, url) = latest
        Diag.log("update", "checked", mapOf("latest" to build, "channel" to channel))
        if (build <= BUILD || build <= prefs.getInt("dismissed", 0)) { _available.value = null; return }
        _available.value = Available(version, build, url)
        Diag.log("update", "available", mapOf("build" to build, "channel" to channel))
    }

    companion object {
        val BUILD: Int get() = BuildConfig.VERSION_CODE

        /** play (installed by Google Play) or apk (the website); null for a developer build (no banner, no push). */
        fun channel(context: Context): String? {
            if (BuildConfig.DEBUG) return null
            val installer = runCatching {
                if (Build.VERSION.SDK_INT >= 30) context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
                else @Suppress("DEPRECATION") context.packageManager.getInstallerPackageName(context.packageName)
            }.getOrNull()
            return if (installer == "com.android.vending") "play" else "apk"
        }
    }
}
