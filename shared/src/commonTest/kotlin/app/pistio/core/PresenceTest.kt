package app.pistio.core

import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.WayDetails
import app.pistio.core.presence.LocationMode
import app.pistio.core.presence.NudgeKind
import app.pistio.core.presence.PresenceMemory
import app.pistio.core.presence.PresencePolicy
import app.pistio.core.presence.PresenceSample
import app.pistio.core.presence.PresenceZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PresenceTest {
    private val campiglio = ResortInfo.preset("madonna-di-campiglio")!!
    private val policy = PresencePolicy(ResortInfo.presets)
    private val bucharest = Coordinate(44.4268, 26.1025)
    private val trento = Coordinate(46.0748, 11.1217) // ~30 km away
    private val hotel = Coordinate(46.2290, 10.8265)   // in Campiglio village
    private val gondolaTop = Coordinate(46.2252, 10.8480)
    private val day = "2026-12-18"

    private fun at(c: Coordinate, hour: Int, alt: Double? = null, speed: Double? = null) =
        PresenceSample(1_797_000_000.0 + hour * 3600, c, alt, speed)

    @Test
    fun locationEffortFollowsDistance() {
        assertEquals(LocationMode.OCCASIONAL, policy.decide(at(bucharest, 10), PresenceMemory(), false, 10, day).mode)
        val near = policy.decide(at(trento, 10), PresenceMemory(), false, 10, day)
        assertEquals(PresenceZone.NEAR, near.zone)
        assertEquals(LocationMode.NEAR, near.mode)
        assertEquals(LocationMode.WATCHFUL, policy.decide(at(hotel, 9), PresenceMemory(), false, 9, day).mode)
        assertEquals(LocationMode.NEAR, policy.decide(at(hotel, 23), PresenceMemory(), false, 23, day).mode)
        assertEquals(LocationMode.RECORDING, policy.decide(at(hotel, 9), PresenceMemory(), true, 9, day).mode)
    }

    @Test
    fun remindsOnceWhenLeavingTheHotelInTheMorning() {
        // Day 2 of a trip (welcomed yesterday).
        val trip = PresenceMemory(welcomedResort = campiglio.id, welcomedDay = "2026-12-17")
        var mem = policy.decide(at(hotel, 3), trip, false, 3, day).memory
        assertEquals(hotel, mem.overnight)
        // Still at the hotel at breakfast: nothing.
        val breakfast = policy.decide(at(hotel, 8), mem, false, 8, day)
        assertNull(breakfast.nudge)
        mem = breakfast.memory
        // Up the gondola: remind.
        val up = policy.decide(at(gondolaTop, 9, alt = 2100.0), mem, false, 9, day)
        assertEquals(NudgeKind.START, up.nudge?.kind)
        assertTrue(up.nudge!!.title.contains("Madonna di Campiglio"))
        assertTrue(up.nudge!!.title.startsWith("Skiing at"))
        // Once a day.
        assertNull(policy.decide(at(hotel, 10, speed = 5.0), up.memory, false, 10, day).nudge)
    }

    @Test
    fun arrivingByCarRemindsAndNotTodayIsRespected() {
        val mem = policy.decide(at(trento, 7), PresenceMemory(), false, 7, day).memory
        assertNotNull(policy.decide(at(hotel, 8), mem, false, 8, day).nudge)
        val quiet = policy.quietToday(mem, day)
        assertNull(policy.decide(at(hotel, 8, speed = 4.0), quiet, false, 8, day).nudge)
        // Too late to start: still welcomed, without a Start button. Reminders off: nothing.
        assertEquals(NudgeKind.WELCOME, policy.decide(at(hotel, 16), mem, false, 16, day).nudge?.kind)
        assertNull(policy.decide(at(hotel, 8), mem, false, 8, day, remindersOn = false).nudge)
        // Already recording.
        assertNull(policy.decide(at(hotel, 8), mem, true, 8, day).nudge)
    }

    @Test
    fun welcomesOncePerTrip() {
        val drive = policy.decide(at(trento, 18), PresenceMemory(), false, 18, "2026-12-17").memory
        // Arriving the evening before: "Welcome to Madonna di Campiglio", no Start button.
        val evening = policy.decide(at(hotel, 19), drive, false, 19, "2026-12-17")
        assertEquals(NudgeKind.WELCOME, evening.nudge?.kind)
        assertEquals("Welcome to Madonna di Campiglio", evening.nudge?.title)
        // Next morning on the gondola: the ordinary start reminder, not another welcome.
        val morning = policy.decide(at(gondolaTop, 9, speed = 5.0), evening.memory, false, 9, "2026-12-18")
        assertEquals(NudgeKind.START, morning.nudge?.kind)
        assertTrue(morning.nudge!!.title.startsWith("Skiing at"))
        // A month later it's a new trip: welcome again, in Romanian, with Start this time.
        val back = policy.decide(at(hotel, 9), morning.memory.copy(last = PresenceSample(0.0, trento)), false, 9, "2027-01-20", Speech.RO)
        assertEquals(NudgeKind.START, back.nudge?.kind)
        assertEquals("Bun venit la Madonna di Campiglio", back.nudge?.title)
    }

    @Test
    fun offersToFinishWhenStillLateInTheDay() {
        var mem = PresenceMemory()
        mem = policy.decide(at(hotel, 16), mem, true, 16, day).memory
        val later = PresenceSample(at(hotel, 16).time + 30 * 60, hotel)
        val d = policy.decide(later, mem, true, 16, day, Speech.RO)
        assertEquals(NudgeKind.FINISH, d.nudge?.kind)
        assertTrue(d.nudge!!.text.contains("Salvezi ziua?"))
    }

    @Test
    fun regionsForGeofences() {
        val r = policy.regions().filter { it.resortId == campiglio.id }
        assertEquals(2, r.size)
        assertTrue(r.first { it.zone == PresenceZone.NEAR }.radius > r.first { it.zone == PresenceZone.AT_RESORT }.radius)
    }

    @Test
    fun slopeAndLiftDetails() {
        val map = SampleResort.map()
        val lift = map.ways.values.first { it.name == "Fortini" }
        val d = WayDetails.of(lift, map, Speech.EN)
        assertTrue(d.facts.startsWith("Chairlift"), d.facts)
        assertTrue(d.facts.contains("min"))
        assertTrue(d.leadsTo.any { it.ref == "7" }, d.leadsTo.map { it.displayName }.toString())
        val red7 = map.ways.values.first { it.ref == "7" }
        val s = WayDetails.of(red7, map, Speech.RO)
        assertTrue(s.facts.startsWith("Pârtie neagră"), s.facts)
        assertTrue(s.reachedFrom.any { it.id == lift.id })
        assertEquals("Jos", s.leadsToLabel)
    }
}
