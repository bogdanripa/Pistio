package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.social.Bond
import app.pistio.core.social.CardNumber
import app.pistio.core.social.Friend
import app.pistio.core.social.FriendRequest
import app.pistio.core.social.FriendRequests
import app.pistio.core.social.RequestPerson
import app.pistio.core.social.SkiGroup
import app.pistio.core.social.SocialGraph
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
        assertEquals("Live · 1 min ago", FriendCard.kicker(1000.0, null, 1080.0, false, en))
        assertEquals("Live · just now", FriendCard.kicker(1000.0, null, 990.0, false, en))
        assertEquals("Last seen 25 min ago", FriendCard.kicker(1000.0, null, 2500.0, true, en))
        assertEquals("Ultima dată acum 25 min", FriendCard.kicker(1000.0, null, 2500.0, true, ro))
        // On a break: the phone is in touch, its position is old. The old place never reads as now.
        assertEquals("Last seen 1 min ago", FriendCard.kicker(1000.0, 4600.0, 4670.0, true, en))
        assertEquals("Ultima dată acum 1 min", FriendCard.kicker(1000.0, 4600.0, 4670.0, true, ro))
        assertEquals("1 h ago", FriendCard.placeLabel("Red 77", ActivityKind.STOPPED, 1000.0, 4600.0, 4670.0, true, en))
        assertEquals("Last seen 1 h ago", FriendCard.kicker(1000.0, 4600.0, 8300.0, true, en), "then its signal went")
        assertEquals("last seen", FriendCard.placeLabel("Red 77", ActivityKind.STOPPED, 1000.0, 1030.0, 2500.0, true, en), "in touch right after the fix")
        assertEquals("Live · 1 min ago", FriendCard.kicker(1000.0, 1075.0, 1080.0, false, en))
        assertEquals("RED 77", FriendCard.place("Red 77", ActivityKind.SKIING, en))
        assertEquals("skiing now", FriendCard.placeLabel("Red 77", ActivityKind.SKIING, 1000.0, null, 1010.0, false, en))
        assertEquals("on the lift", FriendCard.placeLabel("Fortini", ActivityKind.LIFT, 1000.0, null, 1010.0, false, en))
        assertEquals("last seen", FriendCard.placeLabel("Fortini", ActivityKind.LIFT, 1000.0, null, 2500.0, true, en))
        assertEquals("ON A LIFT", FriendCard.place(null, ActivityKind.LIFT, en))
        assertEquals("right now", FriendCard.placeLabel(null, ActivityKind.LIFT, 1000.0, null, 1010.0, false, en))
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
    fun addFriendFromTheCard() {
        val matei = RequestPerson("m", "Matei Dobre")
        val graph = SocialGraph()
        assertEquals(Bond.NOT_YET, FriendCard.bond("m", graph, FriendRequests()))
        assertEquals(Bond.ASKED, FriendCard.bond("m", graph, FriendRequests(outgoing = listOf(FriendRequest("r", to = matei)))))
        val asked = FriendRequests(incoming = listOf(FriendRequest("r", from = matei)))
        assertEquals(Bond.THEY_ASKED, FriendCard.bond("m", graph, asked))
        assertEquals(Bond.NOT_YET, FriendCard.bond("other", graph, asked))
        assertEquals(Bond.FRIENDS, FriendCard.bond("m", SocialGraph(friends = listOf(Friend("m", "Matei Dobre", 1.0))), asked))
    }

    @Test
    fun someoneFromAGroupIsntSaidToBeHiding() {
        val g = SkiGroup("g", "Dolomites crew", "me", listOf("me", "a", "m"), 1.0)
        val graph = SocialGraph(friends = listOf(Friend("m", "Matei Dobre", 1.0)), groups = listOf(g))
        assertEquals("In Dolomites crew", FriendCard.nothingLive("a", graph, 10.0, en))
        assertEquals("Not sharing location right now", FriendCard.nothingLive("m", graph, 10.0, en))
        assertEquals("Not sharing location right now", FriendCard.nothingLive("x", graph, 10.0, en))
    }

    @Test
    fun reportAndBlock() {
        val typed = QuickMessage("a", "them", "me", "text", at = 1.0, text = "hi")
        assertTrue(FriendCard.canReport(listOf(typed), "them"))
        // Mine, or a one-tap one of theirs: nothing to report.
        assertFalse(FriendCard.canReport(listOf(typed.copy(fromId = "me", toId = "them"), typed.copy(code = "eta", text = null)), "them"))
        // Typed in a group we're both in: that counts too.
        assertTrue(FriendCard.canReport(listOf(typed.copy(toId = "", groupId = "g")), "them"))
        assertEquals(listOf("b"), PistioJson.decodeBlocked("""{"friends":[],"blocked":[{"id":"b","name":"Bob"}]}""")?.map { it.id })
        assertEquals(emptyList(), PistioJson.decodeBlocked("""{"blocked":[]}"""))
        // A reply that doesn't carry the list leaves it as it was.
        assertNull(PistioJson.decodeBlocked("""{"incoming":[]}"""))
    }

    @Test fun aTileWithALongWordGetsARowToItself() {
        assertEquals(listOf(listOf(0, 2), listOf(1)), FriendCard.tileRows(listOf("Where are you?", "Meet at Gschößwandhaus?", "On my way")))
        assertEquals(listOf(listOf(0, 1), listOf(2)), FriendCard.tileRows(listOf("Yes", "Not now", "On my way")))
        assertEquals(emptyList(), FriendCard.tileRows(emptyList()))
    }

    @Test fun aFriendsSlopeOrLiftIsNamedInMyLanguage() {
        val ro = app.pistio.core.i18n.Speech.RO
        for (way in SampleResort.map().ways.values.filter { it.isLift || it.type == app.pistio.core.map.WayType.PISTE }) {
            assertEquals(ro.shortName(way), FriendCard.wayWords(way.displayName, ro))
            assertEquals(way.displayName, FriendCard.wayWords(way.displayName, en))
        }
        assertEquals("Roșie 77 Fortini", FriendCard.wayWords("Red 77 Fortini", ro))
        assertEquals("Rifugio Graffer", FriendCard.wayWords("Rifugio Graffer", ro))
    }
}
