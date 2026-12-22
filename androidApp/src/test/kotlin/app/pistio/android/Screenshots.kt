package app.pistio.android

import app.pistio.core.Coordinate
import app.pistio.core.social.Sighting
import android.Manifest
import android.location.Location
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.pistio.android.ui.PistioRoot
import app.pistio.android.ui.PistioTheme
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.MapWay
import app.pistio.core.importing.ImportFile
import app.pistio.core.importing.TrackImporter
import app.pistio.core.Time
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File

/**
 * Screenshots of the real app (real view model, real Campiglio map) rendered on the JVM:
 *
 *     PISTIO_OSM_JSON=campiglio.json ./gradlew :androidApp:testDebugUnitTest --tests '*Screenshots*'
 *
 * Images land in androidApp/build/screenshots. Skipped without map data.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class Screenshots {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<PistioApplication>()
    private val out = File(System.getProperty("user.dir"), "build/screenshots").apply { mkdirs() }
    private lateinit var vm: AppViewModel

    @Before
    fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        vm = AppViewModel(app)
    }

    private fun loadCampiglio(): Boolean {
        val src = System.getenv("PISTIO_OSM_JSON")?.let(::File)?.takeIf { it.exists() } ?: return false
        val info = ResortInfo.presets.first { it.id == "madonna-di-campiglio" }
        File(app.filesDir, "resorts").mkdirs()
        src.copyTo(File(app.filesDir, "resorts/${info.id}.json"), overwrite = true)
        // As if Pistio noticed we'd arrived: it picks the area and greets us.
        app.container.autoResort.open(info)
        waitFor { vm.mapState.value != null }
        return true
    }

    private fun standAt(lat: Double, lon: Double, alt: Double = 2090.0) {
        val l = Location("gps").apply {
            latitude = lat; longitude = lon; altitude = alt; accuracy = 6f; time = System.currentTimeMillis(); speed = 0f
        }
        vm.tracker.ingest(listOf(l))
    }

    private fun waitFor(timeoutMs: Long = 120_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!ok()) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(50)
            check(System.currentTimeMillis() < end) { "timed out" }
        }
    }

    private fun shot(name: String, settleMs: Long = 1500) {
        val end = System.currentTimeMillis() + settleMs
        while (System.currentTimeMillis() < end) { ShadowLooper.idleMainLooper(); compose.waitForIdle(); Thread.sleep(100) }
        compose.onRoot().captureRoboImage(File(out, "$name.png").path)
    }

    /** Offline relief tiles (OpenTopoMap/{z}/{x}/{y}.png in a zip) so the map isn't a grey grid. */
    private fun installTiles() {
        val zip = System.getenv("PISTIO_TILES_ZIP")?.let(::File)?.takeIf { it.exists() } ?: return
        val dir = org.osmdroid.config.Configuration.getInstance().osmdroidBasePath.apply { mkdirs() }
        zip.copyTo(File(dir, "tiles.zip"), overwrite = true)
    }

    /** The skier's own .skiz/.gpx days (local only, never committed) for the logbook shots. */
    private fun importTracks() {
        val dir = System.getenv("PISTIO_TRACKS")?.let(::File)?.takeIf { it.isDirectory } ?: return
        val files = dir.walkTopDown().filter { it.isFile && (it.extension == "skiz" || it.extension == "gpx") }
            .map { ImportFile(it.name, it.readBytes()) }.toList()
        val results = TrackImporter().importFiles(files, emptySet(), Time.now())
        kotlinx.coroutines.runBlocking { vm.logbook.add(results.flatMap { it.days }) }
    }

    private fun way(test: (MapWay) -> Boolean) = vm.mapState.value!!.first.ways.values.first(test)

    @Test
    fun tour() {
        installTiles()
        vm.account.continueAsDeveloper()
        compose.setContent { PistioTheme { PistioRoot(vm) } }
        shot("01-first-open")
        if (!loadCampiglio()) return
        standAt(46.2295, 10.8262) // Campiglio village, by the Spinale gondola
        shot("02-ski-home", 6000)

        // A crew of 3 out of a bigger friends list: the map and alerts follow the crew.
        val social = app.container.social
        listOf("demo-0" to "Ana", "demo-1" to "Mihai", "demo-2" to "Ioana", "f-3" to "Radu", "f-4" to "Elena", "f-5" to "Vlad",
            "f-6" to "Sorin", "f-7" to "Maria").forEach { (id, name) -> social.addFriendForDemo(id, name) }
        social.createGroup("Campiglio crew", listOf("demo-0", "demo-1", "demo-2"), vm.userId, "Me", activate = true)
        app.container.autoResort.dismissWelcome()
        // George (well, Ana) skis up after a long while apart.
        app.container.nearby.check(Coordinate(46.2295, 10.8262),
            listOf(Sighting("demo-0", "Ana", Coordinate(46.2302, 10.8270), Time.now(), "Spinale gondola")),
            true, true, app.container.speech())
        shot("02b-friend-nearby", 3000)
        app.container.nearby.dismiss()

        // Tap a lift: Fortini.
        vm.selectedWay.value = way { it.isLift && (it.name ?: "").contains("Fortini", ignoreCase = true) }
        shot("03-lift-details", 4000)
        // Tap a slope: red 53 / any red with a ref.
        vm.selectedWay.value = way { !it.isLift && it.ref == "53" }
        shot("04-slope-details", 4000)
        vm.selectedWay.value = null
        // Tap a hut with toilets.
        vm.selectedPoi.value = vm.mapState.value!!.first.pointsOfInterest.firstOrNull { it.hasToilets && it.servesFood && it.name != null }
        shot("05-hut-details", 3000)
        vm.selectedPoi.value = null

        vm.tracker.startRecording()
        standAt(46.2330, 10.8180, 2100.0)
        shot("06-recording", 4000)
        vm.tracker.stopRecording()

        vm.tab.value = Tab.FRIENDS
        shot("07-friends")
        runCatching { compose.onNodeWithText("Plan where to meet").performClick(); shot("08-meet-up") }
        importTracks()
        vm.tab.value = Tab.LOGBOOK
        shot("09-logbook", 3000)
        runCatching { compose.onAllNodesWithText("Dec 16", substring = true)[0].performClick(); shot("10-logbook-day", 4000) }
        vm.tab.value = Tab.MORE
        shot("11-more")
        runCatching { compose.onNodeWithText("Report a problem").performClick(); shot("12-report-problem") }
    }
}
