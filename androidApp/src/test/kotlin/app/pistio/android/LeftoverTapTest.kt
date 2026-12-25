package app.pistio.android

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.pistio.android.ui.ignoreLeftoverTap
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The second tap on "Done" lands on the next screen: ignored there for half a second, and only when it came from the questions. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class LeftoverTapTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var taps = 0

    private fun show(fromQuestions: Boolean) {
        compose.mainClock.autoAdvance = false
        compose.setContent { Box(Modifier.ignoreLeftoverTap(fromQuestions)) { Button({ taps++ }) { Text("Explore") } } }
        compose.mainClock.advanceTimeByFrame()
    }

    private fun tap() {
        compose.onNodeWithText("Explore").performClick()
        compose.mainClock.advanceTimeByFrame()
    }

    @Test fun rightAfterTheQuestions_ignoredThenWorks() {
        show(fromQuestions = true)
        compose.mainClock.advanceTimeBy(150)
        tap()
        assertEquals(0, taps)
        compose.mainClock.advanceTimeBy(600)
        tap()
        assertEquals(1, taps)
    }

    @Test fun otherwise_worksAtOnce() {
        show(fromQuestions = false)
        tap()
        assertEquals(1, taps)
    }
}
