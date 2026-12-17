package app.pistio.core

import app.pistio.core.i18n.Speech
import app.pistio.core.routing.RouteAdvice
import app.pistio.core.routing.RouteProgress
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlin.test.Test
import kotlin.test.assertEquals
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
}
