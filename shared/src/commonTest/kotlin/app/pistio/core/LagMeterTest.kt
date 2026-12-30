package app.pistio.core

import app.pistio.core.telemetry.LagMeter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LagMeterTest {
    @Test
    fun aVisitSaysHowFastTheTapsWereAndTheMenuApart() {
        val m = LagMeter()
        for (ms in listOf(40, 50, 60)) assertNull(m.tap("tab", "ski", ms, 5))
        assertEquals(mapOf("control" to "open_slope", "screen" to "ski", "ms" to 900, "waited_ms" to 700), m.tap("openSlope", "ski", 900, 700))
        val r = m.visitEnded()!!
        assertEquals(listOf<Any?>(4, 50, 900, 900, "open_slope", 1), listOf("taps", "median_ms", "p95_ms", "worst_ms", "worst_control", "slow").map { r[it] })
        assertEquals(listOf<Any?>(3, 50, 60), listOf("menu_taps", "menu_median_ms", "menu_worst_ms").map { r[it] })
        assertEquals(0, r["freezes"])
        assertNull(m.visitEnded(), "each visit starts from nothing")
    }

    @Test
    fun aFreezeIsCountedAndALongOneTold() {
        val m = LagMeter()
        assertNull(m.freeze(100, "ski", null, null))
        assertNull(m.visitEnded())
        assertNull(m.freeze(300, "ski", null, null))
        assertEquals(mapOf("ms" to 1200, "screen" to "ski", "after" to "tab", "since_tap_ms" to 80), m.freeze(1200, "ski", "tab", 80))
        val r = m.visitEnded()!!
        assertEquals(listOf<Any?>(0, 2, 1500L, 1200), listOf("taps", "freezes", "frozen_ms", "longest_freeze_ms").map { r[it] })
    }

    @Test
    fun aPageThatComesAMomentAfterTheTapCounts() {
        fun shown(vararg frames: Double): Double {
            val a = LagMeter.Answer(1000.0)
            assertEquals(frames.lastIndex, frames.indexOfFirst { a.frame(it) }, "over at the last frame")
            return a.shown
        }
        assertEquals(1030.0, shown(1014.0, 1030.0, 1047.0, 1064.0, 1080.0, 1097.0, 1114.0), "a quick one: the second frame")
        assertEquals(1430.0, shown(1014.0, 1030.0, 1430.0), "the page took 400 ms to draw, after the icon lit up")
        assertEquals(1530.0, shown(1510.0, 1530.0), "slow at once")
    }

    @Test
    fun aBadVisitDoesNotFillTheLog() {
        val m = LagMeter()
        assertEquals(LagMeter.MOST, (1..100).count { m.tap("tab", "ski", 400, null) != null })
        assertEquals(100, m.visitEnded()!!["slow"])
        assertEquals("tab", m.tap("tab", "ski", 400, null)!!["control"], "the next visit tells again")
    }
}
