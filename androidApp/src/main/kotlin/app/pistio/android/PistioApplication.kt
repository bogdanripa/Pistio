package app.pistio.android

import android.app.Application
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import org.osmdroid.config.Configuration
import app.pistio.android.data.Connectivity

/** Holds the app-wide singletons (a tiny manual DI container). */
class PistioApplication : Application() {
    lateinit var container: AppContainer
        private set

    /** Activities on screen. Location in a foreground service needs one visible when the service starts. */
    private var visibleActivities = 0
    val isVisible: Boolean get() = visibleActivities > 0

    override fun onCreate() {
        super.onCreate()
        // OSM tile servers require an identifying user agent.
        Configuration.getInstance().userAgentValue = "Pistio-Android/${BuildConfigShim.VERSION}"
        // Map tiles live with the app's files, not in the cache Android may clear when storage runs low: a ski
        // area's relief saved for offline must still be there on the mountain.
        Configuration.getInstance().osmdroidBasePath = filesDir.resolve("osmdroid")
        Configuration.getInstance().osmdroidTileCache = filesDir.resolve("osmdroid/tiles")
        Configuration.getInstance().tileFileSystemCacheMaxBytes = 300L * 1024 * 1024
        Configuration.getInstance().tileFileSystemCacheTrimBytes = 250L * 1024 * 1024
        // The old cache location (before tiles moved to files/): cleared once, off the main thread.
        cacheDir.resolve("osmdroid").takeIf { it.exists() }?.let { old -> Thread { runCatching { old.deleteRecursively() } }.start() }
        app.pistio.android.data.Connectivity.start(this)
        app.pistio.android.data.Channels.moveOld(this)
        container = AppContainer(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: android.app.Activity) { visibleActivities++ }
            override fun onActivityStopped(a: android.app.Activity) { visibleActivities = (visibleActivities - 1).coerceAtLeast(0) }
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) {}
            override fun onActivityResumed(a: android.app.Activity) { container.presence.logAccess(); container.voiceOutput.own.check() }
            override fun onActivityPaused(a: android.app.Activity) {}
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {}
        })
        container.scope.launch {
            combine(container.settings.state, container.notificationSettings.current) { settings, prefs ->
                Triple(settings.autoStartDay, settings.skiDayReminders, prefs.arrival)
            }.distinctUntilChanged().collect { container.presence.logAccess() }
        }
        runCatching { container.presence.refresh() }
        // Every time the app goes to the background: which location requests are still on, and why (location bg_state).
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) runCatching { container.presence.logBgState() }
            if (e == androidx.lifecycle.Lifecycle.Event.ON_START) runCatching { container.presence.checkHere() }
        })
    }
}

internal object BuildConfigShim { const val VERSION = "0.1.0" }
