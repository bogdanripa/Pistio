package app.pistio.core

import app.pistio.core.account.PendingSignOut
import app.pistio.core.account.SignOut
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SignOutTest {
    @Test
    fun aSignOutWaitsUntilTheServerHasIt() {
        var p = SignOut.add(SignOut.decode(null), "t1", "push1")
        p = SignOut.add(p, "t2", null)
        p = SignOut.decode(SignOut.encode(p))
        assertEquals(listOf(PendingSignOut("t1", "push1"), PendingSignOut("t2")), p)
        assertEquals(listOf(PendingSignOut("t2")), SignOut.remove(p, "t1"))
        assertEquals(2, SignOut.add(p, "t1", "push1").size)
        for (s in listOf(200, 401)) assertTrue(SignOut.done(s), "$s")
        for (s in listOf(0, -1, 302, 404, 429, 500, 503)) assertFalse(SignOut.done(s), "$s")
        assertEquals(emptyList(), SignOut.decode("not json"))
        assertEquals("t12", (1..12).fold(emptyList<PendingSignOut>()) { l, i -> SignOut.add(l, "t$i", null) }.also { assertEquals(10, it.size) }.last().token)
    }

    @Test
    fun signingInAgainKeepsThisPhonesNotifications() =
        assertEquals(listOf(PendingSignOut("t1")), SignOut.keepPush(SignOut.add(emptyList(), "t1", "push1")))

    @Test
    fun onlyTheSameAccountKeepsTheNameOnThePhone() {
        assertTrue(SignOut.keepsName("ana", "ana"))
        assertFalse(SignOut.keepsName("ana", "mihai"))
        assertFalse(SignOut.keepsName(null, "mihai"))
        assertTrue(SignOut.keepsName(null, "dev-1234"))
    }

    @Test
    fun aFailedSignOutEverywhereNeverSoundsDone() {
        for (s in listOf(0, 401, 500, -1)) {
            assertTrue("signed out" in SignOut.failedMessage(s, Speech(Lang.EN, null)), "$s")
            assertTrue("ieșit din cont" in SignOut.failedMessage(s, Speech(Lang.RO, null)), "$s")
        }
    }
}
