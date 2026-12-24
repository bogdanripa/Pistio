package app.pistio.core

import app.pistio.core.community.*
import app.pistio.core.i18n.Speech
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.PisteLayers
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayDetails
import app.pistio.core.routing.Itinerary
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlin.test.*

class MapFixesTest {
    private val base = SampleResort.map()
    private val lift = base.search("fortini").first()
    private val red = base.search("53").first()
    private val now = 10_000.0
    private val sp = Speech.EN
    private val book = ContributionBook()

    private fun map() = base.applying(book.forResort(base.id), now)
    private fun rows() = map().let { MapFixes.rows(WayDetails.of(lift, it, sp), it, book.all, sp) }
    private fun route(m: ResortMap = map(), profile: SkierProfile = SkierProfile.INTERMEDIATE) =
        Router(m).route(SampleResort.top, m.nearestNode(SampleResort.bottom)!!, profile, RoutingConditions(now))
    private fun swipe(at: Coordinate = SampleResort.top) = MapFixes.notHere(red, at, lift, base.id, "me", now).also { book.submit(it, now) }

    /** A fix every 10 m along [line], 5 m/s, dropping (or climbing) [drop] m in all. */
    private fun track(vararg line: Coordinate, drop: Double = 300.0): List<TrackPoint> {
        val points = line.toList().zipWithNext().flatMap { (a, b) ->
            val n = (a.distanceTo(b) / 10).toInt()
            (0 until n).map { Coordinate(a.latitude + (b.latitude - a.latitude) * it / n, a.longitude + (b.longitude - a.longitude) * it / n) }
        } + line.last()
        return points.mapIndexed { i, c -> TrackPoint(now + i * 2.0, c, 2000 - drop * i / points.size) }
    }
    /** West of everything the map has, from the top of the chair to its bottom. */
    private val west = arrayOf(SampleResort.top, Coordinate(45.008, 24.995), Coordinate(45.003, 24.994), Coordinate(45.0, 25.0), Coordinate(45.0, 25.0003))
    private fun add(m: MissingWay = MissingWay(difficulty = PisteDifficulty.INTERMEDIATE, label = "77 Vest")) =
        MapFixes.missing(m, SampleResort.top, base.id, "me", now).also { book.submit(it, now) }
    private fun ski(t: List<TrackPoint>) = MapFixes.drawn(book.all, t, map()).onEach { book.replace(it, now) }

    @Test fun theCardListsWholeSlopesAndNoTinyLinks() {
        fun piece(id: String, metres: Double, name: String?) = red.copy(id = id, name = name, ref = null,
            geometry = listOf(SampleResort.top, Coordinate(SampleResort.top.latitude - metres / 111_000, SampleResort.top.longitude + 0.0001)))
        val m = base.copy(ways = base.ways + listOf(piece("link", 10.0, null), piece("run", 300.0, null), piece("a", 20.0, "Lang"), piece("b", 900.0, "Lang")).associateBy { it.id })
        val d = WayDetails.of(lift, base, sp).let { it.copy(leadsTo = it.leadsTo + listOf("link", "run", "a").map(m.ways::getValue)) }
        val r = MapFixes.rows(d, m, emptyList(), sp)
        assertEquals(1, r.count { it.title == "Red slope" }, r.toString())
        assertEquals("920 m", r.single { "Lang" in it.title }.detail)
    }

    @Test fun notHereLeavesTheCardAndTheRoutesButNotTheMap() {
        assertTrue(rows().any { it.title == "Red 53 Lupului" && it.said == null })
        val before = route()!!
        assertTrue(before.steps.any { it.wayId == red.id })
        assertFalse(MapFixes.breaks(before, map()))
        val c = swipe()
        assertTrue(MapFixes.breaks(before, map()))
        assertFalse(route()!!.steps.any { it.wayId == red.id })
        assertFalse(MapFixes.breaks(route()!!, map()))
        assertEquals(listOf(c), rows().filter { it.title == "Red 53 Lupului" }.map { it.said }, "one grey row, to take back")
        assertTrue(red.id in PisteLayers.build(map()).pistes.flatMap { it.wayIds }, "it may start somewhere else")
        assertEquals(listOf(c), MapFixes.justSaid(book.all, base.id, now + 60))
        book.remove(c.id)
        assertTrue(route()!!.steps.any { it.wayId == red.id })
        assertNull(rows().single { it.title == "Red 53 Lupului" }.said)
    }

    @Test fun notHereCountsOnlyAtThatSpot() {
        swipe(at = SampleResort.bottom)
        assertTrue(route()!!.steps.any { it.wayId == red.id })
        assertNull(rows().single { it.title == "Red 53 Lupului" }.said)
    }

    @Test fun aLineOfTheRouteIsSwipedAway() {
        val before = route()!!
        val leg = Itinerary.legs(before, map().ways, sp).first { l -> l.steps.any { it.wayId == red.id } }
        val c = MapFixes.notHere(leg, before, map(), "me", now)!!
        assertEquals(red.id, c.wayId)
        book.submit(c, now)
        assertTrue(MapFixes.breaks(before, map()))
        assertFalse(route()!!.steps.any { it.wayId == red.id })
    }

    @Test fun aRouteOverWhatITookBackIsPlannedAgain() {
        val c = add(); ski(track(*west))
        for (w in WayDetails.of(lift, base, sp).leadsTo) book.submit(MapFixes.notHere(w, SampleResort.top, lift, base.id, "me", now), now)
        val over = route()!!
        assertFalse(MapFixes.breaks(over, map()))
        book.remove(c.id)
        assertTrue(MapFixes.breaks(over, map()))
        assertFalse(MapFixes.breaks(over, base.copy(ways = emptyMap(), edges = emptyList(), nodes = listOf(Coordinate(46.0, 11.0), Coordinate(46.1, 11.1)))), "another resort's map")
    }

    @Test fun theListKeepsWhatISwipedAway() {
        val found = base.search("")
        fun list(before: Boolean = true, slopes: Boolean = true, f: List<app.pistio.core.map.MapWay> = found) =
            MapFixes.list(f, map(), book.all, "me", sp, before, slopes, lifts = true)
        assertTrue(list().none { it.gone || it.added != null })
        ClosedForGood.say(ClosedAnswer.CLOSED, red, map(), book, "me", now)
        assertEquals(found.map { it.id }, list().map { it.way.id }, "grey where it was, once")
        assertEquals(listOf(red.id), list().filter { it.gone }.map { it.way.id })
        // Opened again: the search doesn't have it any more, so it's at the end.
        val later = map().search("")
        assertEquals(red.id, list(f = later).last().way.id)
        assertTrue(list(before = false, f = later).none { it.gone })
        assertTrue(list(slopes = false, f = later).none { it.gone })
        ClosedForGood.say(ClosedAnswer.UNDO, red, map(), book, "me", now)
        assertTrue(list().none { it.gone })
        val c = add(); ski(track(*west))
        assertEquals(c.id, list(f = map().search("")).single { it.added != null }.added?.id)
    }

    @Test fun nobodyIsAskedToConfirmMyOwnFixes() {
        swipe(); add()
        assertTrue(book.pending(base.id).isEmpty())
        assertTrue(book.votes(base.id, "me", now).isEmpty())
        val sent = ProblemReport.correction(book.all[0], "test", base)!!
        assertEquals("Not here, at the end of Chairlift Fortini: Red 53 Lupului", sent.text)
        assertEquals("Missing on the map: Red 77 Vest", ProblemReport.correction(book.all[1], "test")!!.text)
    }

    @Test fun aMissingSlopeDrawsItselfOnceSkied() {
        val c = add()
        assertEquals("Red 77 Vest" to "Added by you. Ski it and it's on your map.", rows().last().let { it.title to it.detail })
        assertTrue(ski(track(SampleResort.top, Coordinate(45.005, 25.002), SampleResort.bottom)).isEmpty(), "that was red 53")
        assertTrue(ski(track(*west).take(60)).isEmpty(), "still on it")
        assertTrue(ski(track(*west, drop = -300.0)).isEmpty(), "uphill")
        val done = ski(track(*west)).single()
        assertTrue(MapFixes.waiting(book.all, base.id).isEmpty())
        val way = map().ways[MapFixes.wayId(c)]!!
        assertEquals("77" to "Vest", way.ref to way.name)
        assertTrue(way.length in 1450.0..1600.0, "${way.length}")
        assertTrue(way.geometry.size < 12, "${way.geometry.size}")
        assertTrue(rows().any { it.title == "Red 77 Vest" && it.said == null && it.ways == listOf(way) })
        assertEquals(c.id, MapFixes.added(way, book.all)?.id)
        assertContains(map().search("77"), way)
        assertEquals(way.geometry, ProblemReport.correction(done, "test")!!.line)
        // With everything else gone from the top, it's the way down; its ends are joined to the lift.
        for (w in WayDetails.of(lift, base, sp).leadsTo) book.submit(MapFixes.notHere(w, SampleResort.top, lift, base.id, "me", now), now)
        assertTrue(route()!!.steps.any { it.wayId == way.id })
        book.remove(c.id)
        assertFalse(way.id in map().ways)
    }

    @Test fun aDrawnSlopeKeepsTheRealHeights() {
        add(); ski(track(*west))
        val high = base.copy(terrain = base.nodes.map { 1000 + (it.latitude - 45.0) * 30_000 })
        val m = high.applying(book.forResort(base.id), now)
        assertTrue(m.nodes.size > base.nodes.size)
        assertEquals(m.nodes.size, m.terrain.size)
        val drawn = m.terrain.drop(base.nodes.size)
        assertEquals(drawn.sortedDescending(), drawn, "down all the way")
        assertEquals(1000 + (SampleResort.top.latitude - 45.0) * 30_000, drawn.first(), 1.0)
    }

    @Test fun crossingAKnownSlopeDoesntEndIt() {
        add()
        // Across red 53 and blue 12 to the east, back at the bottom of Ursul.
        val line = ski(track(SampleResort.top, Coordinate(45.0085, 24.996), Coordinate(45.0065, 25.012), Coordinate(45.0, 25.0103), SampleResort.ursulBottom)).single()
        val m = MapFixes.missing(line)!!
        assertTrue(Geo.pathLength(m.line) > 1500)
    }

    @Test fun oneSaidFromHomeWaitsForUs() {
        add(MissingWay(lift = true, label = "Nou", note = "next to Fortini", placed = false))
        assertTrue(ski(track(*west, drop = -300.0)).isEmpty())
        assertEquals("Missing on the map: Chairlift Nou. next to Fortini", MapFixes.teamText(book.all.single()))
    }

    @Test fun theBookKeepsThemAcrossRestarts() {
        swipe(); add(); ski(track(*west))
        val again = ContributionBook(PistioJson.decodeContributions(PistioJson.encodeContributions(book.all)))
        again.refresh(now + 1e7)
        assertEquals(map().drawnKey, base.applying(again.all, now + 1e7).drawnKey)
        assertEquals(1, base.applying(again.all, now + 1e7).notHere.size)
    }

    @Test fun takenBackBeforeItLeft() {
        val c = swipe()
        val box = ProblemOutbox(null)
        box.add(ProblemReport.correction(c, "test")!!)
        assertTrue(box.takeBack(c.id)); assertEquals(0, box.size)
        assertFalse(box.takeBack(c.id))
    }
}
