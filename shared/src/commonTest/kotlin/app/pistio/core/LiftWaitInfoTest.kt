package app.pistio.core

import app.pistio.core.activity.DayEntry
import app.pistio.core.activity.DayEntryKind
import app.pistio.core.activity.LiftQueue
import app.pistio.core.activity.QueueLevel
import app.pistio.core.i18n.Speech
import app.pistio.core.routing.Itinerary
import app.pistio.core.routing.LiftWaitInfo
import app.pistio.core.routing.LiftWaits
import app.pistio.core.routing.PaceBook
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import app.pistio.core.routing.WaitSource
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A tapped lift's queue info, and your own measured waits feeding the router by time of day.
 * The queues are shaped like a real Saturday at a gondola: an 8–11 min line at opening, short at
 * lunch, walk-on in the afternoon.
 */
class LiftWaitInfoTest {
    private val map = SampleResort.map()
    private val router = Router(map)
    private val ursul = map.search("ursul").first()
    private val utc = TimeZone.UTC
    /** Saturday 13 Jan 2024, 00:00 UTC. */
    private val day = 1_705_104_000.0
    private fun at(h: Int, m: Int) = day + h * 3600 + m * 60

    private fun q(h: Int, m: Int, wait: Double, lift: String = ursul.id) =
        LiftQueue(lift, "Ursul", at(h, m) - wait, at(h, m), at(h, m) + 420, ursul.geometry.first())

    /** Three Saturdays of your own rides on Ursul: busy at opening, walk-on after 14:00. */
    private val history = listOf(
        q(9, 5, 540.0), q(9, 20, 660.0), q(12, 40, 120.0), q(14, 30, 20.0),
        q(9, 10, 600.0), q(9, 25, 480.0), q(14, 45, 0.0),
        q(9, 0, 720.0), q(15, 0, 30.0),
    )

    private fun book() = PaceBook().learnQueues(history, utc)

    @Test
    fun yourOwnWaitsAtThisLiftAtThisTimeFeedTheEta() {
        val base = SkierProfile.INTERMEDIATE
        val p = book().apply(base)
        val t = ursul.liftType!!
        // 09:15 arrival: the 5 queues you joined between 08:30 and 09:59 (half hours 17–19), median 10 min,
        // weighing 5 / (5 + 3) against the lift type's default.
        val morning = LiftWaits.estimate(ursul, t, p, RoutingConditions(at(9, 15), timeZone = "UTC"), 0.0)
        assertEquals(WaitSource.OWN, morning.source)
        val w = 5 / 8.0
        assertEquals(t.boardingTime * (1 - w) + (600.0 + LiftWaits.LOADING) * w, morning.seconds, 1e-6)
        // 14:45: walk-on every time, so less than the lift type's default dead time.
        val afternoon = LiftWaits.estimate(ursul, t, p, RoutingConditions(at(14, 45), timeZone = "UTC"), 0.0)
        assertEquals(WaitSource.OWN, afternoon.source)
        assertTrue(afternoon.seconds < t.boardingTime, "${afternoon.seconds}")
        // 11:00: nothing of yours within half an hour either side, so the plain default.
        val eleven = LiftWaits.estimate(ursul, t, p, RoutingConditions(at(11, 0), timeZone = "UTC"), 0.0)
        assertEquals(WaitSource.DEFAULT, eleven.source)
        assertEquals(t.boardingTime, eleven.seconds)
    }

    @Test
    fun whatEveryoneMeasuredStillBeatsYourOwnHistory() {
        val p = book().apply(SkierProfile.INTERMEDIATE)
        val t = ursul.liftType!!
        val slot = LiftWaits.slotKey(at(9, 15), utc)
        val usual = RoutingConditions(at(9, 15), timeZone = "UTC", typicalWaits = mapOf(ursul.id to mapOf(slot to 300.0)))
        assertEquals(WaitSource.USUAL, LiftWaits.estimate(ursul, t, p, usual, 0.0).source)
        val live = RoutingConditions(at(9, 15), timeZone = "UTC", queueDelay = mapOf(ursul.id to 60.0), liveQueues = setOf(ursul.id))
        assertEquals(WaitSource.LIVE, LiftWaits.estimate(ursul, t, p, live, 0.0).source)
    }

    @Test
    fun theRouteThroughTheLiftIsLongerOnABusyMorningAndSaysWhy() {
        val bottom = map.nearestNode(SampleResort.bottom)!!
        val plain = SkierProfile.BEGINNER
        val mine = book().apply(plain)
        val c = RoutingConditions(at(9, 10), timeZone = "UTC")
        val before = assertNotNull(router.route(SampleResort.top, bottom, plain, c))
        val after = assertNotNull(router.route(SampleResort.top, bottom, mine, c))
        assertTrue(after.duration > before.duration + 200, "${before.duration} → ${after.duration}")
        val ride = Itinerary.legs(after, map.ways).first { it.liftType != null }
        assertEquals(WaitSource.OWN.key, ride.waitSource)
        assertTrue(ride.rideLine(Speech.EN, utc)!!.contains("min wait · yours at 09:"), ride.rideLine(Speech.EN, utc))
    }

    @Test
    fun daysLearnedBeforeTheQueueLogAreBackfilledOnce() {
        val old = PaceBook(learnedDays = listOf("d1"))
        assertTrue(old.needsLearning("d1"))
        val done = old.copy(queueDays = listOf("d1"))
        assertFalse(done.needsLearning("d1"))
        assertTrue(done.needsLearning("d2"))
        assertEquals(book(), PaceBook.decode(book().encode()))
        // Each lift keeps only its latest samples.
        val many = PaceBook().learnQueues(List(40) { q(10, it % 60, 60.0) }, utc)
        assertEquals(PaceBook.MAX_QUEUES_PER_LIFT, many.liftQueueLog.getValue(ursul.id).size)
    }

    @Test
    fun aTappedLiftShowsTodaysRidesAndTheWaitToExpect() {
        val sp = Speech.EN
        val today = listOf(q(9, 42, 180.0), q(9, 50, 30.0, lift = "other"), q(10, 31, 20.0))
        val rides = LiftWaitInfo.rides(today, ursul.id, sp, utc)
        assertEquals(listOf("09:42 · 3 min wait", "10:31 · walk-on"), rides.map { it.line })
        assertEquals(QueueLevel.SHORT, rides[0].level)

        val p = book().apply(SkierProfile.INTERMEDIATE)
        val mine = LiftWaitInfo.of(ursul, p, RoutingConditions(at(9, 15), timeZone = "UTC"), today, sp)
        val e = assertNotNull(mine.expected)
        assertTrue(e.startsWith("You usually wait ~") && e.endsWith(" min at 09:00"), e)
        assertEquals(2, mine.rides.size)
        val live = LiftWaitInfo.of(ursul, p, RoutingConditions(at(9, 15), timeZone = "UTC", queueDelay = mapOf(ursul.id to 240.0),
            liveQueues = setOf(ursul.id)), null, sp)
        assertEquals("Live: ~4 min wait", live.expected)
        assertEquals(QueueLevel.SHORT, live.expectedLevel)
        assertTrue(live.rides.isEmpty())
        // Nothing measured by anyone: no line (the lift type's default is a guess, not worth a row).
        val none = LiftWaitInfo.of(ursul, SkierProfile.INTERMEDIATE, RoutingConditions(at(9, 15), timeZone = "UTC"), null, sp)
        assertNull(none.expected)
        assertTrue(none.isEmpty)
    }

    @Test
    fun aPastDaysLiftRowListsEveryRideOnThatLift() {
        fun lift(start: Double, wait: Double, way: app.pistio.core.map.MapWay?) =
            DayEntry(DayEntryKind.LIFT, 0, 0, 0, start, start + 400, way, wait = wait)
        val entries = listOf(lift(at(9, 0), 400.0, ursul), DayEntry(DayEntryKind.RUN, 1, 0, 0, at(9, 7), at(9, 15), null),
            lift(at(9, 20), 10.0, ursul), lift(at(9, 40), 90.0, null))
        val rides = LiftWaitInfo.dayRides(entries, ursul.id, Speech.EN, utc)
        assertEquals(listOf("09:00 · 7 min wait", "09:20 · walk-on"), rides.map { it.line })
        assertEquals(listOf(0, 2), rides.map { it.entry })
    }
}
