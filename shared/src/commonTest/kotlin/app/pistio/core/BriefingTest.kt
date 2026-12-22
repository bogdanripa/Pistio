package app.pistio.core

import app.pistio.core.conditions.ConditionsText
import app.pistio.core.conditions.BriefingWords
import app.pistio.core.conditions.ConditionsAsk
import app.pistio.core.conditions.DayCompare
import app.pistio.core.conditions.RefPoint
import app.pistio.core.conditions.SkiHours
import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortInfo
import app.pistio.core.notify.NotifyPrefs
import app.pistio.core.notify.NotifyType
import app.pistio.core.presence.PresencePolicy
import app.pistio.core.presence.StayMemory
import app.pistio.core.presence.StayPoint
import app.pistio.core.presence.StayStep
import app.pistio.core.presence.Stays
import app.pistio.core.presence.stayArea
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BriefingTest {
    private val c = DayCompare("2026-12-22", 3600, 2504, SkiHours(-3.0, -6.0, 0, 7.0), SkiHours(-7.0, -11.0, 73, 2.0))

    @Test fun theIssuesExample() {
        assertEquals("Warmer and sunnier", BriefingWords.headline(c, false, Speech.EN))
        assertEquals("\u22123°", ConditionsText.temp(-3.0))
        ConditionsText.fahrenheit = true
        try { assertEquals("27°", ConditionsText.temp(-3.0)) } finally { ConditionsText.fahrenheit = false }
        assertEquals("TODAY VS YESTERDAY · 2,500\u00A0m", BriefingWords.title(c, Speech.EN))
        val r = BriefingWords.rows(c, false, Speech.EN)
        assertEquals(listOf("temp", "feels", "sky", "sun"), r.map { it.key })
        assertEquals(listOf("\u22123°C", "\u22126°C", "Sunny", "7\u00A0h"), r.map { it.today })
        assertEquals(listOf("\u22127°C", "\u221211°C", "Snow", "2\u00A0h"), r.map { it.yesterday })
        assertEquals(listOf("+4°", "+5°", null, "+5\u00A0h"), r.map { it.change })
    }

    @Test fun fahrenheitDifferencesMatchTheNumbersShown() {
        val r = BriefingWords.rows(c, true, Speech.EN)
        assertEquals("27°F", r[0].today); assertEquals("19°F", r[0].yesterday); assertEquals("+8°", r[0].change)
        assertTrue(BriefingWords.usesFahrenheit("us")); assertFalse(BriefingWords.usesFahrenheit("IT")); assertFalse(BriefingWords.usesFahrenheit(null))
    }

    @Test fun nothingIsMadeUpWithoutYesterday() {
        val only = c.copy(yesterday = null)
        assertNull(BriefingWords.headline(only, false, Speech.EN))
        assertTrue(BriefingWords.rows(only, false, Speech.EN).all { it.yesterday == null && it.change == null })
        // Yesterday's sunshine is missing: that row has no comparison, the others do.
        val part = BriefingWords.rows(c.copy(yesterday = SkiHours(-7.0)), false, Speech.EN)
        assertEquals("+4°", part[0].change); assertNull(part.last().yesterday)
        assertEquals("Much like yesterday", BriefingWords.headline(c.copy(yesterday = c.today), false, Speech.EN))
    }

    @Test fun aCopyFromYesterdayIsNotToday() {
        assertTrue(c.isCurrent(1797919200.0)) // 2026-12-22 07:00 in Rome
        assertFalse(c.isCurrent(1797919200.0 + 86400))
        assertTrue(c.isCurrent(1797919200.0 - 6.9 * 3600)) // 00:06 local, still the 21st in UTC
    }

    private val m = StayMemory("u", "a", "p", true, 1000.0)
    private fun step(mem: StayMemory?, area: String? = "a", point: String = "p", monitored: Boolean = true, at: Double = 1100.0, user: String = "u", wanted: Boolean = true) =
        Stays.step(mem, user, area, point, monitored, at, wanted)

    @Test fun theServerHearsOnlyWhatChanged() {
        assertEquals(StayStep.SEND, step(null))
        assertEquals(StayStep.NONE, step(m))
        assertEquals(StayStep.SEND, step(m, at = 1000 + Stays.CONFIRM_S))
        assertEquals(StayStep.SEND, step(m.copy(monitored = false), monitored = false, at = 1000 + 3600.0))
        assertEquals(StayStep.SEND, step(m, area = "b")); assertEquals(StayStep.SEND, step(m, point = "top")); assertEquals(StayStep.SEND, step(m, user = "v"))
        assertEquals(StayStep.LEAVE, step(m, area = null)); assertEquals(StayStep.NONE, step(null, area = null))
        assertEquals(StayStep.LEAVE, step(m, wanted = false)); assertEquals(StayStep.NONE, step(null, wanted = false))
        assertEquals(StayStep.LEAVE, step(m.copy(leaving = true), area = null)) // the server hasn't heard yet: again
        assertEquals(StayStep.SEND, step(m.copy(leaving = true))) // and came back meanwhile
        assertTrue(Stays.shows(m, "a")); assertFalse(Stays.shows(m, "b")); assertFalse(Stays.shows(m.copy(leaving = true), "a")); assertFalse(Stays.shows(null, "a"))
        assertEquals(m, PistioJson.decodeStay(PistioJson.encodeStay(m))); assertNull(PistioJson.decodeStay("x"))
    }

    @Test fun theWeatherIsForTheTopOnceTheMapIsThere() {
        val r = ResortInfo.presets.first { it.id == "madonna-di-campiglio" }
        val noMap = ConditionsAsk.of(r)
        val withTop = noMap.copy(top = RefPoint(Coordinate(46.2, 10.8), 2504.0))
        assertEquals(StayPoint(46.2, 10.8, 2504.0), Stays.parse(Stays.point(withTop, null, "a")))
        assertNull(Stays.parse(Stays.point(noMap, null, "a"))!!.alt)
        assertEquals("p", Stays.point(noMap, m, "a")) // no map this time: what the server has stays
        assertNull(Stays.parse("p"))
    }

    @Test fun stayingInTheHotelDownTheRoad() {
        val r = ResortInfo.presets.first { it.id == "madonna-di-campiglio" }
        val p = PresencePolicy(listOf(r))
        fun south(km: Double) = Coordinate(r.box.minLatitude - km / 111.32, r.box.center.longitude)
        assertEquals(r.id, p.stayArea(r.box.center, null)?.id)
        assertEquals(r.id, p.stayArea(south(9.0), null)?.id)
        assertNull(p.stayArea(south(12.0), r.id)) // near for driving, not for staying
    }

    @Test fun theSwitchIsOnByDefaultAndCanBeTurnedOff() {
        assertTrue(NotifyPrefs().isOn(NotifyType.BRIEFING))
        assertFalse(NotifyPrefs().with(NotifyType.BRIEFING, false).isOn(NotifyType.BRIEFING))
    }
}
