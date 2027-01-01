package app.pistio.android

import android.Manifest
import android.content.Context
import android.location.Location
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import app.pistio.android.data.Ability
import app.pistio.android.data.Friend
import app.pistio.android.data.SkiAreas
import app.pistio.android.data.TilePrefetch
import app.pistio.core.Coordinate
import app.pistio.core.Time
import app.pistio.core.activity.ActivityKind
import app.pistio.core.i18n.Lang
import com.google.android.gms.location.LocationServices
import com.google.android.gms.tasks.Tasks
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Shared helpers for the instrumented UI tests. Every test starts from a fresh install: the test orchestrator clears
 * the app's data (and so its runtime permissions) between tests, see androidApp/build.gradle.kts.
 *
 * Location: Play services' fused provider in mock mode (the app is made the mock-location app over the shell), and
 * the same fix handed to the tracker directly, so a test never waits on the emulator's GPS. Positions stay in the
 * test: nothing here logs a coordinate.
 */
object T {
    const val PKG = "app.pistio.android"
    val inst get() = InstrumentationRegistry.getInstrumentation()
    val ctx: Context get() = inst.targetContext
    val app get() = ctx.applicationContext as PistioApplication
    val c get() = app.container
    /** The run's one language: run_android_tests.sh draws it. Without the script each test draws its own. */
    val lang: String by lazy { InstrumentationRegistry.getArguments().getString("tourLang") ?: Lang.entries.random().tag }
    val device: UiDevice get() = UiDevice.getInstance(inst)

    /** Bucharest: no ski area within ~100 km. */
    val AWAY = Coordinate(44.4268, 26.1025)
    /** Poiana Brașov (a preset area, so it opens without a lookup): near the base of the slopes. */
    val POIANA = Coordinate(45.5930, 25.5540)
    /** A second point in Bucharest, ~3 km from [AWAY], to tell "the camera moved to me" apart from where it was. */
    val AWAY2 = Coordinate(44.4500, 26.0800)
    /** Comarnic: a town ~12 km down the valley from Sinaia's slopes, in no ski area. */
    val COMARNIC = Coordinate(45.2512, 25.6355)

    fun shell(cmd: String): String {
        val pfd = inst.uiAutomation.executeShellCommand(cmd)
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    fun grant(vararg perms: String) = perms.forEach { shell("pm grant $PKG $it") }

    fun grantLocation(background: Boolean = false) {
        grant(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (background && Build.VERSION.SDK_INT >= 29) grant(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) grant(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** Signed in (the debug build's developer account), level and name done: the app opens on the Ski tab. */
    fun signedIn(name: String = "Tester") {
        inst.runOnMainSync {
            c.account.signInDeveloper()
            c.settings.update { it.copy(askedLevel = true, askedSport = true, nameConfirmed = true, displayName = name) }
        }
    }

    /** The "Allow all the time" disclosure already answered (it would otherwise cover the screen 4 s after a fix). */
    fun disclosureAnswered() {
        ctx.getSharedPreferences("presence", Context.MODE_PRIVATE).edit().putBoolean("disclosureAsked", true).commit()
    }

    /**
     * The relief maps count as saved. On a phone whose network says "unmetered" (some emulators do, some don't) the app
     * would fetch a resort's 1,200 tiles in every test that opens it, and the test waits for all of them: 4 minutes a time.
     */
    fun mapsSaved() {
        val e = ctx.getSharedPreferences("tiles", Context.MODE_PRIVATE).edit()
        SkiAreas.catalog(ctx).areas.forEach { e.putInt(it.id, TilePrefetch.VERSION) }
        e.commit()
    }

    /** A fresh signed-in app with location allowed: the usual starting point. */
    fun ready(name: String = "Tester", at: Coordinate = AWAY) {
        grantLocation()
        disclosureAnswered()
        mapsSaved()
        signedIn(name)
        startAt(at)
    }

    /**
     * Play services keeps the last mock position across test processes (and stamps it fresh): say where I am before
     * the app first asks, and keep saying it while it starts.
     */
    fun startAt(at: Coordinate) {
        mockMode()
        mockOnly(at)
        keepMocking(at, 12)
    }

    private var mock = false

    fun mockMode() {
        if (mock) return
        shell("appops set $PKG android:mock_location allow")
        runCatching { Tasks.await(LocationServices.getFusedLocationProviderClient(ctx).setMockMode(true), 10, TimeUnit.SECONDS) }
        mock = true
    }

    fun location(c: Coordinate, accuracy: Float = 8f, altitude: Double? = null, timeMs: Long = System.currentTimeMillis(), speed: Float? = null) =
        Location("fused").apply {
            latitude = c.latitude; longitude = c.longitude; this.accuracy = accuracy; time = timeMs
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() - (System.currentTimeMillis() - timeMs) * 1_000_000
            altitude?.let { this.altitude = it; if (Build.VERSION.SDK_INT >= 26) verticalAccuracyMeters = 5f }
            speed?.let { this.speed = it }
        }

    /** I'm at [c] now: the fused provider says so (for the app's own one-fix requests) and the tracker gets it at once. */
    fun at(c: Coordinate, accuracy: Float = 8f) {
        mockMode()
        mocking.incrementAndGet()
        val loc = location(c, accuracy)
        runCatching { Tasks.await(LocationServices.getFusedLocationProviderClient(ctx).setMockLocation(loc), 10, TimeUnit.SECONDS) }
        inst.runOnMainSync { this.c.tracker.ingestCoarse(loc) }
    }

    /** Only the fused provider moves (the app finds out when it asks: the location button, the presence check). */
    fun mockOnly(c: Coordinate) {
        mockMode()
        runCatching { Tasks.await(LocationServices.getFusedLocationProviderClient(ctx).setMockLocation(location(c)), 10, TimeUnit.SECONDS) }
    }

    /** Keeps the fused provider answering [c] for [seconds] (a one-fix request waits for a new fix). */
    fun keepMocking(c: Coordinate, seconds: Int) {
        val mine = mocking.incrementAndGet() // a newer call takes over
        Thread {
            val end = System.currentTimeMillis() + seconds * 1000L
            while (System.currentTimeMillis() < end && mocking.get() == mine) { mockOnly(c); Thread.sleep(1000) }
        }.start()
    }

    private val mocking = java.util.concurrent.atomic.AtomicInteger()

    /** Launches Pistio with no splash hold (it would cover the first taps). */
    fun launch(): ActivityScenario<MainActivity> {
        shell("setprop debug.pistio.splash 0")
        // A notification shade left open by an earlier test covers the app and the system permission dialogs.
        shell("cmd statusbar collapse")
        return ActivityScenario.launch(MainActivity::class.java)
    }

    /** Screenshot to /data/local/tmp/pistio-shots/<name>.png (pulled by androidApp/uitest/run_android_tests.sh). */
    fun shot(name: String) {
        shell("mkdir -p /data/local/tmp/pistio-shots")
        val tag = "api${Build.VERSION.SDK_INT}-${device.displayWidth}x${device.displayHeight}"
        shell("screencap -p /data/local/tmp/pistio-shots/android-$name-$tag.png")
    }

    /** Waits until the map has been still long enough for the app to have noticed (it does after a second). */
    fun mapRests(s: ActivityScenario<MainActivity>, idle: () -> Unit) {
        val end = System.currentTimeMillis() + 20_000
        var last: Pair<Coordinate?, Double?>? = null
        var since = System.currentTimeMillis()
        while (System.currentTimeMillis() < end) {
            idle()
            val now = mapCenter(s) to mapSpanKm(s)
            if (now != last) { last = now; since = System.currentTimeMillis() }
            if (System.currentTimeMillis() - since > 2_500) return
            Thread.sleep(200)
        }
    }

    /** Moves the map like a pan and a zoom out: centred on [c] at [zoom]. */
    fun panMap(s: ActivityScenario<MainActivity>, c: Coordinate, zoom: Double, y: Float? = null) {
        s.onActivity { a ->
            fun find(v: View): org.osmdroid.views.MapView? = when (v) {
                is org.osmdroid.views.MapView -> v
                is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
                else -> null
            }
            find(a.window.decorView)?.let { m -> m.controller.setZoom(zoom); m.controller.setCenter(org.osmdroid.util.GeoPoint(c.latitude, c.longitude))
                if (y != null) m.scrollBy(0, (m.height / 2f - y).toInt()) }
        }
    }

    /** Made-up friends within a few metres of [at], until the friends server answers again. */
    fun friendsHere(names: List<String>, at: Coordinate) {
        val field = c.friends.javaClass.getDeclaredField("_friends").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (field.get(c.friends) as MutableStateFlow<List<Friend>>).value = names.mapIndexed { i, name ->
            Friend("tour-$i", name, Ability.INTERMEDIATE, Coordinate(at.latitude + i * 0.00004, at.longitude),
                Time.now() - 20 - i * 60, ActivityKind.STOPPED, null)
        }
    }

    /** A finger on the map, [dp] above where it shows [at]. */
    fun tapMapAbove(s: ActivityScenario<MainActivity>, at: Coordinate, dp: Int) {
        var x = 0; var y = 0
        s.onActivity { a ->
            fun find(v: View): org.osmdroid.views.MapView? = when (v) {
                is org.osmdroid.views.MapView -> v
                is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
                else -> null
            }
            find(a.window.decorView)?.let { m ->
                val p = m.projection.toPixels(org.osmdroid.util.GeoPoint(at.latitude, at.longitude), null)
                val o = IntArray(2).also(m::getLocationOnScreen)
                x = o[0] + p.x; y = o[1] + p.y - (dp * m.resources.displayMetrics.density).toInt()
            }
        }
        device.click(x, y)
    }

    /** East–west kilometres the map shows (its width: a portrait screen is twice as tall). */
    fun mapSpanKm(s: ActivityScenario<MainActivity>): Double? {
        var out: Double? = null
        s.onActivity { a ->
            fun find(v: View): org.osmdroid.views.MapView? = when (v) {
                is org.osmdroid.views.MapView -> v
                is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
                else -> null
            }
            find(a.window.decorView)?.boundingBox?.let { out = it.longitudeSpan * 111.32 * kotlin.math.cos(Math.toRadians(it.centerLatitude)) }
        }
        return out
    }

    /** The osmdroid map's centre, from the view tree (for "the camera moved to me"). */
    fun mapCenter(s: ActivityScenario<MainActivity>): Coordinate? {
        var out: Coordinate? = null
        s.onActivity { a ->
            fun find(v: View): org.osmdroid.views.MapView? = when (v) {
                is org.osmdroid.views.MapView -> v
                is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
                else -> null
            }
            find(a.window.decorView)?.mapCenter?.let { out = Coordinate(it.latitude, it.longitude) }
        }
        return out
    }

    /** Waits for the system permission dialog and taps the button with one of [labels] (they differ by Android version). */
    fun tapSystem(vararg labels: String, timeoutMs: Long = 10_000): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            for (l in labels) {
                val o = device.findObject(By.text(java.util.regex.Pattern.compile(l, java.util.regex.Pattern.CASE_INSENSITIVE)))
                if (o != null) { o.click(); return true }
            }
            Thread.sleep(300)
        }
        return false
    }

    fun systemShows(label: String, timeoutMs: Long = 8_000): Boolean =
        device.wait(Until.hasObject(By.text(java.util.regex.Pattern.compile(label, java.util.regex.Pattern.CASE_INSENSITIVE))), timeoutMs) == true

    val ALLOW = arrayOf("While using the app", "Only this time", "ALLOW", "Allow")
    val DENY = arrayOf("Don.t allow", "DENY", "Deny")
}

fun ComposeTestRule.waitFor(m: SemanticsMatcher, timeoutMs: Long = 20_000) {
    waitUntil(timeoutMs) { onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
}

fun ComposeTestRule.waitGone(m: SemanticsMatcher, timeoutMs: Long = 20_000) {
    waitUntil(timeoutMs) { onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
}

fun ComposeTestRule.waitText(text: String, timeoutMs: Long = 20_000, substring: Boolean = true) = waitFor(hasText(text, substring = substring, ignoreCase = true), timeoutMs)

fun ComposeTestRule.exists(m: SemanticsMatcher): Boolean = onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

fun ComposeTestRule.has(text: String): Boolean = exists(hasText(text, substring = true, ignoreCase = true))

fun ComposeTestRule.tag(t: String): SemanticsNodeInteraction = onNode(hasTestTag(t), useUnmergedTree = true)

fun ComposeTestRule.desc(d: String): SemanticsNodeInteraction = onNode(hasContentDescription(d), useUnmergedTree = false)

/** Tapping a text: the first clickable node that has it (or contains a node with it). */
fun ComposeTestRule.tapText(text: String, substring: Boolean = false) {
    waitText(text, substring = substring)
    onAllNodes(hasText(text, substring = substring, ignoreCase = true))[0].performClickSafe()
}

/** Tapping a tab by its name: under its icon, or only said by TalkBack on a short phone. */
fun ComposeTestRule.tapTab(name: String) {
    val tab = (hasContentDescription(name) or hasText(name)) and isSelectable()
    waitUntil(20_000) { onAllNodes(tab).fetchSemanticsNodes().isNotEmpty() }
    onAllNodes(tab)[0].performClick()
}

/** Scrolls it into view first when it's in a scrolling list or column (Settings, the resort page). */
fun SemanticsNodeInteraction.performClickSafe(): SemanticsNodeInteraction {
    runCatching { performScrollTo() }
    return performClick()
}

/** A screenshot of the screen when a test fails: /data/local/tmp/pistio-shots/android-FAIL-<test>-…png. */
class FailShot : org.junit.rules.TestWatcher() {
    override fun failed(e: Throwable?, d: org.junit.runner.Description) { runCatching { T.shot("FAIL-${d.methodName}") } }
}
