package app.pistio.core

import app.pistio.core.community.*
import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay
import app.pistio.core.map.OperatingStatus
import app.pistio.core.map.WayType
import app.pistio.core.map.PisteLayers
import app.pistio.core.map.PisteMapStyle
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlin.test.*

class ClosedForGoodTest {
    private val base = SampleResort.map()
    private val way = base.search("53").first()
    private val now = 10_000.0
    private val sp = Speech.EN
    private val book = ContributionBook()

    private fun map() = base.applying(book.forResort(base.id), now)
    private fun card(online: Boolean = true) = ClosedForGood.card(way, book.forResort(base.id), online, now, sp)
    private fun report() = book.submit(ClosedForGood.report(way, base.id, "me", now), now)
    private fun server(confirmations: Int, disputes: Int = 0, required: Int = 3, mine: String? = null, sent: WayVote? = null) = book.mergeReports(
        """{"area":"${base.id}","required":2,"reports":[{"wayId":"${way.id}","kind":"CLOSED_FOR_GOOD","observedAt":9999,
            "refreshAt":31546000,"expiresAt":31546000,"confirmed":${confirmations - disputes >= required},"avoid":false,"required":$required,
            "confirmations":$confirmations,"disputes":$disputes,"mine":${mine?.let { "\"$it\"" }}}]}""", base, "me", sent, now)

    private fun shown() = way.id in PisteLayers.build(map()).pistes.flatMap { it.wayIds }
    private fun routed() = Router(map()).route(SampleResort.top, base.nearestNode(SampleResort.bottom)!!, SkierProfile.INTERMEDIATE,
        RoutingConditions(now).applying(book.all))!!.steps.any { it.wayId == way.id }

    @Test fun mineGoesOffMyMapAtOnceAndUndoBringsItBack() {
        assertTrue(shown() && routed())
        assertEquals("It's closed", card().closed)
        report()
        assertFalse(shown()); assertFalse(routed())
        assertEquals(OperatingStatus.CLOSED, map().ways[way.id]!!.status)
        assertFalse(map().search("53").any { it.id == way.id })
        assertTrue(way.id in map().ways, "its open card still has Undo")
        assertNotEquals(base.drawnKey, map().drawnKey)
        assertFalse(PisteMapStyle.labels(map()).any { it.wayId == way.id })
        assertTrue(card().off); assertNotNull(card().undo); assertContains(card(online = false).text, "offline")
        assertEquals("Closed for good", SlopeCard.liveLine(way, book.all, now, false, sp))
        book.withdraw(ClosedForGood.about(way, book.all)!!.id, "me", now + 1)
        assertTrue(shown() && routed())
        assertNull(card().undo)
        assertEquals("withdraw", book.nextVotes(base.id, "me", now + 1).single().vote)
    }

    @Test fun othersCountOnceThreeAgreeAndNotWhenISayItRuns() {
        server(1)
        assertTrue(shown())
        assertEquals(listOf("It's closed", "It still runs"), listOf(card().closed, card().runs))
        assertContains(card().text, "1 skier says")
        server(3)
        assertFalse(shown()); assertFalse(routed())
        assertContains(card().text, "3 skiers")
        book.dispute(ClosedForGood.about(way, book.all)!!.id, "me", now + 1)
        assertTrue(shown() && routed())
        val sent = book.nextVotes(base.id, "me", now + 1).single()
        assertEquals("dispute", sent.vote)
        server(3, 1, mine = "dispute", sent = sent)
        assertTrue(shown()); assertNotNull(card().undo)
    }

    @Test fun oneIsEnoughWhenTheServerSaysSo() {
        server(1, required = 1)
        assertFalse(shown())
        assertContains(card().text, "1 skier says so")
    }

    @Test fun itStaysWhenTheServerHasItAndIsNoLiveReport() {
        report()
        val sent = book.nextVotes(base.id, "me", now).single()
        server(1, mine = "confirm", sent = sent)
        assertFalse(shown())
        assertTrue(book.nextVotes(base.id, "me", now).isEmpty())
        assertContains(card().text, "3 skiers agree")
        assertTrue(book.activeReports(base.id).isEmpty()); assertTrue(book.pending(base.id).isEmpty())
        assertTrue(LiveReports.nearby(book.all, base.id, null, now).isEmpty())
        assertNull(ProblemReport.correction(book.all.single(), "test"))
        // It survives a restart.
        val again = ContributionBook(PistioJson.decodeContributions(PistioJson.encodeContributions(book.all)))
        assertFalse(way.id in PisteLayers.build(base.applying(again.all, now)).pistes.flatMap { it.wayIds })
    }

    @Test fun saidFromHomeGoesOutWithAnotherResortOpen() {
        report()
        val vote = book.nextVotesElsewhere("other", "me", now).single()
        assertTrue(book.nextVotesElsewhere(base.id, "me", now).isEmpty())
        book.retryLater(vote, 0, now)
        assertTrue(book.nextVotesElsewhere("other", "me", now).isEmpty())
        book.delivered(book.nextVotesElsewhere("other", "me", now + 60).single(), now + 60)
        assertTrue(book.nextVotesElsewhere("other", "me", now + 60).isEmpty())
        assertFalse(shown())
    }

    @Test fun aSlopeInPiecesIsOneSlope() {
        fun at(metres: Double) = Coordinate(46.0 + metres / 111_195.0, 11.0)
        fun piece(id: String, from: Double, to: Double, name: String = "Lunga") =
            MapWay(id, WayType.PISTE, name = name, ref = "7", geometry = listOf(at(from), at(to)))
        val ways = listOf(piece("a", 0.0, 500.0), piece("b", 520.0, 900.0), piece("c", 900.0, 1_400.0),
            piece("far", 3_000.0, 3_500.0), piece("other", 500.0, 520.0, name = "Corta"))
        val map = base.copy(ways = ways.associateBy { it.id })
        assertEquals(setOf("a", "b", "c"), map.slopePieces(ways[1]).map { it.id }.toSet())
        ClosedForGood.say(ClosedAnswer.CLOSED, ways[1], map, book, "me", now)
        val mine = map.applying(book.forResort(map.id), now)
        assertEquals(setOf("far", "other"), mine.catalog.map { it.id }.toSet())
        assertEquals(setOf("a", "b", "c"), book.nextVotes(map.id, "me", now).map { it.wayId }.toSet())
        ClosedForGood.say(ClosedAnswer.UNDO, ways[0], mine, book, "me", now + 1)
        assertEquals(5, map.applying(book.forResort(map.id), now + 1).catalog.size)
    }
}
