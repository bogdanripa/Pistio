package app.pistio.core

import app.pistio.core.activity.TrackQuality
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TrackQualityTest {
    @Test fun countsFixesAndFindsTheLongestSilence() {
        val q = TrackQuality()
        assertNull(q.report(5_000.0), "nothing records")
        q.start(1_000.0)
        q.fix(1_010.0, usable = true, altitude = 1_700.0)
        q.fix(1_020.0, usable = false, altitude = 900.0)   // too rough: neither ends a silence nor counts for the height
        q.fix(1_310.0, usable = true, altitude = null)
        q.fix(1_320.0, usable = true, altitude = 1_450.0)
        assertNull(q.report(1_330.0))
        assertEquals(mapOf<String, Any>("seconds" to 900, "fixes" to 4, "poor" to 1, "no_altitude" to 1, "longest_gap_s" to 580, "height_span_m" to 250),
            q.report(1_900.0))
        // Starts again: a phone that went quiet shows as one long silence.
        assertEquals(mapOf<String, Any>("seconds" to 900, "fixes" to 0, "poor" to 0, "no_altitude" to 0, "longest_gap_s" to 900, "height_span_m" to -1),
            q.report(2_800.0))
    }

    @Test fun aPauseIsntASilence() {
        val q = TrackQuality()
        q.start(0.0)
        q.fix(100.0, true, 1_500.0)
        assertEquals(100, q.report(120.0, force = true)?.get("longest_gap_s"))
        q.start(3_000.0)
        q.fix(3_005.0, true, 1_500.0)
        assertNull(q.report(3_020.0, force = true), "too short to say anything")
        assertEquals(65, q.report(3_070.0, force = true)?.get("longest_gap_s"))
    }
}
