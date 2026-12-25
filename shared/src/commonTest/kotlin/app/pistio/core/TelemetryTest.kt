package app.pistio.core

import app.pistio.core.activity.LiftQueue
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.telemetry.FirstSteps
import app.pistio.core.telemetry.LogBuffer
import app.pistio.core.telemetry.Telemetry
import app.pistio.core.telemetry.UsageTrail
import app.pistio.core.telemetry.withLiveWaits
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TelemetryTest {
    @Test
    fun logsKeepNoPreciseFixesEmailsOrTokens() {
        val e = Telemetry.event(1.0, "info", "routing", "route", "madonna",
            mapOf("from" to Coordinate(46.234567, 10.826789), "note" to "mail me at someone@example.com", "auth" to "Bearer abcdefghijklmnopqrstuvwxyz"))
        assertEquals("\"46.235,10.827\"", e.data["from"].toString())
        assertFalse(e.data["note"].toString().contains("@example.com"))
        assertFalse(e.data["auth"].toString().contains("abcdefghijklmnop"))
    }

    @Test
    fun theBufferKeepsEventsUntilTheServerHasThemAndSurvivesARestart() {
        val b = LogBuffer(max = 3)
        repeat(5) { b.add(Telemetry.event(it.toDouble(), "info", "app", "e$it", null, emptyMap())) }
        assertEquals(listOf("e2", "e3", "e4"), b.batch().map { it.event })
        b.sent(b.batch().take(2))
        val again = LogBuffer(max = 3).also { it.load(b.encode()) }
        assertEquals(listOf("e4"), again.batch().map { it.event })
        assertTrue(Telemetry.logsBody(again.batch(), "d", "ios", "1.0.1", "6").contains("\"events\":[{"))
    }

    @Test
    fun writtenTheQuickWayItReadsTheSame() {
        val events = listOf(
            Telemetry.event(1766671385.123, "info", "ui", "tap", "ska-1", mapOf("open" to true, "n" to 3, "km" to 2.5, "none" to null,
                "text" to "a \"quoted\"\n\\ line, é", "list" to listOf(1, "two"))),
            Telemetry.event(2.0, "warn", "app", "bare", null, emptyMap()),
        )
        val serializer = kotlinx.serialization.builtins.ListSerializer(app.pistio.core.telemetry.LogEvent.serializer())
        assertEquals(events, kotlinx.serialization.json.Json.decodeFromString(serializer, LogBuffer.encode(events)))
        assertEquals(kotlinx.serialization.json.Json.encodeToString(serializer, events), LogBuffer.encode(events))
        assertTrue(Telemetry.logsBody(events, "d", "ios", "1", "7").endsWith("\"events\":" + LogBuffer.encode(events) + "}"))
    }

    @Test
    fun whatAnEarlierRunLeftGoesBeforeWhatWasLoggedMeanwhile() {
        fun e(name: String) = Telemetry.event(0.0, "info", "app", name, null, emptyMap())
        val b = LogBuffer(max = 4)
        b.add(e("new1")); b.add(e("new2"))
        b.load(LogBuffer.encode(listOf(e("old1"), e("old2"), e("old3"))))
        assertEquals(listOf("old2", "old3", "new1", "new2"), b.batch().map { it.event })
    }

    @Test
    fun aBatchIsSentOnceAndOnlyItsEventsGo() {
        val b = LogBuffer(max = 3)
        repeat(3) { b.add(Telemetry.event(it.toDouble(), "info", "app", "e$it", null, emptyMap())) }
        val out = b.claim(2)
        assertEquals(listOf("e0", "e1"), out.map { it.event })
        // Never two batches out at once.
        assertEquals(emptyList(), b.claim(2))
        // The buffer overflows while the batch is out: e0 is dropped, e3 and e4 arrive.
        b.add(Telemetry.event(3.0, "info", "app", "e3", null, emptyMap()))
        b.add(Telemetry.event(4.0, "info", "app", "e4", null, emptyMap()))
        b.sent(out)
        // Only the sent events go (not the first two of what's there now).
        assertEquals(listOf("e2", "e3", "e4"), b.batch().map { it.event })
        val next = b.claim(10)
        b.failed(next)
        assertEquals(next.map { it.id }, b.claim(10).map { it.id })
        // Every event has its own id, sent to the server and kept across a restart.
        assertEquals(3, next.mapNotNull { it.id }.toSet().size)
        assertTrue(Telemetry.logsBody(next, "d", "ios", "1", "7").contains("\"id\":\"${next[0].id}\""))
        val again = LogBuffer().also { it.load(b.encode()) }
        assertEquals(next.map { it.id }, again.batch().map { it.id })
        // Written from a copy, while more arrives.
        val copy = b.snapshot()
        b.add(Telemetry.event(5.0, "info", "app", "e5", null, emptyMap()))
        assertEquals(next.map { it.id }, LogBuffer().also { it.load(LogBuffer.encode(copy)) }.batch().map { it.id })
    }

    @Test
    fun aVisitSaysWhichScreensAndControlsWereUsedAndWhereItEnded() {
        val t = UsageTrail()
        assertNull(t.sessionEnded(1.0))
        t.sessionStarted(100.0)
        assertEquals(mapOf<String, Any>("name" to "sign_in", "from" to ""), t.opened("sign_in", 100.0))
        assertEquals(mapOf<String, Any>("control" to "sign_in_google", "screen" to "sign_in"), t.tap("signInGoogle"))
        assertEquals(20, t.closed("sign_in", 120.0)?.get("duration_s"))
        // The first screen is gone before the next one opens: that's still where it came from.
        assertEquals("sign_in", t.opened("tab_ski", 121.0)["from"])
        // A sheet over it, and back.
        assertEquals("tab_ski", t.opened("settings", 130.0)["from"])
        assertEquals("settings", t.screen)
        t.closed("settings", 140.0)
        assertEquals("tab_ski", t.tap("start")["screen"])
        assertNull(t.closed("settings", 141.0))
        assertEquals(mapOf<String, Any>("duration_s" to 60, "screens" to 3, "taps" to 2, "last" to "tab_ski"), t.sessionEnded(160.0))
        assertNull(t.sessionEnded(161.0))
    }

    @Test
    fun theFirstStepsComeFromTheEventsThatAreLoggedAnyway() {
        assertEquals("opened", FirstSteps.of("app", "start", emptyMap()))
        assertEquals("signed_in", FirstSteps.of("auth", "google_ok", emptyMap()))
        assertNull(FirstSteps.of("auth", "google_failed", emptyMap()))
        // Swift's yes and no arrive as numbers or as booleans.
        assertEquals("location_allowed", FirstSteps.of("permission", "location_result", mapOf("granted" to 1)))
        assertEquals("location_refused", FirstSteps.of("permission", "location_result", mapOf("granted" to false)))
        assertNull(FirstSteps.of("auth", "server_session", mapOf("ok" to false)))
        assertEquals("at_ski_area", FirstSteps.of("area", "arrived", mapOf("area" to "madonna")))
        assertEquals("friend_invited", FirstSteps.of("share_sheet", "invite", emptyMap()))
        assertNull(FirstSteps.of("share_sheet", "badge", emptyMap()))
        assertEquals("friend_invited", FirstSteps.of("share_sheet", "opened", mapOf("what" to "invite")))
        assertNull(FirstSteps.of("share_sheet", "opened", mapOf("what" to "event")))
        assertNull(FirstSteps.of("ui", "tap", mapOf("control" to "start")))
        // The step itself is not a step.
        assertNull(FirstSteps.of(FirstSteps.CATEGORY, "step", mapOf("step" to "opened")))
    }

    @Test
    fun liveWaitsReplaceGuessesAndAreMarkedLive() {
        val body = """{"area":"m","lifts":[{"liftId":"w1","wait":300,"samples":2},{"liftId":"w2","wait":60,"samples":1,"lowConfidence":true}]}"""
        val waits = Telemetry.parseLiveWaits(body)
        assertEquals(mapOf("w1" to 300.0, "w2" to 60.0), waits)
        val c = RoutingConditions(0.0, queueDelay = mapOf("w1" to 600.0)).withLiveWaits(waits)
        assertEquals(600.0, c.queueDelay["w1"])
        assertEquals(setOf("w1", "w2"), c.liveQueues)
        assertEquals(emptyMap(), Telemetry.parseLiveWaits("<html>404</html>"))
        val q = LiftQueue("w1", "Spinale", 100.0, 340.0, 800.0, Coordinate(46.0, 10.0))
        assertEquals("""{"area":"m","samples":[{"liftId":"w1","wait":240.0,"measuredAt":340.0,"ride":460.0,"slot":0,"dayType":"wd"}]}""",
            Telemetry.queuesBody("m", listOf(q), emptyMap(), TimeZone.UTC))
    }
}
