package app.pistio.core

import app.pistio.core.social.ShakeCounter
import kotlin.test.Test
import kotlin.test.assertEquals

class ShakeCounterTest {
    /** Swings of [peak] g, five a second, read 50 times a second. The times at which a shake was felt. */
    private fun ShakeCounter.swing(peak: Double, from: Double, seconds: Double): List<Double> =
        (0 until (seconds * 50).toInt()).mapNotNull { i ->
            val at = from + i / 50.0
            at.takeIf { feed(if (i % 10 < 5) peak else 1.0, at) }
        }

    @Test
    fun aShakeCountsOnceAndAgainAfterAPause() {
        val c = ShakeCounter()
        assertEquals(1, c.swing(3.0, from = 100.0, seconds = 2.0).size)
        assertEquals(1, c.swing(3.0, from = 110.0, seconds = 2.0).size)
        assertEquals(2, c.shakeCount)
    }

    @Test
    fun aGentleShakeDoesNotCountButIsRemembered() {
        val c = ShakeCounter()
        assertEquals(0, c.swing(1.7, from = 0.0, seconds = 3.0).size)
        assertEquals(0, c.joltCount)
        assertEquals(1.7, c.strongest)
    }

    @Test
    fun aCarefulShakeInGlovesCounts() = assertEquals(1, ShakeCounter().swing(2.0, from = 0.0, seconds = 2.0).size)

    @Test
    fun oneBumpIsNoShake() {
        val c = ShakeCounter()
        assertEquals(0, c.swing(5.0, from = 0.0, seconds = 0.2).size)
        assertEquals(1, c.joltCount)
    }
}
