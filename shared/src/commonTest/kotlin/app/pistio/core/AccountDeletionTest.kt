package app.pistio.core

import app.pistio.core.account.AccountDeletion
import app.pistio.core.account.AccountDeletion.Outcome
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AccountDeletionTest {
    @Test
    fun onlyTheServersYesConfirms() {
        assertEquals(Outcome.CONFIRMED, AccountDeletion.result(200, ok = true))
        // A Wi-Fi login page answers 200 with something else.
        assertEquals(Outcome.SERVER_ERROR, AccountDeletion.result(200, ok = false))
        assertEquals(Outcome.SERVER_ERROR, AccountDeletion.result(302, ok = true))
        assertEquals(Outcome.NO_ANSWER, AccountDeletion.result(0, ok = false))
        assertEquals(Outcome.SERVER_ERROR, AccountDeletion.result(-1, ok = false))
        assertEquals(Outcome.SIGNED_OUT, AccountDeletion.result(401, ok = false))
        for (s in listOf(400, 404, 429, 500, 502, 503)) assertEquals(Outcome.SERVER_ERROR, AccountDeletion.result(s, ok = false))
    }

    @Test
    fun everyFailureSaysNothingWasErased() {
        for (r in Outcome.entries - Outcome.CONFIRMED) {
            assertTrue("Nothing on this phone was erased" in AccountDeletion.message(r, Speech(Lang.EN, null)), "$r")
            assertTrue("Nu s-a șters nimic de pe telefon" in AccountDeletion.message(r, Speech(Lang.RO, null)), "$r")
        }
        assertEquals(listOf(Outcome.NO_ANSWER, Outcome.SERVER_ERROR), Outcome.entries.filter { AccountDeletion.canRetry(it) })
    }
}
