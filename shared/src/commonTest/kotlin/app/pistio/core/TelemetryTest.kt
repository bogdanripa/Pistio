package app.pistio.core

import app.pistio.core.activity.LiftQueue
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.telemetry.LogBuffer
import app.pistio.core.telemetry.Telemetry
import app.pistio.core.telemetry.withLiveWaits
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
