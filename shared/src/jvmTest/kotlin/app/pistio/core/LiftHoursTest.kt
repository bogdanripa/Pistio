package app.pistio.core

import app.pistio.core.i18n.Speech
import app.pistio.core.map.DayHours
import app.pistio.core.map.OpeningHours
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.ResortMap
import app.pistio.core.routing.HoursSource
import app.pistio.core.routing.LiftHours
import app.pistio.core.routing.RouteAdvice
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Opening hours on real maps: Mayrhofen (some lifts mapped with hours) and Campiglio (none, the resort's own). */
class LiftHoursTest {
    private val zone = TimeZone.of("Europe/Rome")
    private fun at(date: String, h: Int, m: Int) =
        LocalDateTime(LocalDate.parse(date), kotlinx.datetime.LocalTime(h, m)).toInstant(zone).epochSeconds.toDouble()
    private fun map(id: String, file: String): ResortMap =
        OsmImporter.build(id, id, javaClass.getResource("/$file-osm.json")!!.readText())
    private val mayrhofen by lazy { map("ska-0e7ba1fd10", "mayrhofen") }
    private val campiglio by lazy { map("madonna-di-campiglio", "campiglio") }
    private fun ResortMap.lift(name: String) = ways.values.first { it.isLift && it.name == name }
    private fun hours(map: ResortMap, date: String) = LiftHours.today(map.id, map, at(date, 12, 0), zone)

    private fun on(text: String, date: String) = when (val d = assertNotNull(OpeningHours.parse(text), text).on(LocalDate.parse(date))) {
        is OpeningHours.Day.Open -> d.hours.label
        else -> d.toString()
    }

    @Test fun readsWhatMapsWrite() {
        val wed = "2026-12-23"; val sat = "2026-12-26"
        for (t in listOf("PH,Mo-Su 09:00-16:00", "Mo-Su 09:00-16:00; PH open", "09:00-16:00", "Mo-Su, PH 09:00-16:00",
            "Mo-Su 09:00-12:00, 13:00-16:00", "Dec-Apr 09:00-16:00", "Dec 09:00-16:00", "Dec 05-Apr 10: Mo-Su 09:00-16:00")) assertEquals("09:00–16:00", on(t, wed), t)
        assertEquals("08:30–16:30", on("Mo-Fr 09:00-16:00, Sa,Su 08:30-16:30", sat))
        assertEquals("Closed", on("Sa-Su 09:00-16:00", wed))
        assertEquals("Closed", on("Mo-Su 09:00-16:00; We off", wed))
        assertEquals("Unknown", on("Jun-Sep 09:00-17:00", wed))
        assertEquals("Unknown", on("2025 Dec 01-2026 Apr 12 09:00-16:00", wed))
        for (t in listOf(null, "", "sunrise-sunset", "24/7", "Mo-Su 09:00+", "by appointment", "We 19:00-22:00", "week 1-10 09:00-16:00", "PH open"))
            assertNull(OpeningHours.parse(t), "$t")
    }

    @Test fun everySeededScheduleReads() {
        // Christmas week and February: each resort's own hours, on every day of the week.
        for (id in listOf("madonna-di-campiglio", "ska-0e7ba1fd10", "ska-249b71bbd0", "poiana-brasov", "ska-752b2fef10",
            "ska-4c87ad2b81", "ska-68b126bc31", "ska-3ab7375c47")) for (day in 1..28) {
            val h = LiftHours.today(id, null, at("2027-02-${day.toString().padStart(2, '0')}", 12, 0), zone).resort
            assertEquals(HoursSource.RESORT, h.source, id); assertNotNull(h.hours, id)
        }
        // Next season nobody has said yet.
        assertEquals(HoursSource.UNKNOWN, LiftHours.today("poiana-brasov", null, at("2027-12-20", 12, 0), zone).resort.source)
    }

    @Test fun aLiftHasItsOwnHoursElseTheResorts() {
        val h = hours(mayrhofen, "2026-12-28")
        assertEquals(DayHours(8 * 60, 16 * 60), h.resort.hours)
        assertEquals("Hours: 07:30–16:30", h.liftLine(mayrhofen.lift("Ahornbahn"), Speech.EN))
        assertEquals("Hours: 08:30–15:30", h.liftLine(mayrhofen.lift("Rastkogelbahn"), Speech.EN)) // the last way up
        assertEquals("Resort hours: 08:00–16:00", h.liftLine(mayrhofen.lift("Kombibahn Penken"), Speech.EN))
        assertEquals("Lifts run 08:00–16:00", h.resortLine(Speech.EN))
        // Before Christmas it opens later.
        assertEquals(8 * 60 + 30, hours(mayrhofen, "2026-12-23").resort.hours?.opens)
    }

    @Test fun liftNamesInTheSeedsAreOnTheMaps() {
        val poiana = map("poiana-brasov", "poiana")
        val h = hours(poiana, "2027-01-15") // a Friday
        assertEquals("Hours: 09:00–16:15", h.liftLine(poiana.lift("Postăvarul Expres"), Speech.EN))
        assertEquals("Hours: 09:00–15:45", h.liftLine(poiana.lift("Ruia"), Speech.EN))
        assertEquals("Hours: 08:30–15:30", h.liftLine(poiana.lift("Lupului (I)"), Speech.EN))
        for (n in listOf("Penkenbahn", "Horbergbahn", "Möslbahn I", "Möslbahn II"))
            assertEquals(HoursSource.LIFT, hours(mayrhofen, "2026-12-28").of(mayrhofen.lift(n)).source, n)
    }

    @Test fun withoutTheResortsHoursMostLiftsSpeakForTheRest() {
        val m = mayrhofen.copy(id = "elsewhere")
        val h = hours(m, "2026-12-28")
        assertEquals("Most lifts run 09:00–16:00", h.resortLine(Speech.EN))
        assertEquals("Most lifts here: 09:00–16:00", h.liftLine(m.lift("Kombibahn Penken"), Speech.EN))
        // Valley lifts open first: nobody is told to wait for one because the others open at nine.
        assertEquals(LiftHours.Boarding.Yes(0.0), h.boarding(m.lift("Kombibahn Penken"), at("2026-12-28", 8, 10)))
    }

    @Test fun unknownHoursAreSaidToBe() {
        val m = campiglio.copy(id = "elsewhere")
        val h = hours(m, "2026-12-28")
        assertNull(h.resortLine(Speech.EN))
        assertEquals("Opening hours not known yet", h.liftLine(m.lift("Spinale Express"), Speech.EN))
        assertTrue("16:00" in h.settingsLine(Speech.EN))
    }

    private fun route(h: Int, m: Int, map: ResortMap = campiglio): app.pistio.core.routing.Route {
        val now = at("2026-12-28", h, m)
        val lift = map.lift("Spinale Express")
        val c = RoutingConditions(now, liftHours = LiftHours.today(map.id, map, now, zone))
        return assertNotNull(Router(map).directions(lift.geometry.first(), map.nearestNode(lift.geometry.last())!!, SkierProfile.ADVANCED, c))
    }

    @Test fun routesFollowTheHours() {
        val day = route(11, 0)
        assertFalse(day.liftsClosed)
        assertNull(RouteAdvice.closedLine(day, Speech.EN))
        // At 08:20 the lift opens in ten minutes: the wait is part of the way.
        val early = route(8, 20)
        assertFalse(early.liftsClosed)
        assertEquals(600.0, early.duration - day.duration, 1.0)
        assertEquals(early.duration, early.steps.sumOf { it.duration }, 1.0)
        // At six it's the way for when they open, and says when.
        assertEquals("The lifts open at 08:30: this is the way for then.", RouteAdvice.closedLine(route(6, 0), Speech.EN))
        // 16:20 is fine here (16:30), and the resort's own hours are sure about 16:45.
        assertFalse(route(16, 20).liftsClosed)
        assertEquals("The lifts have closed for today: this is the way for when they open.", RouteAdvice.closedLine(route(16, 45), Speech.EN))
        // Where nobody knows, 16:20 is only probably too late.
        assertTrue("probably" in RouteAdvice.closedLine(route(16, 20, campiglio.copy(id = "elsewhere")), Speech.EN)!!)
    }

    @Test fun clocksChangingDontMoveTheHours() {
        val m = campiglio
        val lift = m.lift("Spinale Express")
        val sunday = LiftHours.today(m.id, m, at("2027-03-28", 12, 0), zone)
        assertEquals(LiftHours.Boarding.Yes(0.0), sunday.boarding(lift, at("2027-03-28", 8, 31)))
        assertTrue(sunday.boarding(lift, at("2027-03-28", 16, 31)) is LiftHours.Boarding.Closed)
    }
}
