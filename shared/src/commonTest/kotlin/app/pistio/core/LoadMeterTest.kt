package app.pistio.core

import app.pistio.core.telemetry.LoadMeter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LoadMeterTest {
    @Test
    fun theProcessorIsMeasuredSinceTheLastSample() {
        val m = LoadMeter(iphone = true)
        assertNull(m.sample(140, 3.0, 1000.0, true)["cpu_percent"], "nothing to compare with yet")
        val pocket = m.sample(120, 12.0, 1900.0, false)
        assertEquals(1.0, pocket["cpu_percent"])
        assertEquals(900, pocket["cpu_span_s"])
        assertNull(pocket["too_high"])
        assertEquals("cpu", m.sample(120, 312.0, 2800.0, false)["too_high"], "a third of a core in the pocket")
        assertNull(m.sample(120, 342.0, 2890.0, true)["too_high"], "the same on screen is fine")
    }

    @Test
    fun theJumpThatEndedRecordingsIsFlagged() {
        val m = LoadMeter(iphone = true)
        assertEquals("memory", m.sample(3405, 3.0, 1000.0, false)["too_high"])
        assertNull(LoadMeter(iphone = false).sample(400, 3.0, 1000.0, false)["too_high"])
    }
}
