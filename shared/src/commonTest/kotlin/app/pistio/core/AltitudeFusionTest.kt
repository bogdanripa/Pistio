package app.pistio.core

import app.pistio.core.activity.AltitudeFusion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AltitudeFusionTest {
    @Test fun gpsAloneUntilTheBarometerSpeaks() {
        val f = AltitudeFusion()
        assertNull(f.altitude)
        f.gps(1840.0, 10.0)
        assertEquals(1840.0, f.altitude)
    }

    @Test fun barometerGivesTheShapeGpsTheLevel() {
        val f = AltitudeFusion()
        f.barometer(1700.0)            // the weather has the barometer 140 m low
        f.gps(1840.0, 8.0)
        assertEquals(1840.0, f.altitude!!, 0.01)
        f.barometer(1690.0)            // 10 m down, before GPS notices
        assertEquals(1830.0, f.altitude!!, 0.01)
    }

    @Test fun oneNoisyGpsFixBarelyMovesIt() {
        val f = AltitudeFusion()
        f.barometer(1700.0); f.gps(1840.0, 8.0)
        f.gps(1900.0, 20.0)            // a 60 m jump in GPS alone
        assertTrue(f.altitude!! < 1845.0, "${f.altitude}")
        f.gps(2100.0, 80.0)            // a poor fix doesn't count
        assertTrue(f.altitude!! < 1845.0)
    }

    @Test fun standardAtmosphere() {
        assertEquals(0.0, AltitudeFusion.pressureAltitude(1013.25), 0.01)
        assertEquals(1000.0, AltitudeFusion.pressureAltitude(898.75), 5.0)
    }
}
