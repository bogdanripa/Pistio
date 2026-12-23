package app.pistio.core

import app.pistio.core.group.DemoGroup
import app.pistio.core.group.FriendFix
import app.pistio.core.group.Regroup
import app.pistio.core.group.RegroupStatus
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import app.pistio.core.voice.VoiceCommands
import app.pistio.core.voice.VoiceIntent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "I'm at the bottom of Fortini: is everyone coming?" on the sample resort (see RoutingTest). */
class RegroupTest {
    private val map = SampleResort.map()
    private val router = Router(map)
    private val t0 = 1_700_000_000.0
    private fun cond(t: Double) = RoutingConditions(t)

    private val onRed53 = Coordinate(45.005, 25.002)
    private val onBlue12 = Coordinate(45.009, 25.006)
    private val lowerBlue12 = Coordinate(45.004, 25.009)
    private val onBlack7 = Coordinate(45.005, 24.999)

    private fun fix(id: String, name: String, c: Coordinate, t: Double, at: Double = t) =
        FriendFix(id, name, c, SkierProfile.INTERMEDIATE, at)

    private fun regroup() = Regroup(router, SampleResort.bottom, "Fortini bottom", t0)

    @Test
    fun startSummaryAndTogetherTime() {
        val r = regroup()
        val s = r.update(listOf(
            fix("a", "Ana", SampleResort.bottom, t0),
            fix("m", "Mihai", onRed53, t0),
        ), t0, cond(t0))
        assertEquals(RegroupStatus.HERE, s.members[0].status)
        assertEquals(RegroupStatus.COMING, s.members[1].status)
        val eta = assertNotNull(s.members[1].eta)
        assertEquals(eta, s.allTogetherIn)
        assertTrue(s.spoken.startsWith("Ana is here. Mihai is about"), s.spoken)
        assertTrue(s.spoken.contains("You'll all be together in about"), s.spoken)
        assertTrue(s.news.isEmpty(), "the start is summed up, not announced as news")
    }

    @Test
    fun wrongTurnIsDetectedAndEtaGrows() {
        val r = regroup()
        val first = r.update(listOf(fix("m", "Mihai", SampleResort.top, t0)), t0, cond(t0))
        val expected = assertNotNull(first.members[0].eta)
        // Mihai skis blue 12 instead of red 53: now needs the Ursul drag lift.
        var s = first
        for (i in 1..4) s = r.update(listOf(fix("m", "Mihai", if (i < 3) onBlue12 else lowerBlue12, t0 + 30.0 * i)), t0 + 30.0 * i, cond(t0 + 30.0 * i))
        val m = s.members[0]
        assertEquals(RegroupStatus.OFF_COURSE, m.status)
        assertTrue(m.route!!.summary.contains("Ursul"), m.route!!.summary)
        assertTrue(m.eta!! > 0 && m.eta!! > expected - 120 * 1.0, "${m.eta} vs $expected")
    }

    @Test
    fun wrongTurnNewsIsAnnouncedOnce() {
        val r = regroup()
        r.update(listOf(fix("m", "Mihai", SampleResort.top, t0)), t0, cond(t0))
        val news = (1..5).flatMap { i ->
            r.update(listOf(fix("m", "Mihai", lowerBlue12, t0 + 20.0 * i)), t0 + 20.0 * i, cond(t0 + 20.0 * i)).news
        }
        assertEquals(1, news.count { it.startsWith("Mihai took a different way") }, news.toString())
    }

    @Test
    fun longStopRaisesConcernButNotAtFirst() {
        val r = regroup()
        r.update(listOf(fix("i", "Ioana", onBlack7, t0)), t0, cond(t0))
        val twoMin = r.update(listOf(fix("i", "Ioana", onBlack7, t0 + 150)), t0 + 150, cond(t0 + 150))
        assertEquals(RegroupStatus.STOPPED, twoMin.members[0].status)
        assertTrue(twoMin.togetherIsMinimum)
        assertTrue(twoMin.spoken.contains("together in at least"), twoMin.spoken)
        assertTrue(!twoMin.members[0].concern)
        assertTrue(twoMin.news.isEmpty(), twoMin.news.toString())
        val sixMin = r.update(listOf(fix("i", "Ioana", onBlack7, t0 + 360)), t0 + 360, cond(t0 + 360))
        assertTrue(sixMin.members[0].concern)
        assertEquals(listOf("Ioana hasn't moved for 6 minutes on black 7."), sixMin.news)
        // Moving again.
        val moving = r.update(listOf(fix("i", "Ioana", Coordinate(45.002, 24.9995), t0 + 380)), t0 + 380, cond(t0 + 380))
        assertEquals(RegroupStatus.COMING, moving.members[0].status)
        assertTrue(moving.news.single().startsWith("Ioana is moving again"), moving.news.toString())
    }

    @Test
    fun stopAtRestaurantIsNotAConcern() {
        val r = regroup()
        val cabana = Coordinate(45.0101, 25.0002)
        r.update(listOf(fix("i", "Ioana", cabana, t0)), t0, cond(t0))
        val s = r.update(listOf(fix("i", "Ioana", cabana, t0 + 900)), t0 + 900, cond(t0 + 900))
        assertEquals(RegroupStatus.STOPPED, s.members[0].status)
        assertTrue(!s.members[0].concern)
    }

    @Test
    fun silenceShowsLastSeenAndBecomesConcernAfterTenMinutes() {
        val r = regroup()
        r.update(listOf(fix("d", "Dan", onRed53, t0)), t0, cond(t0))
        val s4 = r.update(listOf(fix("d", "Dan", onRed53, t0 + 240, at = t0)), t0 + 240, cond(t0 + 240))
        assertEquals(RegroupStatus.LAST_SEEN, s4.members[0].status)
        assertTrue(!s4.members[0].concern)
        assertNull(s4.allTogetherIn, "unknown while someone is silent")
        val s11 = r.update(listOf(fix("d", "Dan", onRed53, t0 + 660, at = t0)), t0 + 660, cond(t0 + 660))
        assertTrue(s11.members[0].concern)
        assertEquals("Dan was last seen 11 minutes ago on red 53, Lupului.", s11.news.single())
    }

    @Test
    fun everyoneHereIsAnnouncedOnce() {
        val r = regroup()
        r.update(listOf(fix("a", "Ana", onRed53, t0)), t0, cond(t0))
        val s = r.update(listOf(fix("a", "Ana", SampleResort.bottom, t0 + 60)), t0 + 60, cond(t0 + 60))
        assertTrue(s.everyoneHere)
        assertEquals(listOf("Everyone's here."), s.news)
        assertEquals(0.0, s.allTogetherIn)
        assertTrue(r.update(listOf(fix("a", "Ana", SampleResort.bottom, t0 + 70)), t0 + 70, cond(t0 + 70)).news.isEmpty())
    }

    @Test
    fun demoGroupArrives() {
        val r = regroup()
        val demo = DemoGroup(router, SampleResort.bottom, t0, cond(t0))
        val start = r.update(demo.fixes(t0), t0, cond(t0))
        assertTrue(start.members.isNotEmpty())
        val later = r.update(demo.fixes(t0 + 3600), t0 + 3600, cond(t0 + 3600))
        assertTrue(later.everyoneHere, later.spoken)
    }

    @Test
    fun voiceAsksForTheGroup() {
        for (q in listOf("where is everyone", "Is everyone coming?", "where are the others", "unde sunt ceilalți", "wait for the group")) {
            assertEquals(VoiceIntent.GROUP_STATUS, VoiceCommands.parse(q, map).intent, q)
        }
        assertEquals(VoiceIntent.WHERE_AM_I, VoiceCommands.parse("where am I", map).intent)
    }

    @Test
    fun whoeverTurnedSharingOffHasNoPlace() {
        val r = regroup()
        r.update(listOf(fix("m", "Mihai", onRed53, t0)), t0, cond(t0))
        val off = fix("m", "Mihai", Coordinate(0.0, 0.0), t0 + 30).copy(sharingPaused = true)
        val m = r.update(listOf(off), t0 + 60, cond(t0 + 60)).members[0]
        assertEquals(RegroupStatus.PAUSED, m.status)
        assertNull(m.eta)
        assertNull(m.route)
        val back = r.update(listOf(fix("m", "Mihai", onRed53, t0 + 90)), t0 + 90, cond(t0 + 90)).members[0]
        assertEquals(RegroupStatus.COMING, back.status, "back on their way, not lost")
    }
}
