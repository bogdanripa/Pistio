package app.pistio.core

import app.pistio.core.i18n.Speech
import app.pistio.core.routing.RouteAdvice
import app.pistio.core.routing.RouteOffers
import app.pistio.core.routing.Route
import app.pistio.core.routing.RouteProgress
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RouteAdviceTest {
    private val map = SampleResort.map()
    private val router = Router(map)
    private val now = 1_700_000_000.0
    private val bottom = map.nearestNode(SampleResort.bottom)!!

    @Test
    fun previewLinesReadWell() {
        val r = assertNotNull(router.route(SampleResort.top, bottom, SkierProfile.BEGINNER, RoutingConditions(now)))
        assertEquals("≈ 18 min · arrive 14:32", RouteAdvice.etaLine(18 * 60.0, "14:32", Speech.EN))
        assertEquals("≈ 1 h 05", RouteAdvice.about(65 * 60.0))
        assertEquals(1, RouteAdvice.lifts(r))
        assertTrue(RouteAdvice.detailLine(r, Speech.EN).endsWith("· 1 lift"))
    }

    @Test
    fun aLongQueueMakesTheLiftWaySlowerAndTheOtherWayWorthOffering() {
        val viaLift = assertNotNull(router.route(SampleResort.top, bottom, SkierProfile.BEGINNER, RoutingConditions(now)))
        assertEquals("Blue 12 → Drag lift Ursul → Blue 14", viaLift.summary)
        val ursul = map.search("ursul").first().id
        // 25 minutes at the drag lift: it replaces the usual 2 min dead time (plus a minute to get on).
        val busy = RoutingConditions(now, queueDelay = mapOf(ursul to 1500.0))
        val same = assertNotNull(router.route(SampleResort.top, bottom, SkierProfile.BEGINNER, busy))
        assertEquals(viaLift.summary, same.summary)
        assertEquals(viaLift.duration + 1500 + 60 - 120, same.duration, 1.0)
        // An intermediate can skip the lift via red 53: worth offering, with what's different and how much it saves.
        val red = assertNotNull(router.route(SampleResort.top, bottom, SkierProfile.INTERMEDIATE, busy))
        val saved = assertNotNull(RouteAdvice.savings(same.duration, same, red))
        assertTrue(saved > 1400)
        assertEquals("Red 53 Lupului", RouteAdvice.via(same, red))
        assertTrue(RouteAdvice.fasterLine(saved, RouteAdvice.via(same, red), Speech.EN).startsWith("Faster route via Red 53 Lupului, saves "))
    }

    @Test
    fun smallGainsAndTheSameWayAreNotOffered() {
        val r = assertNotNull(router.route(SampleResort.top, bottom, SkierProfile.INTERMEDIATE, RoutingConditions(now)))
        assertNull(RouteAdvice.savings(r.duration + 60, r, r))           // same way
        assertNull(RouteAdvice.savings(r.duration, r, r.copy(duration = r.duration - 60))) // a minute isn't worth it
    }

    @Test
    fun rerouteNeedsToBeOffForTenSeconds() {
        val r = assertNotNull(router.route(SampleResort.top, bottom, SkierProfile.INTERMEDIATE, RoutingConditions(now)))
        val p = RouteProgress(r)
        val off = Coordinate(45.005, 25.012)
        assertEquals(RouteProgress.State.ON_ROUTE, p.update(off, now))
        assertEquals(RouteProgress.State.ON_ROUTE, p.update(off, now + 2))
        assertEquals(RouteProgress.State.ON_ROUTE, p.update(off, now + 4)) // three fixes, only 4 s: a swerve
        assertEquals(RouteProgress.State.OFF_ROUTE, p.update(off, now + 11))
        // Back on the route resets it.
        val q = RouteProgress(r)
        q.update(off, now); q.update(off, now + 6)
        assertEquals(RouteProgress.State.ON_ROUTE, q.update(Coordinate(45.005, 25.002), now + 12))
        assertEquals(RouteProgress.State.ON_ROUTE, q.update(off, now + 20))
    }

    @Test
    fun standingStillPushesTheArrivalBack() {
        // The remaining time doesn't shrink while you stand, so arrival = now + remaining moves with the clock.
        val r = assertNotNull(router.route(SampleResort.top, bottom, SkierProfile.INTERMEDIATE, RoutingConditions(now)))
        val guide = app.pistio.core.guidance.VoiceGuide.create(r, map, "bottom")
        guide.update(SampleResort.top, 0.0)
        val left = guide.remainingSeconds
        guide.update(SampleResort.top, 0.0)
        assertEquals(left, guide.remainingSeconds, 0.5)
        assertTrue(now + 120 + guide.remainingSeconds > now + left + 100)
    }

    private fun intermediate(closed: Set<String> = emptySet()): Route =
        assertNotNull(router.route(SampleResort.top, bottom, SkierProfile.INTERMEDIATE, RoutingConditions(now, closedWays = closed)))

    @Test
    fun aClosureAheadOffersAnotherWayEvenIfSlower() {
        val r = intermediate()
        val red = map.search("53").first().id
        assertTrue(r.steps.any { it.wayId == red })
        val closed = setOf(red)
        val alt = intermediate(closed)
        assertTrue(alt.duration > r.duration)
        val offers = RouteOffers()
        assertFalse(offers.wanted(now, r, r, offered = r.copy(steps = alt.steps), closed = closed)) // a good offer stays
        assertTrue(offers.wanted(now, r, r, offered = r, closed = closed))    // one into the closure doesn't
        val o = assertNotNull(offers.offer(now, r.duration, r, r, alt, closed, Speech.EN))
        assertEquals("closure", o.reason)
        assertTrue(o.line.startsWith("Red 53 Lupului reported closed. New route via "), o.line)
        assertNull(offers.offer(now, r.duration, r, r, r, closed, Speech.EN)) // no way around it: only the warning
        assertNull(offers.offer(now, r.duration, r, r, alt, emptySet(), Speech.EN)) // slower and nothing closed
        offers.dismissed(now)
        assertFalse(offers.wanted(now + 60, r, r, null, closed))
        assertFalse(offers.wanted(now + 599, r, r, null, emptySet()))
        assertTrue(offers.wanted(now + 600, r, r, null, closed)) // faster ways may be offered again
        assertNull(offers.offer(now + 600, r.duration, r, r, alt, closed, Speech.EN)) // but not that closure
    }

    @Test
    fun dismissingAFasterWayDoesNotHideALaterClosure() {
        val r = intermediate()
        val offers = RouteOffers().apply { dismissed(now) }
        assertFalse(offers.wanted(now + 60, r, r, null, emptySet()))
        assertTrue(offers.wanted(now + 60, r, r, null, setOf(r.steps.last { it.type != app.pistio.core.map.WayType.CONNECTOR }.wayId)))
        assertTrue(offers.due(now))
        assertFalse(offers.due(now + 59))
        assertTrue(offers.due(now + 60))
    }

    @Test
    fun aClosureBehindOrAlreadyBeingSkiedIsNotAhead() {
        val r = intermediate()
        val first = r.steps.first()
        val closed = setOf(first.wayId)
        assertEquals(first.wayId, RouteOffers.closedAhead(r, null, closed)?.wayId)
        val begun = r.copy(steps = listOf(first.copy(distance = first.distance - 80)) + r.steps.drop(1))
        assertNull(RouteOffers.closedAhead(r, begun, closed))
        if (r.steps.size > 1) assertNull(RouteOffers.closedAhead(r, r.copy(steps = r.steps.drop(1)), closed - r.steps.drop(1).map { it.wayId }.toSet()))
        assertNull(RouteOffers.closedAhead(r, r, emptySet()))
    }
}
