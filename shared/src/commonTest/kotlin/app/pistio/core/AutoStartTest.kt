package app.pistio.core

import app.pistio.core.map.LiftType
import app.pistio.core.map.MapWay
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import app.pistio.core.presence.AutoStart
import app.pistio.core.presence.AutoStart.Action
import app.pistio.core.presence.PresenceDecision
import app.pistio.core.presence.PresenceMemory
import app.pistio.core.presence.PresencePolicy
import app.pistio.core.presence.PresenceSample
import app.pistio.core.presence.SkiStartDetector.Sign
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoStartTest {
    private val resort = ResortInfo.preset("madonna-di-campiglio")!!
    private val village = Coordinate(46.2290, 10.8265)
    private val home = Coordinate(44.4268, 26.1025)
    private val map = ResortMap(resort.id, "T", emptyList(), emptyList(), listOf(
        MapWay("gondola", WayType.LIFT, liftType = LiftType.GONDOLA, geometry = listOf(village, Coordinate(46.2490, 10.8265))),
        MapWay("chair", WayType.LIFT, liftType = LiftType.CHAIR_LIFT, geometry = listOf(Coordinate(46.2390, 10.8265), Coordinate(46.2490, 10.8265))),
    ).associateBy { it.id }, attribution = "")
    private val gondola = "pistio.lift.gondola"
    private val day = "2026-12-18"

    private var saved: String? = null
    private fun engine() = AutoStart(saved) { saved = it }

    /** 10:00 on [day] unless said otherwise; [s] seconds later. */
    private fun now(hour: Int = 10, s: Double = 0.0, day: String = this.day, enabled: Boolean = true, recording: Boolean = false, quiet: String? = null) =
        AutoStart.Moment(1_797_000_000.0 + s, day, hour, enabled, recording, quiet)

    private fun at(c: Coordinate): PresenceDecision =
        PresencePolicy(ResortInfo.presets).decide(PresenceSample(1_797_000_000.0, c), PresenceMemory(), false, 10, day)

    private fun armed() = engine().also {
        assertEquals(Action.ARM, it.atCheck(at(village), now()).action)
        assertEquals(2, assertNotNull(it.arm(resort.id, map, village, 20, now())).fences.size)
    }

    private fun fix(s: Double, up: Double) = PresenceSample(1_797_000_000.0 + s, Coordinate(village.latitude + up / 40_000, village.longitude), 1500 + up)

    @Test
    fun arrivingArmsTheLiftsOnceADay() {
        val a = engine()
        assertEquals(Action.ARM, a.atCheck(at(village), now()).action)
        assertEquals(Action.NOTHING, a.atCheck(at(village), now()).action, "the map is still loading")
        val arming = assertNotNull(a.arm(resort.id, map, village, 20, now()))
        assertEquals(gondola, arming.fences.first().id)
        assertEquals(1, arming.mainLifts)
        assertNull(arming.why)
        assertEquals(Action.NOTHING, a.atCheck(at(village), now()).action, "armed")
        assertEquals(Action.ARM, a.atCheck(at(village), now(day = "2026-12-19")).action, "again the next day")
    }

    @Test
    fun noFencesWhenItIsNotTheTime() {
        for ((moment, why) in listOf(
            now(enabled = false) to "off",
            now(recording = true) to "recording", now(quiet = day) to "not_today",
        )) {
            assertEquals(Action.NOTHING, engine().atCheck(at(village), moment).action, why)
            saved = null
            val a = armed()
            val step = a.atCheck(at(village), moment)
            assertEquals(Action.DISARM to why, step.action to step.reason)
            assertEquals(why, a.fence(gondola, true, moment))
            assertFalse(a.bursting)
            saved = null
        }
        val left = armed().atCheck(at(home), now())
        assertEquals(Action.DISARM to "left_area", left.action to left.reason)
    }

    @Test
    fun tooEarlyAtTheSkiAreaAsksForACheckAtSeven() {
        assertTrue(engine().atCheck(at(village), now(hour = 5)).checkAtStart)
        assertFalse(engine().atCheck(at(home), now(hour = 5)).checkAtStart)
        assertFalse(engine().atCheck(at(village), now(hour = 5, quiet = day)).checkAtStart)
    }

    @Test
    fun anEveningAtTheSkiAreaAsksForACheckInTheMorning() {
        for (hour in listOf(15, 21, 23)) assertTrue(engine().atCheck(at(village), now(hour = hour)).checkAtStart, "$hour:00")
        assertFalse(engine().atCheck(at(village), now(hour = 10)).checkAtStart, "the lifts are watched already")
        assertFalse(engine().atCheck(at(home), now(hour = 21)).checkAtStart)
        assertFalse(engine().atCheck(at(village), now(hour = 21, enabled = false)).checkAtStart)
        assertFalse(engine().atCheck(at(village), now(hour = 21, recording = true)).checkAtStart)
        // Today's ski day or "Not today" says nothing about tomorrow.
        assertTrue(engine().atCheck(at(village), now(hour = 21, quiet = day)).checkAtStart)
        val skied = engine().apply { started(day) }
        assertTrue(skied.atCheck(at(village), now(hour = 21)).checkAtStart)
        assertFalse(skied.atCheck(at(village), now(hour = 12)).checkAtStart)
        assertNotNull(skied.arm(resort.id, map, village, 20, now(hour = 21)))
        // The check it asks for has nothing left to do.
        assertEquals(Action.NOTHING, skied.atCheck(at(village), now(hour = 7, day = "2026-12-19")).action)
    }

    /** 2026-12-29, two iPhones at Poiana Brașov: iOS never ran the app between the evening and the first lift. */
    @Test
    fun theEveningsFencesStartTheNextMorningsDay() {
        val next = "2026-12-19"
        val a = engine().apply { started(day) } // today's ski day is over
        assertEquals(Action.ARM, a.atCheck(at(village), now(hour = 21, quiet = day)).action)
        assertNull(assertNotNull(a.arm(resort.id, map, village, 20, now(hour = 21))).why)
        assertEquals(Action.NOTHING, a.atCheck(at(village), now(hour = 23)).action, "up already")
        // Walking past a lift at night: no GPS, and the fences stay.
        for (m in listOf(now(hour = 22), now(hour = 6, day = next))) {
            assertNotNull(a.fence(gondola, true, m))
            assertNull(a.stale(m))
            assertFalse(a.bursting)
        }
        assertNull(engine().stale(now(hour = 6, day = next)), "nor does a relaunch take them down")
        assertNull(a.fence(gondola, true, now(hour = 8, day = next)))
        a.endBurst(now().time)
        assertEquals("stale_day", a.stale(now(hour = 15, day = next)), "their day is over")
        assertEquals("not_today", a.stale(now(hour = 8, day = next, quiet = next)))
        assertEquals("2027-01-01", a.fencesDay(now(hour = 20, day = "2026-12-31")))
    }

    @Test
    fun aMapThatDidNotLoadIsAskedForAgain() {
        val a = engine()
        a.atCheck(at(village), now())
        assertEquals("no_map", a.arm(resort.id, null, village, 20, now())?.why)
        assertEquals(Action.ARM, a.atCheck(at(village), now()).action)
    }

    @Test
    fun thingsChangeWhileTheMapLoads() {
        val left = engine()
        left.atCheck(at(village), now())
        assertEquals(Action.DISARM, left.atCheck(at(home), now()).action)
        left.disarm()
        assertNull(left.arm(resort.id, map, village, 20, now()))
        val started = engine()
        started.atCheck(at(village), now())
        assertEquals("recording", started.arm(resort.id, map, village, 20, now(recording = true))?.why)
        assertNull(started.area)
    }

    @Test
    fun aLiftRideStartsTheDayOnce() {
        val a = armed()
        assertNull(a.fence(gondola, false, now()))
        assertTrue(a.bursting)
        assertEquals("running", a.fence("pistio.lift.chair", true, now()))
        assertEquals(Sign.NONE, a.burstFix(fix(1.0, 0.0), 10.0, 8.0))
        assertEquals(Sign.LIFT, a.burstFix(fix(60.0, 130.0), 10.0, 8.0))
        assertEquals(AutoStart.Ended(gondola, "exit", 2, 60, longestGap = 59), a.endBurst(now(s = 60.0).time))
        assertNull(a.endBurst(now().time))
        a.started(day)
        assertEquals("auto_started", a.fence(gondola, true, now(s = 5000.0)))
        assertEquals("auto_started", engine().blocked(now()), "also after a relaunch")
        assertEquals("2026-12-19", engine().fencesDay(now()), "the lifts are watched for tomorrow")
        assertNull(a.blocked(now(day = "2026-12-19")))
    }

    @Test
    fun poorFixesDoNotCount() {
        val a = armed()
        a.fence(gondola, false, now())
        a.burstFix(fix(1.0, 0.0), 10.0, 8.0)
        assertEquals(Sign.NONE, a.burstFix(fix(60.0, 130.0), 80.0, 8.0), "rough")
        assertEquals(Sign.NONE, a.burstFix(fix(60.0, 130.0), -1.0, 8.0), "no position")
        assertEquals(Sign.NONE, a.burstFix(fix(60.0, 130.0), 10.0, 40.0), "rough height")
        assertEquals(Sign.NONE, a.burstFix(fix(60.0, 130.0), 10.0, -1.0), "no height")
        assertEquals(Sign.NONE, a.burstFix(fix(-90.0, 0.0), 10.0, 8.0), "from before the burst")
        assertEquals(3, a.endBurst(now().time)?.fixes)
    }

    /** 2026-12-29, an iPhone at Ski amadé: iOS put the app to sleep in the burst, and its timer with it, for 17 minutes. */
    @Test
    fun aBurstTheAppSleptThroughDoesNotBlockTheNextLift() {
        val a = armed()
        assertFalse(a.overdue(now().time), "none running")
        assertNull(a.fence(gondola, true, now()))
        a.burstFix(fix(10.0, 0.0), 10.0, 8.0)
        assertFalse(a.overdue(now(s = 299.0).time))
        assertTrue(a.overdue(now(s = 1058.0).time))
        // Kept by the phone meanwhile: one from the burst's own time shows the ride, a much later one doesn't count.
        assertEquals(Sign.NONE, a.burstFix(fix(1058.0, 130.0), 10.0, 8.0))
        assertEquals(Sign.LIFT, a.burstFix(fix(200.0, 130.0), 10.0, 8.0))
        assertEquals(AutoStart.Ended(gondola, "enter", 2, 1058, longestGap = 858), a.endBurst(now(s = 1058.0).time))
        assertFalse(a.overdue(now(s = 1058.0).time))
        assertNull(a.fence("pistio.lift.chair", true, now(s = 1058.0)))
    }

    @Test
    fun theSameFenceAndDirectionCoolsDown() {
        val a = armed()
        assertNull(a.fence(gondola, true, now()))
        a.endBurst(now().time)
        assertEquals("cooldown", engine().fence(gondola, true, now(s = 599.0)), "also after a relaunch")
        assertNull(a.fence(gondola, false, now(s = 10.0)), "riding away is something else")
        a.endBurst(now().time)
        assertNull(a.fence(gondola, true, now(s = 601.0)))
    }

    @Test
    fun aFenceFromNowhereIsIgnored() {
        assertEquals("unknown", engine().fence(gondola, true, now()))
        val a = armed()
        assertEquals(resort.id, a.disarm())
        assertNull(a.disarm())
        assertEquals("unknown", a.fence(gondola, true, now()))
    }

    @Test
    fun leavingEndsOnlyADayThatStartedByItself() {
        val byHand = engine()
        assertEquals(Action.NOTHING, byHand.atCheck(at(home), now(recording = true)).action)
        val a = engine()
        a.started(day)
        assertEquals(Action.NOTHING, a.atCheck(at(village), now(recording = true)).action)
        assertEquals(Action.STOP_DAY, a.atCheck(at(home), now(recording = true)).action)
        a.stopped()
        assertFalse(a.startedToday(day))
        assertEquals(Action.ARM, a.atCheck(at(village), now()).action, "back the same day")
    }

    @Test
    fun whatAnEarlierRunLeft() {
        assertNull(engine().stale(now()))
        armed()
        assertNull(engine().stale(now()))
        assertEquals("stale_day", engine().stale(now(hour = 16)), "today's are done")
        assertEquals("stale_day", engine().stale(now(day = "2026-12-19")))
        assertEquals("off", engine().stale(now(enabled = false)))
        saved = "not json"
        assertNull(engine().area)
    }

    @Test
    fun undoIsOfferedForHalfAnHour() {
        val a = engine()
        assertEquals(AutoStart.Undo.HIDDEN, a.undo(1000.0, null), "nothing started by itself")
        a.started(day, 1000.0)
        assertEquals(AutoStart.Undo.AT_ONCE, a.undo(1000.0, null), "no point yet")
        assertEquals(AutoStart.Undo.AT_ONCE, a.undo(1299.0, 1002.0))
        assertEquals(AutoStart.Undo.ASK, a.undo(1300.0, 1002.0))
        assertEquals(AutoStart.Undo.ASK, engine().undo(2799.0, 1002.0), "after the app was closed too")
        assertEquals(AutoStart.Undo.HIDDEN, a.undo(2800.0, 1002.0))
        assertEquals(AutoStart.Undo.HIDDEN, a.undo(2000.0, 1900.0), "a later one, started by hand")
        a.undone()
        assertEquals(AutoStart.Undo.HIDDEN, a.undo(1100.0, 1002.0))
        assertTrue(a.startedToday(day), "no second automatic start today")
    }

    @Test
    fun aRefusedStartHasNoUndo() {
        val a = engine()
        a.started(day)
        assertEquals(AutoStart.Undo.HIDDEN, a.undo(1000.0, null))
    }
}
