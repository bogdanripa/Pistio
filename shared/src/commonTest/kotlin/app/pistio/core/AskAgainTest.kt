package app.pistio.core

import app.pistio.core.social.AskAgain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AskAgainTest {
    @Test
    fun keepsLookingForHalfAMinute() {
        val a = AskAgain(AskAgain.SEARCH_S)
        assertEquals(0.0, a.pauseS(8.2, 200))
        assertEquals(0.0, a.pauseS(24.9, 200))
        assertNull(a.pauseS(33.0, 200))
        assertTrue(a.answered)
    }

    @Test
    fun oneLostRequestIsAskedAgainNoConnectionStops() {
        val a = AskAgain(AskAgain.SEARCH_S)
        assertEquals(1.0, a.pauseS(0.1, 0))
        assertEquals(0.0, a.pauseS(9.0, 200))
        val offline = AskAgain(AskAgain.SEARCH_S)
        repeat(AskAgain.TRIES - 1) { assertEquals(1.0, offline.pauseS(it.toDouble(), 0)) }
        assertNull(offline.pauseS(3.0, 0))
        assertFalse(offline.answered)
    }

    @Test
    fun aRefusalStopsAtOnce() {
        assertNull(AskAgain(AskAgain.CONFIRM_S).pauseS(0.2, 409))
        assertNull(AskAgain(AskAgain.SEARCH_S).pauseS(0.2, 401))
        assertEquals(1.0, AskAgain(AskAgain.SEARCH_S).pauseS(0.2, 502))
    }
}
