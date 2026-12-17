package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.DayLeg
import app.pistio.core.i18n.Speech
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.ResortMap
import app.pistio.core.routing.Itinerary
import app.pistio.core.routing.LiftWaits
import app.pistio.core.routing.PaceBook
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import app.pistio.core.routing.WaitSource
import app.pistio.core.telemetry.Telemetry
import app.pistio.core.telemetry.withServerQueues
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Per-lift ride times and lift waits by time of day: live, usual (adjusted by today), personal, default. */
class LiftTimingTest {
    private val map = SampleResort.map()
    private val ursul = map.search("ursul").first()
    private val type = ursul.liftType!!
    private val utc = TimeZone.UTC

    private fun epoch(y: Int, mo: Int, d: Int, h: Int, mi: Int) =
        LocalDateTime(y, mo, d, h, mi).toInstant(utc).toEpochMilliseconds() / 1000.0

    // 16 Dec 2026 is a Wednesday, 19 Dec a Saturday.
    private val wed0910 = epoch(2026, 12, 16, 9, 10)
    private val sat1045 = epoch(2026, 12, 19, 10, 45)

    @Test
    fun slotsAreLocalHalfHoursSplitIntoWeekdaysAndWeekends() {
        assertEquals("wd-18", LiftWaits.slotKey(wed0910, utc))
        assertEquals("we-21", LiftWaits.slotKey(sat1045, utc))
        assertEquals("10:30", LiftWaits.slotClock(sat1045, utc))
        // Same instant, the resort's own clock: 10:45 UTC is 11:45 in Italy.
        assertEquals("we-23", LiftWaits.slotKey(sat1045, TimeZone.of("Europe/Rome")))
    }

    @Test
    fun theUsualWaitIsTheOneForWhenYouGetThere() {
        val c = RoutingConditions(wed0910, timeZone = "UTC",
            typicalWaits = mapOf(ursul.id to mapOf("wd-18" to 60.0, "wd-19" to 900.0, "wd-20" to 1200.0)))
        val now = LiftWaits.estimate(ursul, type, SkierProfile.ADVANCED, c, 0.0)
        assertEquals(WaitSource.USUAL, now.source)
        assertEquals(maxOf(type.boardingTime, 60.0 + LiftWaits.LOADING), now.seconds)
        // Reached in 40 min (09:50): the 09:30–10:00 slot, not the one at departure.
        val later = LiftWaits.estimate(ursul, type, SkierProfile.ADVANCED, c, 40 * 60.0)
        assertEquals(900.0 + LiftWaits.LOADING, later.seconds)
        assertEquals(wed0910 + 2400, later.at)
        // Nothing known for that slot: your own usual, else the type's default.
        val none = LiftWaits.estimate(ursul, type, SkierProfile.ADVANCED, c, 3 * 3600.0)
        assertEquals(WaitSource.DEFAULT, none.source)
        assertEquals(type.boardingTime, none.seconds)
        val mine = SkierProfile.ADVANCED.copy(liftDeadTime = mapOf(type.osmValue to 75.0))
        assertEquals(LiftWait(75.0, WaitSource.PERSONAL), LiftWaits.estimate(ursul, type, mine, c, 3 * 3600.0).let { LiftWait(it.seconds, it.source) })
    }

    private data class LiftWait(val s: Double, val src: WaitSource)

    @Test
    fun theRouterLooksUpEachLiftAtItsArrivalTime() {
        // Every weekday slot different, departing a minute before the half hour: arrival is in a later slot.
        val start = epoch(2026, 12, 16, 9, 29)
        val table = (0 until 48).associate { "wd-$it" to it * 30.0 }
        val c = RoutingConditions(start, timeZone = "UTC", typicalWaits = mapOf(ursul.id to table))
        val r = assertNotNull(Router(map).route(SampleResort.top, map.nearestNode(SampleResort.bottom)!!, SkierProfile.BEGINNER, c))
        val step = r.steps.first { it.wayId == ursul.id && it.wait > 0 }
        assertTrue(step.waitAt > start + 60, "reached after skiing down")
        assertEquals("usual", step.waitSource)
        assertEquals(maxOf(type.boardingTime, table.getValue(LiftWaits.slotKey(step.waitAt, utc)) + LiftWaits.LOADING), step.wait)
        val leg = Itinerary.legs(r, map.ways).first { it.liftType != null }
        assertTrue(leg.rideLine(Speech.EN, utc)!!.contains("min wait · usual at 09:30"), leg.rideLine(Speech.EN, utc))
        assertTrue(leg.rideLine(Speech.RO, utc)!!.contains("de obicei la 09:30"), leg.rideLine(Speech.RO, utc))
    }

    @Test
    fun aLiveWaitFadesIntoTheUsualOneWithAgeAndDistance() {
        val usual = 120.0
        fun c(age: Double) = RoutingConditions(wed0910, timeZone = "UTC", queueDelay = mapOf(ursul.id to 840.0),
            liveQueues = setOf(ursul.id), liveWaitAt = mapOf(ursul.id to wed0910 - age),
            typicalWaits = mapOf(ursul.id to (0 until 48).associate { "wd-$it" to usual }))
        val live = 840.0 + LiftWaits.LOADING
        val base = maxOf(type.boardingTime, usual + LiftWaits.LOADING)
        val fresh = LiftWaits.estimate(ursul, type, SkierProfile.ADVANCED, c(0.0), 0.0)
        assertEquals(WaitSource.LIVE, fresh.source)
        assertEquals(live, fresh.seconds)
        // 10 min old, 10 min away: halfway.
        val half = LiftWaits.estimate(ursul, type, SkierProfile.ADVANCED, c(600.0), 600.0)
        assertEquals((live + base) / 2, half.seconds, 1e-6)
        // 30 min old, 15 min away: past the horizon, the usual wait for then.
        val stale = LiftWaits.estimate(ursul, type, SkierProfile.ADVANCED, c(1800.0), 900.0)
        assertEquals(WaitSource.USUAL, stale.source)
        assertEquals(base, stale.seconds)
        // Mostly faded counts as usual in the itinerary.
        assertEquals(WaitSource.USUAL, LiftWaits.estimate(ursul, type, SkierProfile.ADVANCED, c(900.0), 900.0).source)
    }

    @Test
    fun todaysForecastBeatsTheUsualWaitAndSaysHowBusyItIs() {
        val body = """{"lifts":[],"typical":{"${ursul.id}":{"wd-19":300}},
            "today":{"factor":1.4,"samples":8,"lifts":{"${ursul.id}":1.6},"forecast":{"${ursul.id}":{"wd-19":480}}}}"""
        val c = RoutingConditions(wed0910, timeZone = "UTC").withServerQueues(body, wed0910)
        assertEquals(1.4, c.todayFactor)
        val w = LiftWaits.estimate(ursul, type, SkierProfile.ADVANCED, c, 40 * 60.0)
        assertEquals(480.0 + LiftWaits.LOADING, w.seconds)
        assertEquals(WaitSource.USUAL, w.source)
        assertEquals("Busier than usual today (×1.6)", c.busyLine(ursul.id, Speech.EN))
        assertEquals("Busier than usual today (×1.4)", c.busyLine("other", Speech.EN))
        assertEquals("Mai liniștit ca de obicei azi (×0.7)", c.copy(liftTodayFactors = mapOf(ursul.id to 0.7)).busyLine(ursul.id, Speech.RO))
        assertNull(c.copy(liftTodayFactors = mapOf(ursul.id to 1.1)).busyLine(ursul.id, Speech.EN))
        assertNull(RoutingConditions(0.0).busyLine(ursul.id, Speech.EN))
    }

    @Test
    fun theServerAnswerSetsLiveWaitsRidesAndUsualWaitsInOneGo() {
        val now = 1_800_000_000.0
        val body = """{"area":"m","lifts":[
              {"liftId":"a","wait":300,"samples":2,"latestAt":${now - 300}},
              {"liftId":"b","wait":600,"samples":1,"latestAt":${(now - 3600) * 1000}},
              {"liftId":"c","wait":120,"samples":1,"latestAt":"2026-12-01T08:00:00Z"}],
            "rides":{"a":410,"b":"x"},"typical":{"a":{"we-21":240,"wd-20":60}}}"""
        assertEquals(mapOf("a" to 410.0), Telemetry.parseLiftRides(body))
        assertEquals(mapOf("a" to mapOf("we-21" to 240.0, "wd-20" to 60.0)), Telemetry.parseTypical(body))
        val times = Telemetry.parseLiveWaitTimes(body)
        assertEquals(now - 300, times["a"])
        assertEquals(now - 3600, times["b"]) // milliseconds understood
        assertEquals(1_796_112_000.0, times["c"]) // ISO understood
        val c = RoutingConditions(now).withServerQueues(body, now)
        assertEquals(setOf("a"), c.liveQueues) // b is an hour old, c even older
        assertEquals(now - 300, c.liveWaitAt["a"])
        assertEquals(410.0, c.liftRides["a"])
        assertEquals(240.0, c.typicalWaits["a"]?.get("we-21"))
        assertEquals(RoutingConditions(now), RoutingConditions(now).withServerQueues("<html>502</html>", now))
    }

    // ---- ride times ----------------------------------------------------------------------------------------

    /** Riding [ursul] bottom to top, without the wait: edge by edge as the router costs it. */
    private fun ride(m: ResortMap, profile: SkierProfile = SkierProfile.ADVANCED, c: RoutingConditions = RoutingConditions(0.0)): Double {
        val router = Router(m)
        var node = m.nearestNode(ursul.geometry.first())!!
        val seen = mutableSetOf(node)
        var total = 0.0
        while (true) {
            val e = m.edges.firstOrNull { it.wayId == ursul.id && it.from == node && it.to !in seen } ?: break
            total += router.edgeCost(e.copy(boardsLift = false), profile, c, 0.0)!!
            node = e.to; seen += node
        }
        return total
    }

    @Test
    fun eachLiftRidesAtItsOwnSpeedCrowdThenYoursThenTheMapThenTheType() {
        val nominal = ride(map)
        assertEquals(ursul.length / type.lineSpeed, nominal, 1.0)
        val tagged = map.copy(ways = map.ways + (ursul.id to ursul.copy(rideTime = nominal * 1.2)))
        assertEquals(nominal * 1.2, ride(tagged), 1.0)
        val mine = SkierProfile.ADVANCED.copy(liftRide = mapOf(ursul.id to nominal * 1.4))
        assertEquals(nominal * 1.4, ride(tagged, mine), 1.0)
        val crowd = RoutingConditions(0.0, liftRides = mapOf(ursul.id to nominal * 0.9))
        assertEquals(nominal * 0.9, ride(tagged, mine, crowd), 1.0)
        // A figure ten times off the lift's speed (a mis-tagged duration, a ride with a stop) isn't trusted.
        assertEquals(nominal, ride(map.copy(ways = map.ways + (ursul.id to ursul.copy(rideTime = nominal * 10)))), 1.0)
    }

    @Test
    fun theMapKeepsOsmRideDurations() {
        assertEquals(370.0, OsmImporter.parseDuration("6:10"))
        assertEquals(720.0, OsmImporter.parseDuration("12"))
        assertEquals(390.0, OsmImporter.parseDuration("6:30 min"))
        assertEquals(150.0, OsmImporter.parseDuration("2.5"))
        assertNull(OsmImporter.parseDuration("fast"))
        assertNull(OsmImporter.parseDuration(null))
        val json = """{"elements":[
            {"type":"node","id":1,"lat":46.0,"lon":10.0},{"type":"node","id":2,"lat":46.009,"lon":10.0},
            {"type":"way","id":10,"nodes":[1,2],"tags":{"aerialway":"gondola","name":"Test","aerialway:duration":"4:00"}},
            {"type":"way","id":11,"nodes":[2,1],"tags":{"aerialway":"chair_lift","name":"Odd","aerialway:duration":"0:05"}}]}"""
        val m = OsmImporter.build("t", "T", json)
        assertEquals(240.0, m.ways.getValue("osm-way-10").rideTime)
        assertNull(m.ways.getValue("osm-way-11").rideTime) // 1 km in 5 s: a typo
    }

    @Test
    fun yourOwnRidesAreLearnedPerLift() {
        val n = ursul.length / type.lineSpeed
        fun leg(sec: Double, to: Coordinate = ursul.geometry.last()) =
            DayLeg(ActivityKind.LIFT, 0.0, sec, ursul, ursul.length, 300.0, 0.0, ursul.geometry.first(), to)
        val book = PaceBook().learn(listOf(leg(n * 1.1), leg(n * 1.3), leg(n * 1.2), leg(n * 0.5, ursul.geometry.first())), emptyList(), SkierProfile.ADVANCED)
        // The ride that stopped at the bottom (not a whole ride) is left out.
        assertEquals(3, book.liftRides.getValue(ursul.id).size)
        assertEquals(n * 1.2, book.apply(SkierProfile.ADVANCED).liftRide.getValue(ursul.id), 1e-6)
        assertEquals(book.liftRides, PaceBook.decode(book.encode()).liftRides)
        // Books saved before lift rides existed still load.
        assertTrue(PaceBook.decode("""{"slopes":{},"learnedDays":["d1"]}""").liftRides.isEmpty())
        // Only the last ten are kept.
        var b = PaceBook()
        repeat(14) { b = b.learn(listOf(leg(n * (1 + it / 100.0))), emptyList(), SkierProfile.ADVANCED) }
        assertEquals(PaceBook.MAX_RIDES_KEPT, b.liftRides.getValue(ursul.id).size)
    }
}
