package app.pistio.core

import app.pistio.core.net.Backoff
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackoffTest {
    private fun backoff(jitter: Double = 0.5) = Backoff(baseS = 15.0, maxS = 600.0).also { b -> b.random = { jitter } }

    @Test fun readyUntilSomethingFails() {
        val b = backoff()
        assertTrue(b.ready(0.0))
        assertEquals(0, b.succeeded())
        assertTrue(b.ready(0.0))
    }

    @Test fun doublesEachTimeUpToTheCap() {
        val b = backoff()   // jitter 0.5 -> exactly the step
        val waits = (1..8).map { b.failed(1000.0); b.nextAt - 1000.0 }
        assertEquals(listOf(15.0, 30.0, 60.0, 120.0, 240.0, 480.0, 600.0, 600.0), waits)
        assertFalse(b.ready(1000.0 + 599.0))
        assertTrue(b.ready(1000.0 + 600.0))
    }

    @Test fun jitterSpreadsPhonesButNeverPastTheCap() {
        assertEquals(7.5, backoff(0.0).apply { failed(0.0) }.nextAt)
        assertEquals(22.5 - 0.0, backoff(1.0 - 1e-12).apply { failed(0.0) }.nextAt, 1e-6)
        val capped = backoff(0.99).apply { repeat(10) { failed(0.0) } }
        assertEquals(600.0, capped.nextAt)
    }

    @Test fun logsOncePerStreakAndSaysWhenItEnds() {
        val b = backoff()
        val logged = (1..20).count { b.failed(it.toDouble()) }
        assertEquals(1, logged)
        assertEquals(20, b.succeeded())
        assertTrue(b.ready(21.0))
        assertTrue(b.failed(22.0), "a new streak logs again")
    }

    @Test fun whatIsWorthRetrying() {
        listOf(0, 408, 429, 500, 502, 503, 504).forEach { assertTrue(Backoff.isTransient(it), "$it") }
        listOf(400, 401, 403, 404, 410).forEach { assertFalse(Backoff.isTransient(it), "$it") }
        assertTrue(Backoff.isSignedOut(401))
        assertFalse(Backoff.isSignedOut(403))
    }
}
