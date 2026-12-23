package app.pistio.android

import android.content.Intent
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.pistio.android.data.LocationUse
import app.pistio.android.data.PresenceManager
import app.pistio.core.Coordinate
import app.pistio.core.map.ResortInfo
import com.google.android.gms.location.LocationServices
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

/**
 * Build 33: location only while a day is recording (or the app is on screen). In the background, away, exploring or
 * at a ski area before the day starts, the app has no location request and no foreground service (`location
 * bg_state`). At the ski area the morning is watched with lift-base geofences only; a lift-base transition starts a
 * short precise burst that starts the day on a lift ride, or ends by itself.
 */
@RunWith(AndroidJUnit4::class)
class PresenceTest {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val failShot = FailShot()

    @After fun tearDown() {
        PresenceManager.hourOverride = null
        PresenceManager.burstTimeoutMs = 5 * 60_000L
    }

    /** Home, then the bg_state logged as the app went to the background. */
    private fun backgroundState(): Map<String, Any?> {
        LocationUse.lastBgState = null
        T.device.pressHome()
        val end = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < end) {
            LocationUse.lastBgState?.let { return it }
            Thread.sleep(200)
        }
        throw AssertionError("no location bg_state after Home")
    }

    private fun assertQuiet(state: String, s: Map<String, Any?>) {
        assertEquals("$state: location updates in the background ($s)", false, s["updating"])
        assertEquals("$state: foreground service in the background ($s)", false, s["fgs"])
        assertEquals(false, s["recording"])
        assertEquals(false, s["burst"])
    }

    private fun serviceRunning(name: String): Boolean =
        T.shell("dumpsys activity services ${T.PKG}").lines().any { it.contains("ServiceRecord") && it.contains(name) }

    /** This test's own log lines (after its marker; the log isn't cleared, so a failure keeps the evidence). */
    private val marker = "presence-test-" + System.nanoTime()

    private fun pistioLog(pattern: String): List<String> {
        val lines = T.shell("logcat -d -s Pistio:*").lines()
        val from = lines.indexOfLast { it.contains(marker) }.coerceAtLeast(0)
        return lines.drop(from).filter { Regex(pattern).containsMatchIn(it) }
    }

    /** At Poiana in skiing hours (10:00 for the app), "Allow all the time", automatic start on (the default). */
    private fun atPoianaMorning() {
        android.util.Log.d("Pistio", marker)
        T.grantLocation(background = true)
        PresenceManager.hourOverride = 10
        T.ready(at = T.POIANA)
        T.launch()
        T.at(T.POIANA)
        // Poiana's map open. Polled, not a Compose wait: with "Allow all the time" the arrival check at launch can show
        // an animated arrival card, and Compose's idle wait then never returns.
        val end = System.currentTimeMillis() + 150_000
        while (System.currentTimeMillis() < end && T.c.mapState.value?.first?.id != "poiana-brasov") Thread.sleep(500)
        assertEquals("poiana-brasov", T.c.mapState.value?.first?.id)
    }

    /** The background check at Poiana (what an arrival geofence runs): the lift-base fences come up. */
    private fun armLiftFences(): List<String> {
        runBlocking { T.c.presence.check("debug", T.location(T.POIANA, 10f, 1000.0)) }
        val end = System.currentTimeMillis() + 60_000
        // Logged once Play services has answered: they're up, or it refused them (lift_fences_failed, with its code).
        while (System.currentTimeMillis() < end && pistioLog("presence/lift_fences").isEmpty()) Thread.sleep(500)
        val n = T.c.presence.liftFenceCount
        assertTrue("lift fences armed at Poiana ($n): " + pistioLog("presence/(lift_fences|check|refresh|arm)").takeLast(8)
            .joinToString(" | ") { it.substringAfter("Pistio  : ").take(200) }, n in 1..20)
        return T.c.presence.liftFenceIds
    }

    private fun mock(c: Coordinate, alt: Double) {
        T.mockMode()
        runCatching {
            Tasks.await(LocationServices.getFusedLocationProviderClient(T.ctx).setMockLocation(T.location(c, 5f, alt)), 10, TimeUnit.SECONDS)
        }
    }

    // ------------------------------------------------------------------ (a) background state

    @Test fun background_away_noLocation() {
        T.ready()
        T.launch()
        T.at(T.AWAY)
        rule.waitFor(hasTestTag("away_card"))
        assertQuiet("away", backgroundState())
    }

    @Test fun background_exploring_noLocation() {
        T.ready()
        T.launch()
        T.at(T.AWAY)
        rule.waitFor(hasTestTag("away_card"))
        val poiana = ResortInfo.preset("poiana-brasov")!!
        T.ctx.startActivity(Intent(T.ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(app.pistio.android.data.FreshSnow.EXTRA_RESORT, true)
            .putExtra(app.pistio.android.data.FreshSnow.EXTRA_LAT, poiana.box.center.latitude)
            .putExtra(app.pistio.android.data.FreshSnow.EXTRA_LON, poiana.box.center.longitude)
            .putExtra(app.pistio.android.data.FreshSnow.EXTRA_AREA, "Poiana Brașov"))
        rule.tapText("Open slope map")
        rule.waitFor(hasTestTag("exploring_bar"), 120_000)
        assertQuiet("exploring", backgroundState())
    }

    @Test fun background_atResortBeforeTheDay_liftFencesOnly() {
        atPoianaMorning()
        armLiftFences()
        val s = backgroundState()
        assertQuiet("at a resort, not recording", s)
        assertTrue("lift fences stay armed ($s)", (s["liftFences"] as Int) > 0)
        assertFalse(serviceRunning("BurstService"))
        assertFalse(serviceRunning("RecordingService"))
    }

    @Test fun background_recording_keepsGps() {
        T.ready(at = T.POIANA)
        T.launch()
        T.at(T.POIANA)
        rule.waitFor(hasTestTag("start_panel"), 120_000)
        rule.tapText("START")
        rule.waitFor(hasTestTag("recording_panel"))
        val s = backgroundState()
        assertEquals("recording: GPS on ($s)", true, s["updating"])
        assertEquals("recording: its service ($s)", true, s["fgs"])
        assertEquals(true, s["recording"])
        assertTrue(serviceRunning("RecordingService"))
        T.inst.runOnMainSync { T.c.tracker.discardRecording() }
    }

    // ------------------------------------------------------------------ (b) lift fences and the burst

    /**
     * In the background: a lift-base EXIT (the geofence receiver's own call) starts the burst; Android's short
     * allowance for a geofence event has run out by the time the lift ride shows, and the recording service still
     * starts (from the burst's foreground service). Then "Started your ski day" with Undo.
     */
    @Test fun liftFence_exit_climb_autoStartsWithUndo() {
        atPoianaMorning()
        val fence = armLiftFences().first()
        T.device.pressHome()
        Thread.sleep(2_000)
        // What Play services grants a geofence PendingIntent (a background app may start a foreground service).
        T.shell("cmd deviceidle tempwhitelist -d 10000 ${T.PKG}")
        T.inst.runOnMainSync { T.c.presence.onLiftFence("exit", fence) }
        assertTrue("burst running", T.c.presence.bursting)
        Thread.sleep(1_500)
        assertTrue(serviceRunning("BurstService"))
        assertTrue(pistioLog("presence/burst_start").isNotEmpty())
        Thread.sleep(12_000) // the allowance is over
        // Riding a chairlift up: 30 m up per 150 m (gradient 0.2), a fix every 1.5 s.
        val bottom = Coordinate(45.5900, 25.5550)
        val top = Coordinate(45.5990, 25.5400)
        for (i in 0..14) {
            val f = i / 14.0
            mock(Coordinate(bottom.latitude + (top.latitude - bottom.latitude) * f, bottom.longitude + (top.longitude - bottom.longitude) * f), 1000.0 + 300 * f)
            Thread.sleep(1_500)
            if (T.c.tracker.state.value.isRecording) break
        }
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end && !T.c.tracker.state.value.isRecording) Thread.sleep(500)
        val started = pistioLog("presence/auto_start")
        assertTrue("auto start: $started; ${pistioLog("presence/|recording/").takeLast(12).joinToString(" | ") { it.substringAfter("Pistio  : ").take(160) }}",
            T.c.tracker.state.value.isRecording)
        assertTrue(pistioLog("""presence/burst_end.*result="?lift""").isNotEmpty())
        assertFalse("burst over", T.c.presence.bursting)
        assertEquals("lift fences down while recording", 0, T.c.presence.liftFenceCount)
        Thread.sleep(1_500)
        assertTrue(serviceRunning("RecordingService"))
        assertFalse(serviceRunning("BurstService"))
        val n = T.shell("dumpsys notification --noredact")
        assertTrue("Started your ski day notification", n.contains("Started your ski day"))
        assertTrue("with Undo", n.contains("Undo"))
        T.shot("autostart-burst-notification")
        T.inst.runOnMainSync { T.c.presence.undoAutoStart("test") }
        assertFalse(T.c.tracker.state.value.isRecording)
    }

    /** Standing at the lift base (flat fixes): the burst ends after its timeout, no day, back to the fences. */
    @Test fun liftFence_enter_flat_timesOutWithoutRecording() {
        atPoianaMorning()
        val fence = armLiftFences().first()
        PresenceManager.burstTimeoutMs = 12_000
        T.inst.runOnMainSync { T.c.presence.onLiftFence("enter", fence) }
        assertTrue(T.c.presence.bursting)
        val end = System.currentTimeMillis() + 25_000
        var i = 0
        while (System.currentTimeMillis() < end && T.c.presence.bursting) {
            mock(Coordinate(45.5900 + (i++ % 3) * 0.00002, 25.5550), 1000.0)
            Thread.sleep(1_000)
        }
        assertFalse("burst ended", T.c.presence.bursting)
        assertFalse("no day", T.c.tracker.state.value.isRecording)
        assertNotNull(pistioLog("""presence/burst_end.*result="?timeout""").firstOrNull())
        Thread.sleep(1_500)
        assertFalse("burst service stopped", serviceRunning("BurstService"))
        assertTrue("back to the fences", T.c.presence.liftFenceCount > 0)
        // The same fence again at once: cooling down, no new burst.
        T.inst.runOnMainSync { T.c.presence.onLiftFence("enter", fence) }
        assertFalse(T.c.presence.bursting)
        assertQuiet("after the burst", backgroundState())
    }
}
