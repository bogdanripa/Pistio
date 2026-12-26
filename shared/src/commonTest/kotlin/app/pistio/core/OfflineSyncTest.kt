package app.pistio.core

import app.pistio.core.social.SocialChange
import app.pistio.core.notify.NotifyPrefs
import app.pistio.core.conditions.ReportKind
import app.pistio.core.net.ServerApi
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.net.UploadOutcome
import app.pistio.core.net.UploadQueue
import app.pistio.core.social.FriendLive
import app.pistio.core.social.HeadingTo
import app.pistio.core.social.LiveChannel
import app.pistio.core.social.LiveFix
import app.pistio.core.social.OfflineState
import app.pistio.core.social.QuickInbox
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UploadQueueTest {
    private fun queue() = UploadQueue().also { it.backoff.random = { 0.5 } }

    /** Sends everything [begin] gives, answering each with [status]; returns what was sent. */
    private fun drain(q: UploadQueue, now: Double, status: (Int) -> Int = { 200 }): List<String> {
        val sent = mutableListOf<String>()
        for ((i, u) in q.begin(now).withIndex()) {
            val s = status(i)
            if (s in 200..299) sent += u.body
            if (!q.result(u, s, now)) break
        }
        q.end(now)
        return sent
    }

    @Test fun waitsAboutAnHourThenSendsTheBatch() {
        val q = queue()
        q.add("queues", "a", 1000.0)
        q.add("queues", "b", 1500.0)
        assertFalse(q.due(1000.0 + 3599, online = true))
        assertTrue(q.due(1000.0 + 3600, online = true))
        assertEquals(listOf("a", "b"), drain(q, 4600.0))
        assertTrue(q.isEmpty())
        assertEquals(4600.0, q.lastFlushAt)
    }

    @Test fun neverWhileOffline() {
        val q = queue()
        q.add("queues", "a", 0.0, urgent = true)
        q.requestFlush()
        assertFalse(q.due(10_000.0, online = false))
        assertTrue(q.due(10_000.0, online = true))
    }

    @Test fun finishDaySendsAtOnce() {
        val q = queue()
        q.add("queues", "a", 1000.0)
        assertFalse(q.due(1010.0, online = true))
        q.requestFlush()
        assertTrue(q.due(1010.0, online = true))
        drain(q, 1010.0)
        // Cleared once everything went: the next upload waits its hour again.
        q.add("queues", "b", 1020.0)
        assertFalse(q.due(1030.0, online = true))
    }

    @Test fun urgentGoesRightAway() {
        val q = queue()
        q.add("queues", "live", 1000.0, urgent = true)
        assertTrue(q.due(1000.0, online = true))
    }

    @Test fun aFailureKeepsTheRestAndBacksOff() {
        val q = queue()
        q.add("queues", "a", 0.0); q.add("queues", "b", 1.0); q.add("queues", "c", 2.0)
        q.requestFlush()
        val sent = drain(q, 100.0) { i -> if (i == 1) 0 else 200 }  // b: no answer
        assertEquals(listOf("a"), sent)
        assertEquals(2, q.size)
        assertFalse(q.due(100.0 + 59, online = true))   // 60 s with jitter 0.5
        assertTrue(q.due(100.0 + 60, online = true))
        assertEquals(listOf("b", "c"), drain(q, 160.0))
    }

    @Test fun aRefusedUploadIsDroppedNotRetriedForever() {
        val q = queue()
        q.add("queues", "bad", 0.0); q.add("queues", "good", 1.0)
        q.requestFlush()
        assertEquals(listOf("good"), drain(q, 10.0) { i -> if (i == 0) 400 else 200 })
        assertTrue(q.isEmpty())
    }

    @Test fun signedOutKeepsEverything() {
        val q = queue()
        q.add("queues", "a", 0.0)
        q.requestFlush()
        drain(q, 10.0) { 401 }
        assertEquals(1, q.size)
        assertEquals(UploadOutcome.SIGNED_OUT, UploadQueue.outcome(401))
        assertEquals(UploadOutcome.RETRY_LATER, UploadQueue.outcome(503))
        assertEquals(UploadOutcome.DROPPED, UploadQueue.outcome(404))
    }

    @Test fun signingOutDropsTheAccountsMessagesAndKeepsTheRest() {
        val q = queue()
        q.add("messages", "to Ana", 0.0, urgent = true)
        q.add("queues", "wait", 0.0)
        q.add("group-messages", "to the crew", 0.0, urgent = true)
        q.add("chat-reads", "read", 0.0, urgent = true)
        // Signed out while the first one was on its way: the others of that batch don't follow.
        val batch = q.begin(1.0)
        q.drop(QuickInbox.KINDS)
        assertEquals(listOf("wait"), batch.filter { q.has(it) }.map { it.body })
        assertTrue(q.result(batch[0], 200, 2.0))
        q.end(2.0)
        assertEquals(1, q.size)
        assertEquals(1, UploadQueue().apply { load(q.encode()) }.count("queues"))
    }

    @Test fun tooOldIsDroppedTheServerWouldRefuseIt() {
        val q = queue()
        q.add("queues", "old", 0.0)
        q.add("queues", "new", 13 * 3600.0)
        assertEquals(listOf("new"), drain(q, 13 * 3600.0 + 1))
    }

    @Test fun survivesARestart() {
        val q = queue()
        q.add("queues", "a", 5.0)
        q.requestFlush()
        val r = UploadQueue().apply { load(q.encode()) }
        assertEquals(1, r.size)
        assertTrue(r.due(6.0, online = true))
        assertEquals(5.0, r.oldestAt)
        UploadQueue().load("garbage")  // no crash
    }

    @Test fun actionsWaitWithTheirOwnCall() {
        val q = queue()
        val here = TrackPoint(100.0, Coordinate(46.2, 10.8), 2000.0)
        for (call in listOf(ServerApi.reportCondition(ReportKind.entries[0], here), ServerApi.reportEventMessage("7"))) {
            val back = UploadQueue.call(q.add(call, 100.0))!!
            assertEquals(call.method to call.path, back.method to back.path)
            assertEquals(call.body ?: "{}", back.body)
        }
        val off = ServerApi.setNotificationPref("snow", false)
        assertEquals(off, UploadQueue.call(q.add(UploadQueue.KIND_SWITCH, off.body!!, 100.0, urgent = true)))
        assertFalse(NotifyPrefs().withWaiting(q.bodies(UploadQueue.KIND_SWITCH)).snow)
        assertTrue(NotifyPrefs(snow = false).withWaiting(listOf("""{"snow":false}""", """{"snow":true}""", "junk")).snow)
        val left = SocialChange.LeaveGroup("g")
        assertEquals(left.call(), UploadQueue.call(q.add(SocialChange.KIND, left.encode(), 100.0)))
        assertNull(UploadQueue.call(q.add(SocialChange.KIND, "{}", 100.0)))
    }

    @Test fun howIsItIsOldNewsAfterThreeHours() {
        val q = UploadQueue(maxAgeS = UploadQueue.KEEP_ACTIONS_S)
        q.add(UploadQueue.KIND_HOW_IS_IT, "fog", 0.0)
        q.add("message-reports", "report", 0.0)
        assertEquals(listOf("report"), q.begin(3 * 3600.0 + 1).map { it.body })
    }

    @Test fun oneTheServerTripsOverDoesntHoldUpTheRest() {
        val q = queue()
        q.add("a", "bad", 0.0, urgent = true)
        q.add("b", "good", 0.0, urgent = true)
        val first = q.begin(1.0)[0]
        assertFalse(q.result(first, 500, 1.0))
        q.end(1.0)
        assertEquals(listOf("good", "bad"), q.begin(100.0).map { it.body })
    }

    @Test fun oneDrainAtATime() {
        val q = queue()
        q.add("queues", "a", 0.0, urgent = true)
        q.begin(1.0)
        assertFalse(q.due(1.0, online = true))
    }
}

class LiveChannelTest {
    private val graffer = HeadingTo("Rifugio Graffer", 46.2369, 10.8344, kind = "poi", etaAt = 1400.0)
    private fun fix(at: Double, lat: Double = 46.23, activity: String = "SKIING", heading: HeadingTo? = null) =
        LiveFix(lat = lat, lon = 10.82, activity = activity, at = at, heading = heading)
    private fun channel() = LiveChannel().also { it.backoff.random = { 0.5 } }

    @Test fun offlineKeepsOnlyTheLatestAndFlushesItWhenBack() {
        val c = channel()
        for (t in 0 until 60) c.offer(fix(1000.0 + t * 60, lat = 46.23 + t * 0.001))
        assertNull(c.next(5000.0, online = false))
        val sent = c.next(5000.0, online = true)
        assertNotNull(sent)
        assertEquals(1000.0 + 59 * 60, sent.at)
        c.sent(sent, 5000.0)
        assertNull(c.pending)
        assertNull(c.next(5001.0, online = true))
    }

    @Test fun atMostEvery30sWhileMoving() {
        val c = channel()
        c.offer(fix(0.0)); c.sent(c.next(0.0, true)!!, 0.0)
        c.offer(fix(10.0, lat = 46.24))
        assertNull(c.next(10.0, true))
        assertNotNull(c.next(30.0, true))
    }

    @Test fun standingStillIsEvery5Minutes() {
        val c = channel()
        c.offer(fix(0.0, activity = "STOPPED")); c.sent(c.next(0.0, true)!!, 0.0)
        c.offer(fix(60.0, activity = "STOPPED"))
        assertNull(c.next(60.0, true))
        assertNull(c.next(299.0, true))
        assertNotNull(c.next(300.0, true))
    }

    @Test fun aNewDestinationGoesSoonEvenWhenStill() {
        val c = channel()
        c.offer(fix(0.0, activity = "STOPPED")); c.sent(c.next(0.0, true)!!, 0.0)
        c.offer(fix(31.0, activity = "STOPPED", heading = graffer))
        assertNotNull(c.next(31.0, true))
    }

    @Test fun aFailedSendIsRetriedWithBackoffUnlessANewerFixCame() {
        val c = channel()
        val f = fix(0.0)
        c.offer(f)
        val out = c.next(0.0, true)!!
        assertTrue(c.failed(out, 0, 0.0))
        assertEquals(f, c.pending)
        assertNull(c.next(14.0, true))
        assertNotNull(c.next(15.0, true))
    }

    @Test fun anOlderFixNeverReplacesANewerOne() {
        val c = channel()
        c.offer(fix(100.0))
        c.offer(fix(50.0))
        assertEquals(100.0, c.pending?.at)
    }

    @Test fun tooOldIsNotSent() {
        val c = channel()
        c.offer(fix(0.0))
        assertNull(c.next(13 * 3600.0, true))
        assertNull(c.pending)
    }

    @Test fun bodyCarriesFixTimeAndHeading() {
        val b = LiveChannel.body(fix(1234.5, heading = graffer))
        assertTrue("\"at\":1234.5" in b, b)
        assertTrue("\"heading\":{\"name\":\"Rifugio Graffer\"" in b, b)
        assertTrue("\"etaAt\":1400.0" in b, b)
        assertTrue("\"heading\":null" in LiveChannel.body(fix(1.0)))
    }

    @Test fun headingFromTheServer() {
        val h = HeadingTo.decode("""{"name":"Rifugio Graffer","lat":46.2369,"lon":10.8344,"etaAt":1400,"extra":1}""")
        assertEquals("Rifugio Graffer", h?.name)
        assertEquals(1400.0, h?.etaAt)
        assertNull(HeadingTo.decode(null))
        assertNull(HeadingTo.decode("null"))
        assertNull(HeadingTo.decode("""{"name":"","lat":1,"lon":1}"""))
    }

    @Test fun words() {
        val en = Speech.of(Lang.EN)
        val ro = Speech.of(Lang.RO)
        assertEquals("Heading to Rifugio Graffer · ETA ~6 min", FriendLive.headingLine(graffer, 1400.0 - 360, en))
        assertEquals("Merge spre Rifugio Graffer · ajunge în ~6 min", FriendLive.headingLine(graffer, 1400.0 - 360, ro))
        assertEquals("Heading to Rifugio Graffer · arriving now", FriendLive.headingLine(graffer, 1420.0, en))
        assertEquals("Heading to Rifugio Graffer · was due 10 min ago", FriendLive.headingLine(graffer, 2000.0, en))
        assertEquals("3 min ago", FriendLive.ago(200.0, en))
        assertEquals("just now", FriendLive.ago(20.0, en))
        assertEquals("2 h ago", FriendLive.ago(7300.0, en))
        assertTrue(FriendLive.headingCurrent(graffer, 1000.0, 1400.0 + 3599))
        assertFalse(FriendLive.headingCurrent(graffer, 1000.0, 1400.0 + 3601))
        assertEquals("Available offline", OfflineState.of(online = true, areaSaved = true).label(en))
        assertEquals("Offline · map on phone · 2 to sync", OfflineState.of(online = false, areaSaved = true).label(en, 2))
    }
}

class BatteryGaugeTest {
    private val sp = Speech.of(Lang.EN)

    @Test fun colourByLevel() {
        val now = 10_000.0
        assertEquals(app.pistio.core.social.BatteryGauge.Tone.GOOD, app.pistio.core.social.BatteryGauge.tone(51, now, now))
        assertEquals(app.pistio.core.social.BatteryGauge.Tone.LOW, app.pistio.core.social.BatteryGauge.tone(50, now, now))
        assertEquals(app.pistio.core.social.BatteryGauge.Tone.LOW, app.pistio.core.social.BatteryGauge.tone(20, now, now))
        assertEquals(app.pistio.core.social.BatteryGauge.Tone.CRITICAL, app.pistio.core.social.BatteryGauge.tone(19, now, now))
    }

    @Test fun oldReadingIsGreyWithItsAge() {
        val now = 10_000.0
        assertEquals(app.pistio.core.social.BatteryGauge.Tone.STALE, app.pistio.core.social.BatteryGauge.tone(90, now - 1500, now))
        assertEquals("64% · 25 min ago", app.pistio.core.social.BatteryGauge.label(64, now - 1500, now, sp))
        assertEquals("64%", app.pistio.core.social.BatteryGauge.label(64, now - 60, now, sp))
        assertEquals(1.0, app.pistio.core.social.BatteryGauge.level(140))
    }

    @Test fun chargingGoesUpWithTheFix() {
        val body = LiveChannel.body(LiveFix(46.2, 10.8, activity = "LIFT", battery = 33, at = 1.0, charging = true))
        assertTrue(body.contains("\"charging\":true"), body)
        assertTrue(!LiveChannel.body(LiveFix(46.2, 10.8, activity = "LIFT", at = 1.0)).contains("charging"))
    }
}
