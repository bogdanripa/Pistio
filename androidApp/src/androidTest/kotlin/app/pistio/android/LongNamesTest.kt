package app.pistio.android

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.pistio.core.Coordinate
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Long names at the largest font scale (2.0), in English and Romanian: nothing that names a place or a person may be
 * cut off (iPhone parity: PistioUITests/LongNamesUITests).
 *
 * How a cut is found: every Text on screen answers `GetTextLayoutResult`; a text that was ellipsized
 * (`isLineEllipsized`) or needed more lines than it may use (`didExceedMaxLines`) fails the test with the full text
 * it should have shown. That covers every Text in the tree, not a hand-picked list, sheets included.
 *
 * Mayrhofen Hippach (mock location on the Penken) and its "Red 66 Rastkogel Panoramaabfahrt"; the demo group with
 * long names (`setprop debug.pistio.longnames 1`, see SocialRepository.debugGroup). Needs the network for the map.
 * The font scale is set with `settings put system font_scale` and always put back to 1.0.
 */
@RunWith(AndroidJUnit4::class)
class LongNamesTest {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val failShot = FailShot()

    private val mayrhofen = Coordinate(47.1640, 11.8420)
    private val longMe = "Alexandru-Constantin Popescu-Ionescu"

    @Before fun bigText() {
        T.shell("settings put system font_scale 2.0")
        T.shell("setprop debug.pistio.longnames 1")
    }

    @After fun normalText() {
        T.shell("settings put system font_scale 1.0")
        T.shell("setprop debug.pistio.longnames 0")
        T.shell("setprop debug.pistio.demogroup 0")
    }

    @Test fun skiScreenAndSlopeSheet_en() = skiAndSlope("en")
    @Test fun skiScreenAndSlopeSheet_ro() = skiAndSlope("ro")
    @Test fun skiScreenAndSlopeSheet_de() = skiAndSlope("de")
    @Test fun friendsGroup_en() = friendsGroup("en")
    @Test fun friendsGroup_ro() = friendsGroup("ro")
    @Test fun friendsGroup_de() = friendsGroup("de")

    private fun start(lang: String, at: Coordinate = mayrhofen): ActivityScenario<MainActivity> {
        T.ready(name = longMe, at = at)
        T.inst.runOnMainSync { T.c.settings.update { it.copy(language = lang) } }
        val s = T.launch()
        T.at(at)
        return s
    }

    private fun skiAndSlope(lang: String) {
        val s = start(lang)
        rule.waitFor(hasTestTag("start_panel"), 120_000)
        rule.waitForIdle()
        T.shot("longnames-ski-$lang")
        rule.assertNothingCut("ski screen ($lang)")

        val map = T.c.mapState.value?.first ?: error("no map open")
        val way = map.ways.values.firstOrNull { it.name?.contains("Rastkogel", ignoreCase = true) == true }
            ?: map.ways.values.maxBy { (it.name ?: "").length }
        s.onActivity { a -> ViewModelProvider(a)[AppViewModel::class.java].selectedWay.value = way }
        rule.waitFor(hasTestTag("take_me_to"), 15_000)
        rule.waitForIdle()
        // The slope card: live line and the eight one-tap report tiles (not tapped: a tap sends a real report).
        rule.waitFor(hasTestTag("slope_live_line"), 5_000)
        rule.waitFor(hasTestTag("slope_report_GREAT_SNOW"), 5_000)
        rule.waitFor(hasTestTag("slope_report_ACCIDENT"), 5_000)
        T.shot("longnames-slope-$lang")
        rule.assertNothingCut("slope sheet ${way.name} ($lang)")
        s.close()
    }

    private fun friendsGroup(lang: String) {
        T.shell("setprop debug.pistio.demogroup 1")
        val s = start(lang)
        rule.tapText(app.pistio.core.i18n.Lang.fromTag(lang).texts.friends)
        rule.waitFor(hasTestTag("group_row"), 20_000)
        Thread.sleep(7_000) // the demo group is set again after the launch sync
        T.shot("longnames-friends-$lang")
        // (The rows cut a long message on purpose, so the list itself isn't checked.)
        rule.onAllNodes(hasTestTag("group_row"))[0].performClick()
        rule.waitFor(hasTestTag("conversation"), 10_000)
        rule.waitForIdle()
        T.shot("longnames-group-$lang")
        rule.assertNothingCut("group chat ($lang)")
        rule.onNode(hasTestTag("group_members")).performClick()
        rule.waitText("Constantinescu", 10_000)
        rule.waitForIdle()
        T.shot("longnames-members-$lang")
        rule.assertNothingCut("group members ($lang)")
        s.close()
    }
}

/** Every Text on screen that was ellipsized or clipped, by its full text. */
fun ComposeTestRule.cutTexts(): List<String> {
    val nodes = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
        .fetchSemanticsNodes()
    // The layouts are read on the UI thread, between frames (from the test thread it can land mid-layout).
    return runOnIdle { nodes.mapNotNull { node ->
            val results = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
            val r = results.firstOrNull() ?: return@mapNotNull null
            // Cut = the text needed more lines than it may use (clipped, or ended in "…"). Not hasVisualOverflow: the
            // layout re-created for semantics reports a width overflow for text that is drawn whole (every nav label).
            val cut = r.multiParagraph.didExceedMaxLines || (0 until r.lineCount).any { r.isLineEllipsized(it) }
            if (!cut) null
            else node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text } ?: r.layoutInput.text.text
        } }
}

fun ComposeTestRule.assertNothingCut(screen: String) {
    val cut = cutTexts()
    assertTrue("$screen: cut off: ${cut.joinToString { "“$it”" }}", cut.isEmpty())
}
