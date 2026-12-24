package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.social.LiveFix
import app.pistio.core.social.LiveFriends
import app.pistio.core.social.LiveFriends.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveFriendsTest {
    private val t0 = 1_797_000_000.0
    private var saved: Pair<String?, Boolean> = null to false
    private fun engine() = LiveFriends(saved.first, saved.second) { d, p -> saved = d to p }.also { it.backoff.random = { 0.5 } }

    private fun now(s: Double = 0.0, online: Boolean = true, signedIn: Boolean = true, sharing: Boolean = true, audience: Boolean = true,
                    recording: Boolean = true, foreground: Boolean = false, dayStart: Double? = t0 - 600) =
        LiveFriends.Now(t0 + s, online, signedIn, sharing, audience, recording, foreground, dayStart)

    private fun LiveFriends.at(s: Double, inArea: Boolean = true, accuracy: Double? = 5.0, now: LiveFriends.Now = now(s)) {
        val p = TrackPoint(t0 + s, Coordinate(45.355 + s / 10_000, 25.50), horizontalAccuracy = accuracy)
        publish(p, ActivityKind.SKIING, inArea, now) {
            LiveFix(p.coordinate.latitude, 25.50, activity = "SKIING", area = "sinaia", at = p.time, dayStart = now.dayStart)
        }
    }

    private fun LiveFriends.send(s: Double, status: Int = 200, now: LiveFriends.Now = now(s)): Kind? =
        next(now)?.let { answered(it, status, t0 + s); it.kind }

    @Test
    fun movingGoesEveryHalfMinuteAndOneAtATime() {
        val f = engine()
        f.at(0.0)
        val first = assertNotNull(f.next(now()))
        f.at(40.0)
        assertNull(f.next(now(40.0)), "the first is still on its way")
        assertNull(f.answered(first, 200, t0 + 1))
        assertEquals(Kind.LIVE, f.send(41.0))
        f.at(50.0)
        assertNull(f.send(50.0), "too soon")
        assertEquals(true, saved.second)
    }

    @Test
    fun offlineOnlyTheLatestWaits() {
        val f = engine()
        for (s in 0..300 step 10) f.at(s.toDouble(), now = now(s.toDouble(), online = false))
        assertNull(f.next(now(300.0, online = false)))
        val send = assertNotNull(f.next(now(500.0)))
        assertEquals("location_flushed_late", f.answered(send, 200, t0 + 500)?.event)
        assertNull(f.next(now(600.0)))
    }

    @Test
    fun leavingTheSkiAreaIsTheLastWord() {
        val f = engine()
        f.at(0.0)
        val live = assertNotNull(f.next(now()))
        f.at(10.0, inArea = false)
        assertNull(f.next(now(10.0)), "not before the position on its way has been answered")
        f.answered(live, 200, t0 + 11)
        assertEquals(Kind.AWAY, f.send(100.0, status = 0))
        assertNull(f.send(110.0), "asked again a minute later")
        // Also without a new fix, and after a relaunch once a fix says I'm away.
        assertEquals(Kind.AWAY, f.send(161.0))
        assertFalse(saved.second)
        assertNull(f.send(300.0))
    }

    @Test
    fun aRoughFixDoesNotMeanIveLeft() {
        val f = engine()
        f.at(0.0)
        f.send(0.0)
        f.at(100.0, inArea = false, accuracy = 900.0)
        assertNull(f.send(100.0))
        f.at(200.0)
        assertEquals(Kind.LIVE, f.send(200.0))
    }

    @Test
    fun nobodyToSeeMeOnePositionADay() {
        val alone = { s: Double -> now(s, audience = false) }
        val f = engine()
        f.at(0.0, now = alone(0.0))
        assertEquals(Kind.DAY, f.send(0.0, now = alone(0.0)))
        assertNotNull(saved.first)
        f.at(60.0, now = alone(60.0))
        assertNull(f.send(60.0, now = alone(60.0)))
        val again = engine()
        again.at(120.0, now = alone(120.0))
        assertNull(again.send(120.0, now = alone(120.0)), "also after a relaunch")
        assertNull(engine().also { it.at(0.0, now = now(audience = false, dayStart = null)) }.next(now(audience = false)), "not recording")
    }

    @Test
    fun sharingOffIsSaidOnceAndNothingWaitingGoes() {
        val f = engine()
        f.at(0.0, now = now(online = false))
        val off = { s: Double -> now(s, sharing = false) }
        assertEquals(Kind.PAUSE, f.send(10.0, status = 500, now = off(10.0)))
        assertNull(f.send(12.0, now = off(12.0)))
        assertEquals(Kind.PAUSE, f.send(30.0, now = off(30.0)))
        assertNull(f.send(60.0, now = off(60.0)))
        assertNull(f.send(70.0), "back on: the old fix is gone")
        f.at(80.0)
        assertEquals(Kind.LIVE, f.send(80.0))
        assertEquals(Kind.PAUSE, f.send(100.0, now = off(100.0)), "off again")
    }

    @Test
    fun aFailedSendIsLoggedOnceAndBacksOff() {
        val f = engine()
        f.at(0.0)
        val s = assertNotNull(f.next(now()))
        assertEquals("location_send_failed", f.answered(s, 503, t0)?.event)
        assertNull(f.next(now(1.0)))
        val t = assertNotNull(f.next(now(60.0)))
        assertNull(f.answered(t, 503, t0 + 60))
    }

    @Test
    fun aFirstFriendTurnsItOn() {
        val f = engine()
        f.at(0.0, now = now(audience = false))
        assertFalse(f.round(now(audience = false)).again)
        assertTrue(f.round(now(0.0, audience = false).copy(time = t0 + 400)).checkFriends)
        assertFalse(f.round(now(500.0, audience = false)).checkFriends)
        f.polling(t0 + 500)
        val r = f.round(now(510.0))
        assertTrue(r.again && r.poll)
        assertFalse(f.round(now(511.0)).again)
    }

    @Test
    fun pollsFollowTheScreen() {
        val f = engine()
        f.round(now())
        f.polling(t0)
        assertTrue(f.round(now(15.0, foreground = true)).poll)
        assertFalse(f.round(now(30.0)).poll)
        assertTrue(f.round(now(60.0)).poll)
        assertFalse(f.round(now(60.0, recording = false)).poll)
        assertTrue(f.round(now(120.0, recording = false)).poll)
        assertFalse(f.round(now(120.0, online = false)).poll)
        assertFalse(f.round(now(120.0, signedIn = false)).poll)
        assertTrue(f.pollFailed(502, t0 + 120))
        assertFalse(f.mayPoll(now(130.0)))
        assertFalse(f.pollFailed(502, t0 + 140))
        assertEquals(2, f.polled()?.data?.get("failures"))
        assertNull(f.polled())
        assertFalse(f.pollFailed(401, t0 + 150))
    }

    @Test
    fun signedOutNothingWaits() {
        val f = engine()
        f.at(0.0, now = now(online = false))
        f.clear()
        assertNull(f.next(now(10.0)))
        assertNull(f.lastPoint)
        f.at(20.0)
        assertEquals(Kind.LIVE, f.send(20.0))
    }

    @Test
    fun aReportNeedsMyPlaceOnlyWhenNobodySeesMe() {
        val f = engine()
        assertFalse(f.wantsReport(now(audience = false)), "no fix yet")
        f.at(0.0)
        assertTrue(f.wantsReport(now(audience = false)))
        assertFalse(f.wantsReport(now()))
        assertFalse(f.wantsReport(now(audience = false, dayStart = null)))
        f.reported(200)
        assertTrue(saved.second)
    }

    @Test
    fun aPhoneOnAHutsTableChecksIn() {
        val f = engine()
        assertFalse(f.checksIn(now()), "no position yet")
        f.at(0.0)
        assertFalse(f.checksIn(now()), "not on the server yet")
        f.send(0.0)
        assertTrue(f.checksIn(now(10.0)))
        assertFalse(f.checksIn(now(10.0, sharing = false)))
        assertFalse(f.checksIn(now(10.0, audience = false)))
        assertFalse(f.checksIn(now(10.0, dayStart = null)), "the day is over")
        assertFalse(f.checksIn(now(10.0, signedIn = false)))
        // An hour without a fix: the same polls as ever, and nothing about the position or its age changes.
        var polls = 0
        for (s in 60..3600 step 60) {
            val n = now(s.toDouble())
            if (!f.round(n).poll) continue
            polls++
            f.polling(n.time)
            assertTrue(f.checksIn(n))
            assertNull(f.checkedIn(n.time))
        }
        assertEquals(60, polls)
        assertEquals(t0, f.lastPoint?.time)
        // Skiing again: how it went is logged once.
        f.at(3630.0)
        val log = assertNotNull(f.checkedIn(t0 + 3660))
        assertEquals("break_check_ins", log.event)
        assertEquals(mapOf<String, Any>("minutes" to 60, "n" to 57, "longestGapS" to 240), log.data)
        assertNull(f.checkedIn(t0 + 3700))
    }

    @Test
    fun aPhoneThatSleptOrWentHomeSaysSo() {
        val f = engine()
        f.at(0.0); f.send(0.0)
        f.checkedIn(t0 + 240)
        // Asleep for 40 minutes, then skiing.
        f.at(2640.0)
        assertEquals(2400, f.checkedIn(t0 + 2650)?.data?.get("longestGapS"))
        // Left the ski area: no more signs of life, also before the server has been told.
        f.at(2700.0, inArea = false)
        assertFalse(f.checksIn(now(2701.0)))
        // A break the day ended in isn't logged the next day.
        val g = engine()
        g.at(0.0); g.send(0.0); g.checkedIn(t0 + 600)
        g.round(now(700.0, dayStart = null))
        g.at(80_000.0)
        assertNull(g.checkedIn(t0 + 80_010))
    }
}
