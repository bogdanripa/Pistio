package app.pistio.core

import app.pistio.core.i18n.Speech
import app.pistio.core.social.FriendNudge
import app.pistio.core.social.FriendNudgePlace
import app.pistio.core.social.FriendNudgeState
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FriendNudgeTest {
    private val zone = TimeZone.of("Europe/Bucharest")
    private val nudge = FriendNudge(FriendNudge.Config(), zone)
    private val day = FriendNudge.DAY

    /** Saturday 2026-12-19, 10:00 in Bucharest (08:00 UTC). */
    private val t0 = Instant.parse("2026-12-19T08:00:00Z").toEpochMilliseconds() / 1000.0

    private fun local(t: Double) = Instant.fromEpochMilliseconds((t * 1000).toLong()).toLocalDateTime(zone)

    private fun fresh(friends: Int = 0, now: Double = t0) = nudge.update(FriendNudgeState(), friends, now)

    @Test
    fun homeCardForFewFriendsNotWhileRecordingNorForDemo() {
        val s = fresh()
        assertTrue(nudge.showCard(s, FriendNudgePlace.HOME, 0, recording = false, demo = false, now = t0))
        assertTrue(nudge.showCard(s, FriendNudgePlace.HOME, 1, recording = false, demo = false, now = t0))
        assertFalse(nudge.showCard(s, FriendNudgePlace.HOME, 2, recording = false, demo = false, now = t0))
        assertFalse(nudge.showCard(s, FriendNudgePlace.HOME, 0, recording = true, demo = false, now = t0))
        // The store reviewer and guests: never.
        assertFalse(nudge.showCard(s, FriendNudgePlace.HOME, 0, recording = false, demo = true, now = t0))
        assertFalse(nudge.showCard(s, FriendNudgePlace.FRIENDS, 0, recording = false, demo = true, now = t0))
        assertFalse(nudge.showCard(s, FriendNudgePlace.AFTER_DAY, 0, recording = false, demo = true, now = t0))
    }

    @Test
    fun dismissedCardComesBackLaterEachTime() {
        var s = nudge.dismissed(fresh(), t0)
        assertFalse(nudge.showCard(s, FriendNudgePlace.HOME, 0, false, false, t0 + 2 * day))
        assertTrue(nudge.showCard(s, FriendNudgePlace.HOME, 0, false, false, t0 + 3 * day))
        s = nudge.dismissed(s, t0 + 3 * day)
        assertFalse(nudge.showCard(s, FriendNudgePlace.HOME, 0, false, false, t0 + 9 * day))
        assertTrue(nudge.showCard(s, FriendNudgePlace.HOME, 0, false, false, t0 + 10 * day))
        s = nudge.dismissed(nudge.dismissed(s, t0 + 10 * day), t0 + 30 * day)
        assertEquals(4, s.dismissals)
        assertFalse(nudge.showCard(s, FriendNudgePlace.HOME, 0, false, false, t0 + 59 * day))
        assertTrue(nudge.showCard(s, FriendNudgePlace.HOME, 0, false, false, t0 + 60 * day))
    }

    @Test
    fun emptyFriendsListAlwaysHasTheEmptyState() {
        val s = nudge.dismissed(nudge.dismissed(fresh(), t0), t0)
        assertTrue(nudge.showCard(s, FriendNudgePlace.FRIENDS, 0, false, false, t0))
        assertFalse(nudge.showCard(s, FriendNudgePlace.FRIENDS, 1, false, false, t0))
    }

    @Test
    fun afterTheFirstDayThenAtMostEveryFewDays() {
        var s = fresh()
        assertTrue(nudge.showCard(s, FriendNudgePlace.AFTER_DAY, 0, false, false, t0))
        s = nudge.shown(s, FriendNudgePlace.AFTER_DAY, t0)
        assertFalse(nudge.showCard(s, FriendNudgePlace.AFTER_DAY, 0, false, false, t0 + day))
        assertTrue(nudge.showCard(s, FriendNudgePlace.AFTER_DAY, 0, false, false, t0 + 5 * day))
        assertFalse(nudge.showCard(s, FriendNudgePlace.AFTER_DAY, 2, false, false, t0 + 5 * day))
    }

    @Test
    fun firstNotificationIsTheEveningAfterFirstUse() {
        val s = fresh()
        val at = assertNotNull(nudge.nextNotification(s, 0, recording = false, demo = false, now = t0))
        val l = local(at)
        assertEquals("2026-12-20", l.date.toString())
        assertEquals(18, l.hour)
        assertEquals(30, l.minute)
    }

    @Test
    fun thenAtMostWeeklyAndStopsAfterAFew() {
        var s = fresh()
        var now = t0
        val times = mutableListOf<Double>()
        while (true) {
            val at = nudge.nextNotification(s, 0, false, false, now) ?: break
            times += at
            s = nudge.scheduled(s, at)
            now = at + 3600
            // The app opens after it went off: counted as sent.
            s = nudge.update(s, 0, now)
        }
        assertEquals(4, times.size)
        times.zipWithNext().forEach { (a, b) -> assertTrue(b - a >= 7 * day - 3600, "a week apart") }
        times.forEach { assertEquals(18, local(it).hour) }
    }

    @Test
    fun stopsForGoodOnceThereIsAFriend() {
        var s = fresh()
        s = nudge.update(s, 1, t0 + day)
        assertTrue(s.hadFriends)
        assertNull(nudge.nextNotification(s, 0, false, false, t0 + 2 * day), "even if the friend is removed later")
        assertNull(nudge.nextNotification(fresh(), 1, false, false, t0))
    }

    @Test
    fun quietWhileRecordingForDemoAndAfterRepeatedDismissals() {
        val s = fresh()
        assertNull(nudge.nextNotification(s, 0, recording = true, demo = false, now = t0))
        assertNull(nudge.nextNotification(s, 0, recording = false, demo = true, now = t0))
        val tired = (1..3).fold(s) { acc, i -> nudge.dismissed(acc, t0 + i) }
        assertNull(nudge.nextNotification(tired, 0, false, false, t0))
        assertFalse(nudge.showCard(tired, FriendNudgePlace.AFTER_DAY, 0, false, false, t0 + 30 * day))
    }

    @Test
    fun aDismissedCardPushesTheNotificationBack() {
        val s = nudge.dismissed(fresh(), t0 + 10 * 3600) // dismissed at 20:00 Saturday: not before Monday 20:00, so Tuesday evening
        val at = assertNotNull(nudge.nextNotification(s, 0, false, false, t0 + 10 * 3600))
        assertEquals("2026-12-22", local(at).date.toString())
        assertEquals(18, local(at).hour)
    }

    @Test
    fun backgroundJobPostsOnlyWhenDueAndStillEligible() {
        val at = nudge.nextNotification(fresh(), 0, false, false, t0)!!
        val s = nudge.scheduled(fresh(), at)
        assertFalse(nudge.dueNow(s, 0, false, false, at - 3600))
        assertTrue(nudge.dueNow(s, 0, false, false, at + 30))
        assertFalse(nudge.dueNow(s, 0, recording = true, demo = false, now = at + 30))
        assertFalse(nudge.dueNow(s, 1, false, false, at + 30))
        assertFalse(nudge.dueNow(s, 0, false, false, at + 12 * 3600), "not the next morning")
        val sent = nudge.notified(s, at)
        assertEquals(1, sent.notifications)
        assertNull(sent.pendingAt)
    }

    @Test
    fun stateRoundTripsAndToleratesGarbage() {
        val s = nudge.dismissed(fresh(), t0).copy(notifications = 2, pendingAt = t0 + day)
        assertEquals(s, FriendNudgeState.decode(s.encode()))
        assertEquals(FriendNudgeState(), FriendNudgeState.decode("{not json"))
        assertEquals(FriendNudgeState(), FriendNudgeState.decode(null))
    }

    @Test
    fun bilingualCopy() {
        assertEquals("Schiatul e mai frumos cu prietenii", nudge.cardCopy(0, Speech.RO).title)
        assertEquals("Skiing is better with friends", nudge.cardCopy(0, Speech.EN).title)
        assertTrue(nudge.cardCopy(1, Speech.EN).text.startsWith("One friend"))
        assertTrue(nudge.afterDayCopy(Speech.RO).title.startsWith("Cu cine"))
        assertTrue((0..3).map { nudge.notificationCopy(it, Speech.EN).title }.toSet().size >= 3)
    }
}
