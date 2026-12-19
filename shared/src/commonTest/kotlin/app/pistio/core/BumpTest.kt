package app.pistio.core

import app.pistio.core.social.Bump
import app.pistio.core.social.BumpDecision
import app.pistio.core.social.BumpHandshake
import app.pistio.core.social.BumpMessage
import app.pistio.core.social.BumpProximity
import app.pistio.core.social.BumpStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BumpTest {
    @Test
    fun messagesRoundTripAndRejectJunk() {
        val h = Bump.hello("g:1", "Anca", null, addFriend = true)
        assertEquals(h, Bump.decode(Bump.encode(h)))
        assertEquals(Bump.caps(true, "dG9r"), Bump.decode(Bump.encode(Bump.caps(true, "dG9r"))))
        assertNull(Bump.decode("not json"))
        assertNull(Bump.decode("""{"type":"steal"}"""))
        assertNull(Bump.decode("""{"type":"hello","v":2}"""))
        // A jolt carries no identity at all.
        assertFalse(Bump.encode(Bump.jolt()).contains("id"))
    }

    @Test
    fun uwbBumpNeedsAnApproachThenATouchAndCoolsDown() {
        val p = BumpProximity()
        // Lying side by side at 8 cm from the start: never a bump.
        assertFalse(p.feed(0.08, 0.0))
        assertFalse(p.feed(0.08, 1.0))
        val q = BumpProximity()
        assertFalse(q.feed(0.9, 10.0))
        assertFalse(q.feed(0.4, 10.5))
        assertFalse(q.feed(0.2, 11.0))
        assertTrue(q.feed(0.07, 11.3))
        // The next readings of the same touch don't bump again.
        assertFalse(q.feed(0.06, 11.5))
        assertTrue(q.agrees(12.0))
        // Long after, apart and back together: a new bump.
        assertFalse(q.feed(0.8, 40.0))
        assertTrue(q.feed(0.05, 41.0))
        // The approach must be recent.
        val r = BumpProximity()
        r.feed(1.0, 0.0)
        assertFalse(r.feed(0.05, 10.0))
        assertFalse(r.agrees(20.0))
    }

    @Test
    fun fallbackJoltsAndUwbChoice() {
        assertTrue(Bump.usesUwb(true, true))
        assertFalse(Bump.usesUwb(true, false))
        assertFalse(Bump.usesUwb(false, true))
        assertFalse(Bump.usesUwb(true, null))
        assertTrue(Bump.joltsMatch(100.0, 101.2))
        assertFalse(Bump.joltsMatch(100.0, 102.0))
        assertFalse(Bump.joltsMatch(null, 100.0))
        assertTrue(Bump.joltAllowed(true))
        assertFalse(Bump.joltAllowed(false))
    }

    @Test
    fun alreadyFriendsSelfAndDemoAreIgnored() {
        val hs = BumpHandshake("g:me", meOnAddFriend = false, friendIds = setOf("g:anca"))
        assertEquals(BumpDecision.IGNORE_EXISTING, hs.hello(Bump.hello("g:anca", "Anca", null, false)))
        assertNull(hs.peer)
        assertEquals(BumpDecision.IGNORE_SELF, hs.hello(Bump.hello("g:me", "Me", null, false)))
        assertEquals(BumpDecision.IGNORE_DEMO, hs.hello(Bump.hello("review:play", "Reviewer", null, false)))
        assertEquals(BumpDecision.IGNORE_DEMO, BumpHandshake("review:x", false, emptySet()).hello(Bump.hello("g:a", "A", null, false)))
        assertEquals(BumpDecision.IGNORE_BAD, hs.hello(BumpMessage(BumpMessage.TYPE_HELLO)))
    }

    @Test
    fun autoOnlyWhenBothOnAddFriend() {
        assertEquals(BumpDecision.AUTO_ACCEPT, BumpHandshake("a", true, emptySet()).hello(Bump.hello("b", "B", null, true)))
        assertEquals(BumpDecision.ASK, BumpHandshake("a", true, emptySet()).hello(Bump.hello("b", "B", null, false)))
        assertEquals(BumpDecision.ASK, BumpHandshake("a", false, emptySet()).hello(Bump.hello("b", "B", null, true)))
    }

    /** Plays both phones against each other, delivering each message as it's sent. */
    @Test
    fun exactlyOnePhoneAcceptsTheOthersInvite() {
        val a = BumpHandshake("g:anca", false, emptySet())
        val b = BumpHandshake("g:bogdan", false, emptySet())
        a.hello(Bump.hello("g:bogdan", "Bogdan", null, false))
        b.hello(Bump.hello("g:anca", "Anca", null, false))
        assertNotEquals(a.registersInvite, b.registersInvite)
        assertTrue(b.registersInvite) // "g:bogdan" > "g:anca"

        // Anca taps first: no invite from her, she waits.
        assertEquals(BumpStep.WAIT, a.confirm())
        assertEquals(BumpStep.WAIT, b.receive(Bump.yes(null)))
        // Bogdan taps: registers an invite, says yes with it; he waits for Anca's "done".
        assertEquals(BumpStep.AWAIT_DONE, b.confirm())
        assertEquals(BumpStep.ACCEPT, a.receive(Bump.yes("inv-1")))
        assertEquals("inv-1", a.inviteToAccept)
        assertNull(b.inviteToAccept)
        assertEquals(BumpStep.FRIENDS, a.accepted())
        assertEquals(BumpStep.FRIENDS, b.receive(Bump.done()))
    }

    @Test
    fun theOtherOrderAndADecline() {
        val a = BumpHandshake("g:anca", true, emptySet())
        a.hello(Bump.hello("g:bogdan", "Bogdan", null, true))
        // Bogdan's yes (with invite) arrives before Anca auto-confirms.
        assertEquals(BumpStep.WAIT, a.receive(Bump.yes("inv-2")))
        assertEquals(BumpStep.ACCEPT, a.confirm())

        val c = BumpHandshake("g:anca", false, emptySet())
        c.hello(Bump.hello("g:bogdan", "Bogdan", null, false))
        c.confirm()
        assertEquals(BumpStep.DECLINED, c.receive(Bump.no()))
        val d = BumpHandshake("g:anca", false, emptySet())
        d.hello(Bump.hello("g:bogdan", "Bogdan", null, false))
        assertEquals(BumpStep.DECLINED, d.decline())
    }

    @Test
    fun invitesAreShortLived() {
        assertEquals(1300.0, Bump.inviteExpiry(1000.0))
        assertNotEquals(Bump.newInviteId(), Bump.newInviteId())
    }
}
