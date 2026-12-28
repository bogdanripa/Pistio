package app.pistio.core

import app.pistio.core.activity.BackupGps
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackupGpsTest {
    @Test
    fun theGpsItselfCountsOnlyWhileTheLocationServiceIsQuiet() {
        val b = BackupGps()
        assertTrue(b.use(0.0), "nothing from the service yet")
        b.main(1.0)
        assertFalse(b.use(1.5))
        assertFalse(b.use(6.0))
        assertTrue(b.use(6.5), "quiet for more than 5 s")
        assertTrue(b.use(7.5))
        b.main(8.0)
        assertFalse(b.use(8.5), "it's back")
        assertEquals(3, b.takeCount())
        assertEquals(0, b.takeCount())
    }

    @Test
    fun aClockSetBackDoesNotSilenceIt() {
        val b = BackupGps()
        b.main(1_000.0)
        assertTrue(b.use(10.0))
    }
}
