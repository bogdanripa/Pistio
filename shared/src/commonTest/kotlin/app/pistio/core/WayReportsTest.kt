package app.pistio.core

import app.pistio.core.community.*
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.Router
import app.pistio.core.routing.SkierProfile
import kotlin.test.*

class WayReportsTest {
    private val map = SampleResort.map()
    private val way = map.search("53").first()
    private val now = 10000.0
    private val book = ContributionBook()
    private val empty = """{"area":"${map.id}","required":2,"reports":[]}"""
    private fun snapshot(count: Int, kind: String = "CLOSURE", threshold: Int = 2, disputes: Int = 0) =
        """{"area":"${map.id}","required":$threshold,"reports":[{"wayId":"${way.id}","kind":"$kind",
            "observedAt":9999,"refreshAt":10060,"confirmed":${count - disputes >= threshold},
            "confirmations":$count,"disputes":$disputes,"mine":null}]}"""
    private fun merge(body: String, sent: WayVote? = null) = book.mergeReports(body, map, "me", sent, now)
    private fun closed(at: Double = now) =
        RoutingConditions(at, closedWays = setOf("official")).applying(book.all).closedWays

    @Test fun diagnosticsTrackRetriesAndAvoidRepeatingQuietPolls() {
        val d = book.diagnostics
        repeat(3) { d.failed(null, 0, "transport", 20) }
        merge(snapshot(1))
        assertEquals(listOf("sync_failed", "sync_failed", "sync_recovered"), d.drain().map { it.event })
        assertFalse(merge(snapshot(1)))
        assertTrue(d.drain().isEmpty())
        val old = book.all
        merge(snapshot(2))
        d.transitions(old, book.all)
        val events = d.drain()
        assertTrue(events.any { it.event == "routing_changed" && it.data["avoid"] == "true" })
        assertFalse(events.any { "coordinate" in it.data || "user" in it.data })
    }

    @Test fun routeAvoidsOnlyConfirmedClosuresAndWarnsAboutIce() {
        val router = Router(map)
        val sp = PistioCore.speech("en", emptyList(), "me", emptyList())
        fun route() = assertNotNull(router.route(SampleResort.top, map.nearestNode(SampleResort.bottom)!!,
            SkierProfile.INTERMEDIATE, RoutingConditions(now).applying(book.all)))
        merge(snapshot(1))
        val original = route()
        assertTrue(original.steps.any { it.wayId == way.id })
        assertContains(LiveReportStyle.routeWarning(original, book.all, map.id, now, sp)!!, "Possible closure")
        merge(snapshot(2))
        assertFalse(route().steps.any { it.wayId == way.id })
        assertContains(LiveReportStyle.routeWarning(original, book.all, map.id, now, sp)!!, "Community confirmed")
        merge(snapshot(2, "ICY"))
        assertTrue(route().steps.any { it.wayId == way.id })
        assertContains(LiveReportStyle.routeWarning(original, book.all, map.id, now, sp)!!, "Icy")
        assertNull(LiveReportStyle.routeWarning(original, book.all, "elsewhere", now, sp))
    }

    @Test fun warningThenConsensusThenDispute() {
        merge(snapshot(1))
        assertEquals(1, LiveReports.nearby(book.all, map.id, null, now).size)
        assertEquals(setOf("official"), closed())
        merge(snapshot(2))
        assertEquals(setOf("official", way.id), closed())
        assertEquals(setOf("official"), closed(now + 60))
        // The map dots it for as long as routes avoid it.
        assertEquals(setOf(way.id), PistioCore.closedToday(map, book.all, now, null) - map.closedWays)
        assertEquals(map.closedWays, PistioCore.closedToday(map, book.all, now + 60, null))
        assertEquals(map.closedWays, PistioCore.closedToday(map.copy(id = "elsewhere"), book.all, now, null))
        merge(snapshot(2, threshold = 3))
        assertEquals(setOf("official"), closed())
        merge(snapshot(3, threshold = 3))
        assertTrue(way.id in closed())
        merge(snapshot(2, disputes = 1))
        assertFalse(way.id in closed())
        merge(snapshot(3, "ICY"))
        assertTrue(book.all.single().communityConfirmed(now))
        assertEquals(setOf("official"), closed())
        assertTrue(LiveReports.nearby(book.all, map.id, null, now + 14400).isEmpty())
        assertFalse(merge(empty.replace(map.id, "elsewhere")))
        assertFalse(merge("bad response"))
        assertTrue(merge(empty))
        assertTrue(book.all.isEmpty())
    }

    @Test fun offlineRetryDoesNotResurrectWithdrawnReport() {
        val c = Contribution.create(ContributionKind.CLOSURE, map.id, way.id, SampleResort.top, "", "me", now)
        book.submit(c, now)
        assertFalse(way.id in closed())
        val sent = book.votes(map.id, "me", now).single()
        book.retryLater(sent, 403, now)
        assertTrue(book.nextVotes(map.id, "me", now + 15).isEmpty())
        assertEquals(sent, book.nextVotes(map.id, "me", now + 120).single())
        assertFalse("coordinate" in sent.body() || "authorId" in sent.body())
        val saved = ContributionBook(PistioJson.decodeContributions(PistioJson.encodeContributions(book.all)))
        assertEquals(sent, saved.votes(map.id, "me", now).single())
        assertTrue(saved.votes(map.id, "other", now).isEmpty())
        assertTrue(saved.votes(map.id, "me", now + 10800).isEmpty())
        book.dispute(c.id, "me", now + 1)
        merge(snapshot(2), sent)
        val withdrawal = book.votes(map.id, "me", now + 2).single()
        assertEquals("withdraw", withdrawal.vote)
        assertTrue(LiveReports.nearby(book.all, map.id, null, now + 2).isEmpty())
        merge(empty, withdrawal)
        assertTrue(book.all.isEmpty())
    }

    @Test fun onlyMyOwnRecentFixAtThisResortLetsMeReport() {
        val at = SampleResort.top
        assertTrue(LiveReports.onSite(map, at, now - 600, now))
        assertFalse(LiveReports.onSite(map, at, now - 1801, now))
        assertFalse(LiveReports.onSite(map, Coordinate(at.latitude + 0.5, at.longitude), now, now))
        assertFalse(LiveReports.onSite(map, null, now, now))
        assertFalse(LiveReports.onSite(null, at, now, now))
    }

    @Test fun reportsAreFetchedOnceAMinuteAndOnlyWhileLooking() {
        val p = ReportPacer()
        assertFalse(p.fetchDue("a", false, now))
        assertTrue(p.fetchDue("a", true, now))
        p.asked("a", now)
        assertFalse(p.fetchDue("a", true, now + 45))
        assertTrue(p.fetchDue("a", true, now + 60))
        assertTrue(p.fetchDue("b", true, now + 1))
    }

    @Test fun voteOnSomeoneElsesReport() {
        merge(snapshot(1))
        book.confirm(book.all.single().id, "me", now)
        val yes = book.votes(map.id, "me", now).single()
        assertEquals("confirm", yes.vote)
        assertFalse(way.id in closed())
        merge(snapshot(2), yes)
        assertTrue(way.id in closed())
        book.dispute(book.all.single().id, "me", now + 1)
        assertEquals("dispute", book.votes(map.id, "me", now + 1).single().vote)
        assertFalse(way.id in closed())
    }
}
