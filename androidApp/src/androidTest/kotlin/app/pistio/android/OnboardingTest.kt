package app.pistio.android

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** First launch: sign-in with no prompts, location from "Turn on location", "How do you ski?" with the "Your name" step and its validation. */
@RunWith(AndroidJUnit4::class)
class OnboardingTest {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val failShot = FailShot()

    private fun granted(p: String) = ContextCompat.checkSelfPermission(T.ctx, p) == PackageManager.PERMISSION_GRANTED

    @Test fun firstLaunch_allowLocation_thenSignInScreen() {
        T.launch()
        // Nothing is asked over the sign-in screen: location comes from "Turn on location", when someone wants it.
        rule.waitText("Sign in with Google")
        assertFalse("no prompt at launch", T.systemShows(T.ALLOW.first(), 3_000))
        T.shot("signin")
        rule.onNode(hasText("Developer sign-in", substring = true)).assertIsEnabled()
        rule.tapText("Developer sign-in", substring = true)
        rule.waitText("How do you ski?")
        rule.tapText("Skip")
        rule.waitText("Where are you skiing?")
        T.shot("away-find-me")
        Thread.sleep(600) // touches right after the first questions are ignored
        rule.tapText("TURN ON LOCATION")
        assertTrue("location prompt", T.tapSystem(*T.ALLOW))
        rule.waitGone(hasText("TURN ON LOCATION"))
        assertTrue(granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    @Test fun firstLaunch_denyLocation_appStillUsable() {
        T.launch()
        rule.waitText("Sign in with Google")
        assertFalse(granted(Manifest.permission.ACCESS_FINE_LOCATION))
        rule.tapText("Developer sign-in", substring = true)
        rule.waitText("How do you ski?")
        rule.tapText("Skip")
        // No location: the Ski tab still opens, and says what location is for.
        rule.waitText("Where are you skiing?")
        Thread.sleep(600) // touches right after the first questions are ignored
        rule.tapText("TURN ON LOCATION")
        assertTrue("location prompt", T.tapSystem(*T.DENY))
        assertFalse(granted(Manifest.permission.ACCESS_FINE_LOCATION))
        rule.waitText("Explore resorts")
    }

    @Test fun reviewerSignInDialog_opensAndCancels() {
        T.grantLocation()
        T.launch()
        rule.waitText("Sign in with Google")
        rule.tapText("App reviewer? Sign in with email")
        rule.waitText("Reviewer sign-in")
        // Sign in stays off until both fields are filled.
        rule.onNode(hasText("Sign in", substring = false)).assertIsNotEnabled()
        rule.tapText("Cancel")
        rule.waitGone(hasText("Reviewer sign-in"))
    }

    /** Past onboarding, on the Ski screen: the away card, or START if the emulator's last fix is at a resort. */
    private fun onSkiScreen() = rule.waitUntil(30_000) { rule.has("EXPLORE RESORTS") || rule.has("START") }

    @Test fun nameStep_validatesAndSaves() {
        T.grantLocation()
        T.disclosureAnswered()
        T.launch()
        rule.waitText("Sign in with Google")
        rule.tapText("Developer sign-in", substring = true)
        rule.waitText("How do you ski?")
        rule.waitText("Your name")
        T.shot("onboarding-name")
        val field = rule.onNode(hasSetTextAction())
        // Suggested from the account ("Developer").
        rule.waitFor(hasText("Developer"))

        field.performTextClearance()
        field.performTextInput("A")
        rule.waitText("At least 2 letters")
        // Done never looks dead: without a usable name it stays on the questions, with the name field in sight.
        rule.tapText("Done")
        rule.onNode(hasText("At least 2 letters")).assertIsDisplayed()
        assertFalse(T.c.settings.current.askedLevel)

        field.performTextClearance()
        field.performTextInput("ana@example.com")
        rule.waitText("Just your name, no email or link")
        rule.tapText("Done")
        assertFalse(T.c.settings.current.askedLevel)
        T.shot("onboarding-name-invalid")

        field.performTextClearance()
        field.performTextInput("Ana Maria")
        rule.waitText("Friends see this name")

        rule.tapText("Advanced", substring = true)
        rule.tapText("Skis")
        rule.tapText("Done")
        onSkiScreen()
        val s = T.c.settings.current
        assertEquals("Ana Maria", s.displayName)
        assertTrue(s.nameConfirmed)
        assertTrue(s.askedLevel)
        assertEquals("ADVANCED", s.ability.name)
        assertEquals("SKI", s.sport?.name)
        assertEquals("ALLOW", s.routePrefs.green.name)
    }

    @Test fun nameStep_skipKeepsSuggestion() {
        T.grantLocation()
        T.disclosureAnswered()
        T.launch()
        rule.tapText("Developer sign-in", substring = true)
        rule.waitText("How do you ski?")
        rule.tapText("Skip")
        onSkiScreen()
        assertTrue(T.c.settings.current.askedLevel)
        assertEquals("Developer", T.c.settings.current.displayName)
    }

    @Test fun existingUser_saysSkisOrSnowboardOnce() {
        T.grantLocation()
        T.disclosureAnswered()
        T.inst.runOnMainSync {
            T.c.account.signInDeveloper()
            T.c.settings.update { it.copy(askedLevel = true, askedSport = false, nameConfirmed = true, displayName = "Bogdan") }
        }
        T.launch()
        rule.waitText("Skis or snowboard?")
        rule.tapText("Snowboard")
        onSkiScreen()
        val s = T.c.settings.current
        assertTrue(s.askedSport)
        assertEquals("SNOWBOARD", s.sport?.name)
        assertEquals("PREFER_AVOID", s.routePrefs.green.name)
    }

    @Test fun existingUser_confirmsName() {
        T.grantLocation()
        T.disclosureAnswered()
        T.inst.runOnMainSync {
            T.c.account.signInDeveloper()
            T.c.settings.update { it.copy(askedLevel = true, askedSport = true, nameConfirmed = false, displayName = "x") }
        }
        T.launch()
        rule.waitText("Is this your name?")
        val field = rule.onNode(hasSetTextAction())
        field.performTextClearance()
        field.performTextInput("http://spam.example")
        rule.onNode(hasText("Continue")).assertIsNotEnabled()
        field.performTextClearance()
        field.performTextInput("Bogdan")
        rule.tapText("Continue")
        onSkiScreen()
        assertEquals("Bogdan", T.c.settings.current.displayName)
    }
}
