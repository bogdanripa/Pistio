package app.pistio.core

import app.pistio.core.activity.DayTimeline
import app.pistio.core.activity.RunSummary
import app.pistio.core.community.Contribution
import app.pistio.core.community.ContributionBook
import app.pistio.core.community.ContributionKind
import app.pistio.core.community.LiveReports
import app.pistio.core.community.QueueTimes
import app.pistio.core.community.SlopeCard
import app.pistio.core.community.applying
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.routing.LiftWaitInfo
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a one-tap report says after the tap, and the numbers it must not make up. */
class ReportFeedbackTest {
    private val map = SampleResort.map()
    private val slope = map.search("53").first()
    private val lift = map.search("fortini").first()
    private val now = 1_700_000_000.0
    private val en = Speech(Lang.EN, null)
    private val book = ContributionBook()

    private fun tap(kind: ContributionKind, wayId: String?, at: Double = now) =
        Contribution.create(kind, map.id, wayId, SampleResort.bottom, "", "me", at).also { book.submit(it, at) }
    private fun mine(kind: ContributionKind, wayId: String?, at: Double = now) = LiveReports.mine(book.all, "me", map.id, wayId, kind, at)
    private fun answered(wayId: String, kind: String) = """{"area":"${map.id}","required":2,"reports":[{"wayId":"$wayId","kind":"$kind",
        "observedAt":$now,"refreshAt":${now + 60},"confirmed":false,"confirmations":1,"disputes":0,"mine":"confirm"}]}"""

    @Test fun saysOthersSeeItOnlyOnceTheServerHasIt() {
        tap(ContributionKind.ICY, slope.id)
        val waiting = assertNotNull(mine(ContributionKind.ICY, slope.id))
        assertEquals("Icy · Saved offline. We'll send it when you have signal.", SlopeCard.sentLine(waiting, slope, false, en))
        assertFalse("see it now" in SlopeCard.sentLine(waiting, slope, true, en))
        book.mergeReports(answered(slope.id, "ICY"), map, "me", waiting.queuedVote, now)
        val sent = assertNotNull(mine(ContributionKind.ICY, slope.id))
        assertEquals("Icy · Thanks! Skiers on this slope see it now.", SlopeCard.sentLine(sent, slope, true, en))
    }

    @Test fun aReportAwayFromEveryWayStaysOnThePhoneAndSaysSo() {
        val c = tap(ContributionKind.FOG, null)
        assertContains(SlopeCard.sentLine(c, null, true, en), "on this phone only")
    }

    @Test fun theTileStaysTickedForTenMinutesAndUndoClearsIt() {
        tap(ContributionKind.ICY, slope.id)
        assertNotNull(mine(ContributionKind.ICY, slope.id, now + 9 * 60))
        assertNull(mine(ContributionKind.ICY, slope.id, now + 11 * 60))
        assertNull(mine(ContributionKind.FOG, slope.id))
        book.dispute(mine(ContributionKind.ICY, slope.id)!!.id, "me", now + 5)
        assertNull(mine(ContributionKind.ICY, slope.id, now + 5))
        assertNull(LiveReports.latestMine(book.all, "me", map.id, slope.id, now + 5))
        // Tapped again after the undo: a new report.
        tap(ContributionKind.ICY, slope.id, now + 10)
        assertNotNull(mine(ContributionKind.ICY, slope.id, now + 10))
    }

    @Test fun undoWorksForASpotToo() {
        val c = tap(ContributionKind.HAZARD, null)
        assertEquals(c.id, LiveReports.latestMine(book.all, "me", map.id, null, now)?.id)
        book.dispute(c.id, "me", now + 5)
        assertNull(LiveReports.latestMine(book.all, "me", map.id, null, now + 5))
    }

    @Test fun someoneElsesReportIsNotMine() {
        book.submit(Contribution.create(ContributionKind.ICY, map.id, slope.id, SampleResort.top, "", "other", now), now)
        assertNull(mine(ContributionKind.ICY, slope.id))
    }

    @Test fun aLongQueueWithoutMinutesMakesUpNoNumber() {
        // Verified, but nobody said how long.
        val c = Contribution.create(ContributionKind.LONG_QUEUE, map.id, lift.id, SampleResort.bottom, "", "u1", now)
        assertNull(QueueTimes.estimate(listOf(c), lift.id, now))
        val cond = RoutingConditions(now).applying(listOf(c))
        assertTrue((cond.queueDelay[lift.id] ?: 0.0) > 0) // the router still leans away from it
        assertNull(LiftWaitInfo.of(lift, SkierProfile.INTERMEDIATE, cond, null, en).expected)
        // Someone who gives the minutes is believed.
        assertEquals(12, QueueTimes.estimate(listOf(c, c.copy(id = "x", value = "12 min")), lift.id, now)?.minutes)
    }

    @Test fun atALiftTheLiftReportsComeFirst() {
        assertEquals(listOf(ContributionKind.LONG_QUEUE, ContributionKind.CLOSURE), LiveReports.order(lift).take(2))
        for (w in listOf(lift, slope, null)) assertEquals(ContributionKind.liveReports.toSet(), LiveReports.order(w).toSet())
        assertEquals(8, LiveReports.order(lift).size)
    }

    @Test fun otherPlacesNearbyWithoutTheChosenOne() {
        val at = SampleResort.bottom
        val chosen = assertNotNull(LiveReports.pin(map, at))
        val others = LiveReports.others(map, at, chosen)
        assertTrue(others.isNotEmpty())
        assertFalse(others.any { it.id == chosen.id })
        assertTrue(others.size <= LiveReports.CHOICES)
    }

    @Test fun theLastRunThatIsOver() {
        fun run(n: Int) = RunSummary(n, 0, 1, now, 360.0, 2_800.0, 420.0, 15.0)
        assertNull(DayTimeline.lastRun(emptyList(), false, en))
        assertNull(DayTimeline.lastRun(listOf(run(1)), true, en))
        assertEquals("Run 4 · 2.8 km · 420 m down · 6 min", DayTimeline.lastRun(listOf(run(3), run(4)), false, en))
        assertContains(DayTimeline.lastRun(listOf(run(3), run(4)), true, en)!!, "Run 3")
        assertEquals("Coborârea 4 · 2,8 km · 420 m diferență · 6 min", DayTimeline.lastRun(listOf(run(4)), false, Speech(Lang.RO, null)))
    }
}
