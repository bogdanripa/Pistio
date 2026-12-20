package app.pistio.core

import app.pistio.core.account.DisplayName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DisplayNameTest {
    @Test fun cleansAndSuggests() {
        assertEquals("Ana Maria Popescu", DisplayName.clean("  ANA   maria popescu "))
        assertEquals("Jean-Luc", DisplayName.clean("jean-LUC"))
        assertEquals("Bogdan R.", DisplayName.suggest("Bogdan Ripa"))
        assertEquals("Filip", DisplayName.suggest("filip"))
        assertEquals("", DisplayName.suggest("bogdan@example.com"))
        assertEquals("", DisplayName.suggest(null))
        assertEquals(DisplayName.Problem.NOT_A_NAME, DisplayName.problem("x@y.ro"))
        assertEquals(DisplayName.Problem.TOO_SHORT, DisplayName.problem(" a "))
        assertEquals(DisplayName.Problem.NOT_A_NAME, DisplayName.problem("1234"))
        assertNull(DisplayName.problem("Ana"))
        assertEquals(30, DisplayName.clean("a".repeat(50)).length)
    }
}
