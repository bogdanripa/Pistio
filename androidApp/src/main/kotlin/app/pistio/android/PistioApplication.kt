package app.pistio.android

import android.app.Application
import app.pistio.android.data.ContributionRepository
import app.pistio.android.data.DemoFriendsService
import app.pistio.android.data.ImportRepository
import app.pistio.android.data.LiveLocationService
import app.pistio.android.data.LocationTracker
import app.pistio.android.data.LogbookRepository
import app.pistio.android.data.ResortRepository
import app.pistio.android.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import org.osmdroid.config.Configuration

/** Holds the app-wide singletons (a tiny manual DI container). */
class PistioApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // OSM tile servers require an identifying user agent.
        Configuration.getInstance().userAgentValue = "Pistio-Android/${BuildConfigShim.VERSION}"
        Configuration.getInstance().osmdroidBasePath = cacheDir.resolve("osmdroid")
        Configuration.getInstance().osmdroidTileCache = cacheDir.resolve("osmdroid/tiles")
        container = AppContainer(this)
    }
}

class AppContainer(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settings = Settings(app)
    val tracker = LocationTracker(app, scope)
    val logbook = LogbookRepository(app.filesDir, scope)
    val resorts = ResortRepository(app, scope)
    val contributions = ContributionRepository(app.filesDir, scope)
    val importer = ImportRepository(app, logbook, scope)
    val friends: LiveLocationService = DemoFriendsService()

    init {
        tracker.onDayFinished = { day -> logbook.add(listOf(day)) }
    }
}

internal object BuildConfigShim { const val VERSION = "0.1.0" }
