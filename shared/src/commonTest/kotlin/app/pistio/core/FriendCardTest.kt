package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.social.CardNumber
import app.pistio.core.social.FriendCard
import app.pistio.core.social.QuickMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FriendCardTest {
    private val en = Speech(Lang.EN, null)
    private val ro = Speech(Lang.RO, null)

    @Test
    fun headerWords() {
        assertEquals("Live · 1 min ago", FriendCard.kicker(1000.0, 1080.0, false, en))
        assertEquals("Live · just now", FriendCard.kicker(1000.0, 990.0, false, en))
        assertEquals("Last seen 25 min ago", FriendCard.kicker(1000.0, 2500.0, true, en))
        assertEquals("Văzut ultima dată acum 25 min", FriendCard.kicker(1000.0, 2500.0, true, ro))
        assertEquals("RED 77", FriendCard.place("Red 77", ActivityKind.SKIING, en))
        assertEquals("skiing now", FriendCard.placeLabel("Red 77", ActivityKind.SKIING, false, en))
        assertEquals("on the lift", FriendCard.placeLabel("Fortini", ActivityKind.LIFT, false, en))
        assertEquals("last seen", FriendCard.placeLabel("Fortini", ActivityKind.LIFT, true, en))
        assertEquals("ON A LIFT", FriendCard.place(null, ActivityKind.LIFT, en))
        assertEquals("right now", FriendCard.placeLabel(null, ActivityKind.LIFT, false, en))
        assertEquals("battery", FriendCard.batteryLabel(1000.0, 1060.0, en))
        assertEquals("25 min ago", FriendCard.batteryLabel(1000.0, 2500.0, en))
    }

    @Test
    fun distances() {
        assertEquals(CardNumber("1.1", "KM"), FriendCard.distance(1100.0, en))
        assertEquals(CardNumber("1,1", "KM"), FriendCard.distance(1100.0, ro))
        assertEquals(CardNumber("1", "KM"), FriendCard.distance(960.0, en))
        assertEquals(CardNumber("350", "M"), FriendCard.distance(352.0, en))
        assertEquals(CardNumber("10", "M"), FriendCard.distance(0.0, en))
        assertEquals(CardNumber("12", "KM"), FriendCard.distance(12_300.0, en))
    }

    @Test
    fun reportAndBlock() {
        assertEquals("""{"userId":"google:1"}""", FriendCard.blockBody("google:1"))
        assertEquals("""{"id":"r1","userId":"google:1"}""", FriendCard.reportBody("google:1", "r1"))
        val typed = QuickMessage("a", "them", "me", "text", at = 1.0, text = "hi")
        assertTrue(FriendCard.canReport(listOf(typed), "me"))
        // Mine, or a one-tap one of theirs: nothing to report.
        assertFalse(FriendCard.canReport(listOf(typed.copy(fromId = "me", toId = "them"), typed.copy(code = "eta", text = null)), "me"))
        assertEquals(listOf("b"), PistioJson.decodeBlocked("""{"friends":[],"blocked":[{"id":"b","name":"Bob"}]}""")?.map { it.id })
        assertEquals(emptyList(), PistioJson.decodeBlocked("""{"blocked":[]}"""))
        // A reply that doesn't carry the list leaves it as it was.
        assertNull(PistioJson.decodeBlocked("""{"incoming":[]}"""))
    }
}
