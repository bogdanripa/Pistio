package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.DayLeg
import app.pistio.core.i18n.Speech
import app.pistio.core.map.LiftType
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.WayType
import app.pistio.core.routing.Itinerary
import app.pistio.core.routing.LiftWaits
import app.pistio.core.routing.PaceBook
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LiftWaitsAndPaceTest {
    private val map = SampleResort.map()
    private val router = Router(map)
    private val now = 1_700_000_000.0
    private val ursul = map.search("ursul").first()

    @Test
    fun everyLiftHasDeadTimeEvenWithoutAQueue() {
        assertEquals(180.0, LiftType.CHAIR_LIFT.boardingTime)
        assertEquals(240.0, LiftType.GONDOLA.boardingTime)
        assertEquals(420.0, LiftType.CABLE_CAR.boardingTime)
        assertEquals(120.0, LiftType.T_BAR.boardingTime)
        val p = SkierProfile.INTERMEDIATE
        val t = ursul.liftType!!
        fun deadTime(c: RoutingConditions) = LiftWaits.estimate(ursul, t, p, c, 0.0).seconds
        assertEquals(t.boardingTime, deadTime(RoutingConditions(now)))
        // A short reported queue doesn't make it shorter than usual; a long one replaces it, plus getting on.
        assertEquals(t.boardingTime, deadTime(RoutingConditions(now, queueDelay = mapOf(ursul.id to 30.0))))
        assertEquals(660.0, deadTime(RoutingConditions(now, queueDelay = mapOf(ursul.id to 600.0))))
    }

    @Test
    fun theItinerarySaysHowLongTheWaitIsAndWhetherItIsLive() {
        val bottom = map.nearestNode(SampleResort.bottom)!!
        val typical = assertNotNull(router.route(SampleResort.top, bottom, SkierProfile.BEGINNER, RoutingConditions(now)))
        val ride = Itinerary.legs(typical, map.ways).first { it.liftType != null }
        assertEquals(ursul.liftType!!.boardingTime, ride.wait)
        assertTrue(ride.rideLine(Speech.EN)!!.startsWith("~2 min wait · typical"), ride.rideLine(Speech.EN))
        val busy = RoutingConditions(now, queueDelay = mapOf(ursul.id to 540.0), liveQueues = setOf(ursul.id))
        val live = assertNotNull(router.route(SampleResort.top, bottom, SkierProfile.BEGINNER, busy))
        val r2 = Itinerary.legs(live, map.ways).first { it.liftType != null }
        // The live 9-min queue (+1 min getting on) counts in full only right away: by the time this skier gets
        // down to the lift it has partly faded toward the usual wait.
        val w = 1 - (r2.waitAt - now) / LiftWaits.LIVE_HORIZON
        assertEquals(600.0 * w + ursul.liftType!!.boardingTime * (1 - w), r2.wait, 1e-6)
        assertTrue(r2.rideLine(Speech.EN)!!.contains("min wait · live"), r2.rideLine(Speech.EN))
        // Standing at the bottom: the live wait as it is.
        val atOnce = assertNotNull(router.route(ursul.geometry.first(), map.nearestNode(ursul.geometry.last())!!, SkierProfile.BEGINNER, busy))
        assertTrue(Itinerary.legs(atOnce, map.ways).first { it.liftType != null }.rideLine(Speech.EN)!!.startsWith("~10 min wait · live"))
    }

    private val red = map.ways.values.first { it.type == WayType.PISTE && it.difficulty == PisteDifficulty.INTERMEDIATE }

    private fun redRun(speed: Double, seconds: Double = 120.0) =
        DayLeg(ActivityKind.SKIING, 0.0, seconds, red, speed * seconds, 200.0, 0.0, red.geometry.first(), red.geometry.last())

    @Test
    fun yourPaceOnRedsIsLearnedAndTrustedAsDataBuildsUp() {
        val base = SkierProfile.INTERMEDIATE
        val expected = base.levelSpeedOn(PisteDifficulty.INTERMEDIATE)
        // You ski reds 30% faster than the level's default (moving speed, before the allowance for turns).
        val fast = expected * 1.3 / 0.85
        val oneRun = PaceBook().learn(listOf(redRun(fast)), emptyList(), base)
        val one = oneRun.apply(base).pace.getValue("intermediate")
        assertTrue(one > 1.0 && one < 1.15, "$one")
        var book = oneRun
        repeat(10) { book = book.learn(listOf(redRun(fast, 300.0)), emptyList(), base) }
        val many = book.apply(base).pace.getValue("intermediate")
        assertTrue(many > 1.2 && many <= 1.3, "$many")
        assertEquals(expected * many, book.apply(base).speedOn(PisteDifficulty.INTERMEDIATE), 1e-9)
        // Blues are untouched: nothing was learned about them.
        assertEquals(base.speedOn(PisteDifficulty.EASY), book.apply(base).speedOn(PisteDifficulty.EASY))
        assertTrue(book.summary(Speech.EN, base, app.pistio.core.routing.PaceReference.FIRST).first().endsWith("on reds (from 11 runs)"), book.summary(Speech.EN, base, app.pistio.core.routing.PaceReference.FIRST).first())
    }

    @Test
    fun newDaysMoveTheAverageSoItFollowsYouAsYouImprove() {
        val base = SkierProfile.INTERMEDIATE
        val expected = base.levelSpeedOn(PisteDifficulty.INTERMEDIATE) / 0.85
        var book = PaceBook()
        repeat(20) { book = book.learn(listOf(redRun(expected * 0.8, 600.0)), emptyList(), base) }
        val slow = book.slopes.getValue("intermediate").factor
        repeat(5) { book = book.learn(listOf(redRun(expected * 1.2, 600.0)), emptyList(), base) }
        assertTrue(book.slopes.getValue("intermediate").factor > slow + 0.2, "${book.slopes}")
    }

    @Test
    fun yourOwnLiftWaitsPullTheDefaultTowardThem() {
        val base = SkierProfile.INTERMEDIATE
        // You always walk on: measured waits of 0 s, so your dead time is a minute (getting on).
        val book = PaceBook().learn(emptyList(), List(9) { LiftType.CHAIR_LIFT to 0.0 }, base)
        val p = book.apply(base)
        val chair = p.liftDeadTime.getValue("chair_lift")
        assertEquals(180.0 * 0.25 + 60.0 * 0.75, chair, 1e-9)
        assertEquals(LiftType.GONDOLA.boardingTime, LiftWaits.typical(LiftType.GONDOLA, p))
    }

    @Test
    fun theBookSurvivesStorage() {
        val book = PaceBook().learn(listOf(redRun(8.0)), listOf(LiftType.GONDOLA to 120.0), SkierProfile.INTERMEDIATE)
        assertEquals(book, PaceBook.decode(book.encode()))
        assertEquals(PaceBook(), PaceBook.decode("garbage"))
    }

    @Test
    fun topOrBottomOfASlopeOrLiftEachWithItsOwnTime() {
        val sp = Speech.EN
        val opts = app.pistio.core.routing.WayEnds.options(ursul, map, router, SampleResort.bottom, SkierProfile.INTERMEDIATE, RoutingConditions(now), sp)
        assertEquals(listOf("Top station", "Bottom station"), opts.map { it.label })
        assertEquals(ursul.geometry.last(), opts[0].coordinate)
        // Reaching the top means riding it, so it takes longer than its bottom.
        val top = assertNotNull(opts[0].route); val bottom = assertNotNull(opts[1].route)
        assertTrue(top.steps.any { it.wayId == ursul.id }, top.summary)
        assertTrue(top.duration > bottom.duration)
        assertEquals(red.geometry.first(), app.pistio.core.routing.WayEnds.coordinate(red, app.pistio.core.routing.WayEnd.TOP))
        assertTrue(app.pistio.core.routing.WayEnds.label(red, app.pistio.core.routing.WayEnd.BOTTOM, sp) == "Bottom")
        assertEquals(app.pistio.core.routing.WayEnd.TOP, app.pistio.core.routing.WayEnds.parse("Sus"))
        assertEquals(null, app.pistio.core.routing.WayEnds.parse("hmm"))
    }
}
