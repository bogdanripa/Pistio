package app.pistio.android

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The "Allow all the time" disclosure (Google Play's prominent disclosure) once after the first fix, and notifications. */
@RunWith(AndroidJUnit4::class)
class PermissionsTest {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val failShot = FailShot()

    private fun granted(p: String) = ContextCompat.checkSelfPermission(T.ctx, p) == PackageManager.PERMISSION_GRANTED
    private val asked get() = T.ctx.getSharedPreferences("presence", 0).getBoolean("disclosureAsked", false)

    private fun disclosureShown() {
        T.grantLocation()
        T.signedIn()
        T.startAt(T.AWAY)
        T.launch()
        T.at(T.AWAY)
        rule.waitText("Pistio collects location data", 20_000)
        rule.waitText("even when the app is closed or not in use")
    }

    @SdkSuppress(minSdkVersion = 29)
    @Test fun backgroundDisclosure_decline() {
        disclosureShown()
        T.shot("disclosure")
        rule.tapText("No thanks")
        rule.waitGone(hasText("Pistio collects location data", substring = true))
        assertTrue("asked once", asked)
        assertFalse(granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
        rule.waitText("EXPLORE RESORTS")
    }

    /** START pressed right after allowing location: nothing while the day runs, and the question once it's over. */
    @SdkSuppress(minSdkVersion = 29)
    @Test fun backgroundDisclosure_waitsForTheDayToEnd() {
        T.grantLocation()
        T.signedIn()
        T.startAt(T.AWAY)
        T.inst.runOnMainSync { T.c.tracker.startRecording() }
        T.launch()
        T.at(T.AWAY)
        Thread.sleep(8_000)
        assertFalse("not while recording", rule.has("Pistio collects location data"))
        assertFalse("still to be asked", asked)
        T.inst.runOnMainSync { T.c.tracker.discardRecording() }
        rule.waitText("Pistio collects location data", 20_000)
        assertFalse("not answered yet", asked)
        rule.tapText("No thanks")
        rule.waitGone(hasText("Pistio collects location data", substring = true))
        assertTrue("answered", asked)
    }

    /** "Continue" yesterday, but not "Allow all the time" on Android's page: asked once more, and "No thanks" ends it. */
    @SdkSuppress(minSdkVersion = 29)
    @Test fun backgroundDisclosure_onceMoreAfterAYesThatDidNotTurnItOn() {
        val prefs = T.ctx.getSharedPreferences("presence", 0)
        prefs.edit().putBoolean("disclosureAsked", true).putLong("disclosureYesAt", System.currentTimeMillis() - 13 * 3600_000L).commit()
        disclosureShown()
        rule.tapText("No thanks")
        rule.waitGone(hasText("Pistio collects location data", substring = true))
        assertFalse("not a third time", prefs.contains("disclosureYesAt"))
    }

    @SdkSuppress(minSdkVersion = 29)
    @Test fun backgroundDisclosure_accept_allowAllTheTime() {
        disclosureShown()
        rule.tapText("Continue")
        // Android 10: a dialog with "Allow all the time". 11+: the app's location settings page with the same choice.
        assertTrue("system choice", T.tapSystem("Allow all the time", timeoutMs = 15_000))
        if (Build.VERSION.SDK_INT >= 30) T.device.pressBack()
        rule.waitUntil(20_000) { granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
        rule.waitGone(hasText("Pistio collects location data", substring = true), 20_000)
        assertTrue(T.c.presence.hasBackgroundPermission)
        // The ski day starts by itself now: More > Notifications has no "Needs … Allow all the time" link.
        rule.tapTab("More")
        rule.tapText("Notifications")
        rule.waitText("Start my ski day automatically")
        assertFalse(rule.has("Needs location"))
    }

    @SdkSuppress(minSdkVersion = 29)
    @Test fun backgroundDisclosure_accept_thenRefuseInSystem() {
        disclosureShown()
        rule.tapText("Continue")
        if (Build.VERSION.SDK_INT >= 30) {
            assertTrue(T.systemShows("Allow all the time", 15_000))
            T.device.pressBack()
        } else assertTrue(T.tapSystem(*T.DENY, "Keep while app is in use", timeoutMs = 15_000))
        // Refused: the disclosure says how, with Open settings.
        rule.waitText("Open settings", 20_000)
        assertFalse(granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
        rule.tapText("No thanks")
        rule.waitGone(hasText("Open settings"))
    }

    @SdkSuppress(maxSdkVersion = 28)
    @Test fun oldAndroid_noDisclosure_backgroundComesWithLocation() {
        T.grantLocation()
        T.signedIn()
        T.launch()
        T.at(T.AWAY)
        rule.waitText("EXPLORE RESORTS")
        Thread.sleep(6_000)
        assertFalse(rule.has("Pistio collects location data"))
        assertTrue(T.c.presence.hasBackgroundPermission)
    }

    @SdkSuppress(minSdkVersion = 33)
    @Test fun notifications_askedWhenTheDayMayStartByItself() {
        T.grant(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        T.signedIn()
        T.startAt(T.AWAY)
        T.launch()
        T.at(T.AWAY)
        rule.waitText("Pistio collects location data", 20_000)
        assertFalse("not at launch", granted(Manifest.permission.POST_NOTIFICATIONS))
        rule.tapText("Continue")
        assertTrue("system choice", T.tapSystem("Allow all the time", timeoutMs = 15_000))
        T.device.pressBack()
        assertTrue("notification prompt", T.tapSystem("^Allow$", timeoutMs = 10_000))
        rule.waitUntil(10_000) { granted(Manifest.permission.POST_NOTIFICATIONS) }
    }
}
