package app.pistio.android

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.pistio.android.data.PushRegistrar
import app.pistio.core.conditions.DayCompare
import app.pistio.core.conditions.ForecastDay
import app.pistio.core.conditions.ResortConditions
import app.pistio.core.conditions.SkiHours
import app.pistio.core.conditions.WeatherNow
import app.pistio.core.map.ResortInfo
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.time.Instant
import java.util.Locale

/** The 7 AM weather briefing: what its tap opens (whole at the largest text), and never for a place I'm not staying at. */
@RunWith(AndroidJUnit4::class)
class BriefingTest {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val failShot = FailShot()

    private val phoneLocale = Locale.getDefault()

    @After fun normalText() { T.shell("settings put system font_scale 1.0"); Locale.setDefault(phoneLocale) }

    @Test fun todayNextToYesterday() = page("1.0")
    @Test fun todayNextToYesterday_largestText() = page("2.0")

    private fun page(scale: String) {
        val lang = T.lang
        T.shell("settings put system font_scale $scale")
        T.ready(at = T.POIANA)
        T.inst.runOnMainSync { T.c.settings.update { it.copy(language = lang) } }
        val s = T.launch()
        val area = ResortInfo.presets.first { it.id == "madonna-di-campiglio" }
        s.onActivity { a ->
            Locale.setDefault(Locale.forLanguageTag("$lang-US")) // still °C: the whole app is metric
            val vm = ViewModelProvider(a)[AppViewModel::class.java]
            T.c.weather.showForTest(vm.conditionsQuery(area), ResortConditions(top = WeatherNow(2504, -4.0, 0, 12.0),
                forecast = listOf(ForecastDay("", 0, -3.0, -9.0, 0.0, sunH = 7.0), ForecastDay("", 2, -4.0, -10.0, 0.0, sunH = 5.0),
                    ForecastDay("", 73, -6.0, -12.0, 18.0, sunH = 0.0), ForecastDay("", 71, -5.0, -11.0, 0.3, sunH = 2.0),
                    ForecastDay("", 3, -2.0, -8.0, 0.0, sunH = 1.0), ForecastDay("", 45, -1.0, -6.0, 0.0, sunH = 0.0), ForecastDay("", 1, 2.0, -4.0, 0.0, sunH = 6.0))
                    .mapIndexed { i, d -> d.copy(day = LocalDate.now().plusDays(i.toLong()).toString()) },
                compare = DayCompare(LocalDate.now().toString(), ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds, 2504,
                    SkiHours(-3.0, -6.0, 0, 7.0), SkiHours(-7.0, -11.0, 73, 2.0))))
            vm.resortPage.value = area
        }
        rule.waitFor(hasTestTag("day_compare"), 30_000)
        rule.waitFor(hasText("+4°"), 5_000)
        rule.waitForIdle()
        T.shot("briefing-$lang-${scale.replace(".", "")}")
        rule.assertNothingCut("briefing ($lang, $scale)")
        // Down to "Weather now", which is off the first screen at the largest text.
        rule.tag("day_compare").performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.7f - 1700f, durationMillis = 1200) }
        rule.waitForIdle()
        T.shot("briefing-$lang-${scale.replace(".", "")}-below")
        rule.assertNothingCut("briefing below ($lang, $scale)")
        s.close()
    }

    @Test fun aBriefingForAPlaceIveLeftIsNotShown() {
        val nm = T.c.let { T.inst.targetContext.getSystemService(android.app.NotificationManager::class.java) }
        nm.cancelAll()
        T.c.push.received(mapOf("kind" to "briefing", "area" to "somewhere-else", "areaName" to "Somewhere", "title" to "Good morning!", "body" to "x"))
        Thread.sleep(1_000)
        assertFalse(nm.activeNotifications.any { it.notification.channelId == PushRegistrar.BRIEFING_CHANNEL })
        assertTrue(T.c.stays.memory == null)
    }
}
