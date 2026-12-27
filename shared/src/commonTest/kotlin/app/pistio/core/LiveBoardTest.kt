package app.pistio.core

import app.pistio.core.conditions.AreaCounts
import app.pistio.core.i18n.Speech
import app.pistio.core.live.BoardStatus
import app.pistio.core.live.LiveBoard
import app.pistio.core.live.LiveBoardCache
import app.pistio.core.net.ServerApi
import app.pistio.core.routing.HoursSource
import app.pistio.core.routing.LiftHours
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import app.pistio.core.voice.VoiceAnswers
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a resort says is open (GET /api/live): shown with whose word it is and its age, kept offline, used in routes. */
class LiveBoardTest {
    private val map = SampleResort.map()
    private val red = map.search("53").first()
    private val fortini = map.search("Fortini").first { it.isLift }
    private val ursul = map.search("Ursul").first { it.isLift }
    private fun at(h: Int, m: Int = 0, day: Int = 13) = Instant.parse("2027-01-${day}T00:00:00Z").epochSeconds + h * 3600.0 + m * 60
    private val now = at(10)

    private fun item(id: String, name: String, kind: String, status: String, ways: List<String>, more: String = "") =
        """{"id":"$id","name":"$name","kind":"$kind","status":"$status","ways":[${ways.joinToString { "\"$it\"" }}]$more}"""

    private fun body(items: List<String>, updated: Double? = now - 720, checked: Double = now - 300, said: Double = now, more: String = "", hours: String = "null") =
        """{"area":"sample","now":$said,"read":true,"status":{"source":"https://x","thirdParty":null,"updatedAt":$updated,"checkedAt":$checked,"stale":false,
            "tz":"UTC","hours":$hours,"items":[${items.joinToString()}]$more}}"""

    private fun closedRed(until: Double = now + 3 * 3600) = item("s", "53 Lupului", "slope", "closed", listOf(red.id), ""","closedUntil":$until""")
    private fun board(vararg items: String, updated: Double? = now - 720, hours: String = "null", more: String = "") =
        assertNotNull(LiveBoard.parse(body(items.toList(), updated, hours = hours, more = more)))

    @Test
    fun thePageItComesFromIsALinkWithItsSitesName() {
        fun board(source: String) = assertNotNull(LiveBoard.parse(body(listOf(closedRed())).replace("\"https://x\"", source)))
        val b = board("\"https://www.infoalpin.ro/starea-partiilor/sinaia/\"")
        assertEquals("https://www.infoalpin.ro/starea-partiilor/sinaia/" to "infoalpin.ro", b.page to b.pageName)
        assertEquals("ski.example.com", board("\"https://ski.example.com?a=1\"").pageName)
        // Anything but a plain web page gets no link, and the board still counts.
        for (odd in listOf("null", "\"http://a.ro/\"", "\"javascript:alert(1)\"", "\"https://a.ro@b.ro/\"", "\"https://\"", "\"https://a.ro/ b\""))
            board(odd).let { assertNull(it.page, odd); assertNull(it.pageName, odd); assertEquals(1, it.items.size) }
    }

    @Test
    fun theListStartsWithTheSmallerGroupInTheResortsOwnOrder() {
        fun names(vararg items: String) = board(*items).rows(lifts = true, now = now, sp = Speech.EN).joinToString("") { it.name }
        fun open(n: String) = item(n, n, "lift", "open", emptyList())
        fun closed(n: String) = item(n, n, "lift", "closed", emptyList(), ""","closedUntil":${now + 3600}""")
        // One open among many closed is what people look for, and so is one closed among many open.
        assertEquals("CABD", names(closed("A"), closed("B"), open("C"), closed("D")))
        assertEquals("BACD", names(open("A"), closed("B"), open("C"), open("D")))
        val b = board(item("1", "A", "lift", "open", emptyList()), item("2", "B", "lift", "unknown", emptyList()), item("3", "C", "lift", "scheduled", emptyList()),
            item("4", "D", "lift", "hold", emptyList(), ""","closedUntil":${now + 3600}"""), item("5", "E", "lift", "closed", emptyList(), ""","closedUntil":${now + 3600}"""),
            item("6", "F", "lift", "open", emptyList()), item("7", "G", "lift", "closed", emptyList(), ""","closedUntil":${now + 3600}"""))
        assertEquals(listOf("A", "F", "C", "D", "E", "G", "B"), b.rows(lifts = true, now = now, sp = Speech.EN).map { it.name })
    }

    @Test
    fun aLineOpensItsPieceOnTheMapAndTheHoursNameEveryLift() {
        val b = board(item("f", "Fortini", "lift", "open", listOf(fortini.id, "other")), item("x", "New lift", "lift", "open", emptyList()),
            item("u", "Ursul", "lift", "closed", listOf(ursul.id), ""","closedUntil":${now + 3600}"""), item("s", "53", "slope", "open", listOf(red.id)),
            hours = """{"area":"08:30-16:30","lifts":{"f":"08:00-17:00"},"until":"2027-04-30"}""")
        assertEquals(mapOf("f" to fortini.id, "x" to null, "u" to ursul.id), b.rows(lifts = true, now = now, sp = Speech.EN).associate { it.id to it.way })
        // The same from home, where the map isn't loaded.
        for (m in listOf(map, null)) assertEquals(listOf("Fortini 08:00–17:00 ${fortini.id}", "New lift 08:30–16:30 null", "Ursul Closed ${ursul.id}"),
            LiftHours.today("sample", m, now, TimeZone.UTC, b).rows(now, Speech.EN).map { "${it.name} ${it.words} ${it.way}" })
        // Nobody has said any hours: nothing to list. Another ski area's list counts for nothing.
        assertEquals(emptyList(), LiftHours.today("sample", null, now, TimeZone.UTC, board(item("f", "Fortini", "lift", "open", listOf(fortini.id)))).rows(now, Speech.EN))
        assertEquals(emptyList(), LiftHours.today("other", null, now, TimeZone.UTC, b).rows(now, Speech.EN))
    }

    @Test
    fun routesGoRoundWhatTheResortClosedAndTheReasonStaysApart() {
        val b = board(closedRed(), item("f", "Fortini", "lift", "open", listOf(fortini.id)))
        val c = PistioCore.conditions(now, map, emptyList(), b)
        assertEquals(setOf(red.id), c.closedByResort)
        assertEquals(emptySet(), c.closedWays)
        assertEquals(setOf(red.id), c.closedForNow)
        val bottom = map.nearestNode(SampleResort.bottom)!!
        val route = assertNotNull(Router(map).route(SampleResort.top, bottom, SkierProfile.INTERMEDIATE, c.copy(liftHours = null)))
        assertFalse("53" in route.summary, route.summary)
        // Without the resort's word (a route planned from home), it's the usual way again.
        assertTrue("53" in Router(map).route(SampleResort.top, bottom, SkierProfile.INTERMEDIATE, c.copy(liftHours = null, board = null))!!.summary)
        assertTrue(red.id in PistioCore.closedToday(map, emptyList(), now, b))
        // Another ski area's word counts for nothing here.
        assertEquals(emptySet(), PistioCore.conditions(now, map.copy(id = "other"), emptyList(), b).closedByResort)
    }

    @Test
    fun offlineAClosureRunsOutAndAnOpenGetsTooOld() {
        val b = board(closedRed(), item("f", "Fortini", "lift", "open", listOf(fortini.id)))
        assertEquals(setOf(red.id), b.closedWays(now + 2.9 * 3600))
        assertEquals(emptySet(), b.closedWays(now + 3 * 3600))
        assertEquals(BoardStatus.OPEN, b.card(fortini, now + 2 * 3600, Speech.EN)?.status)
        assertNull(b.card(fortini, now + 3 * 3600, Speech.EN))
        assertNull(b.card(red, now + 4 * 3600, Speech.EN))
        assertFalse(b.saysSomething(at(8, day = 14)))
    }

    @Test
    fun theCardSaysWhoseWordItIsAndHowOld() {
        val open = item("f", "Fortini", "lift", "open", listOf(fortini.id))
        assertEquals("Open" to "The resort · updated 12 min ago", board(open).card(fortini, now, Speech.EN)?.let { it.title to it.source })
        val third = assertNotNull(LiveBoard.parse(body(listOf(open), updated = null).replace("\"thirdParty\":null", "\"thirdParty\":\"InfoAlpin\"")))
        assertEquals("InfoAlpin · read 5 min ago, its age isn't known", third.card(fortini, now, Speech.EN)?.source)
        assertEquals("InfoAlpin · citit acum 5 min, nu scrie de când e", third.card(fortini, now, Speech.RO)?.source)
        val ridden = board(item("f", "Fortini", "lift", "open", listOf(fortini.id), ""","riddenAt":${now - 600}"""))
        assertEquals("A skier rode it 10 min ago", ridden.card(fortini, now, Speech.EN)?.source)
        assertEquals("On hold", board(item("f", "Fortini", "lift", "hold", listOf(fortini.id), ""","closedUntil":${now + 60}""")).card(fortini, now, Speech.EN)?.title)
        // Nothing said, or nothing about this one.
        assertNull(board(item("f", "Fortini", "lift", "unknown", listOf(fortini.id))).card(fortini, now, Speech.EN))
        assertNull(board(open).card(ursul, now, Speech.EN))
    }

    @Test
    fun aSlopeOnTwoLinesIsClosedOnlyWhenBothSaySo() {
        val both = board(closedRed(), item("s2", "53 lower", "slope", "open", listOf(red.id)))
        assertEquals(emptySet(), both.closedWays(now))
        assertEquals(BoardStatus.OPEN, both.card(red, now, Speech.EN)?.status)
    }

    @Test
    fun closedForTheNightIsNotClosedToday() {
        val night = assertNotNull(LiveBoard.parse(body(listOf(item("f", "Fortini", "lift", "closed", listOf(fortini.id), ""","opens":"08:30"""")),
            checked = at(20), said = at(20), hours = """{"area":"08:30-16:30","lifts":{"f":"08:00-17:00"},"until":"2027-04-30"}""")))
        assertEquals("Closed · opens at 08:30", night.card(fortini, at(22), Speech.EN)?.title)
        assertEquals(emptySet(), night.closedWays(at(22)))
        assertEquals("Closed · opens at 08:30", night.card(fortini, at(8, 29, day = 14), Speech.EN)?.title)
        assertNull(night.card(fortini, at(8, 31, day = 14), Speech.EN))
        // Its hours are good for days: the resort's for the area, the lift's own for that lift.
        val hours = LiftHours.today("sample", map, at(9, day = 15), TimeZone.UTC, night)
        assertEquals("08:00–17:00" to HoursSource.LIFT, hours.of(fortini).let { it.hours?.label to it.source })
        assertEquals("08:30–16:30" to HoursSource.RESORT, hours.of(ursul).let { it.hours?.label to it.source })
        assertEquals(HoursSource.UNKNOWN, LiftHours.today("sample", map, Instant.parse("2027-05-02T09:00:00Z").epochSeconds.toDouble(), TimeZone.UTC, night).resort.source)
        // An open from the afternoon ends when that lift closes, also with no signal.
        val open = assertNotNull(LiveBoard.parse(body(listOf(item("f", "Fortini", "lift", "open", listOf(fortini.id))), updated = at(16), checked = at(16), said = at(16),
            hours = """{"area":"08:30-16:30","lifts":{"f":"08:00-17:00"},"until":"2027-04-30"}""")))
        assertEquals(BoardStatus.OPEN, open.card(fortini, at(16, 59), Speech.EN)?.status)
        assertNull(open.card(fortini, at(17), Speech.EN))
    }

    @Test
    fun countsAreTheResortsOwn() {
        val b = board(closedRed(), item("s2", "7", "slope", "open", emptyList()), item("s3", "9", "slope", "unknown", emptyList()), item("f", "Fortini", "lift", "unknown", listOf(fortini.id)))
        assertEquals(1 to 3, b.count(lifts = false, now = now))
        assertNull(b.count(lifts = true, now = now))
        // Sinaia on 2026-12-26: four lifts closed, four not known. "0/4 running" would be wrong.
        val some = board(closedRed(), item("s2", "7", "slope", "open", emptyList()), item("a", "A", "lift", "closed", emptyList()), item("b", "B", "lift", "unknown", emptyList()))
        assertNull(some.count(lifts = true, now = now))
        assertEquals(AreaCounts(2, 1, 2, null), AreaCounts.known(null, some, now))
        assertNull(AreaCounts.known(null, some, now + 4 * 3600))
        val drawn = AreaCounts.of(map)
        assertEquals(AreaCounts(3, 1, drawn.lifts, drawn.liftsOpen), AreaCounts.of(map, b, now))
        assertEquals(drawn, AreaCounts.of(map, b, now + 4 * 3600))
    }

    @Test
    fun voiceSaysWhoSaidIt() {
        val b = board(closedRed(), item("f", "Fortini", "lift", "open", listOf(fortini.id)))
        val c = RoutingConditions(now, board = b)
        assertEquals("The resort says ${Speech.EN.name(red)} is closed.", VoiceAnswers.isOpen(red, c, Speech.EN))
        assertEquals("The resort says the Fortini chairlift is open, updated 12 min ago.", VoiceAnswers.isOpen(fortini, c, Speech.EN))
        // Skiers on the spot come first.
        assertTrue(VoiceAnswers.isOpen(fortini, c.copy(closedWays = setOf(fortini.id)), Speech.EN).startsWith("Skiers say"))
        assertEquals("The Fortini chairlift has probably closed for today. I don't know its exact hours.",
            VoiceAnswers.isOpen(fortini, RoutingConditions(at(20), board = b, liftHours = LiftHours.today("sample", map, at(20), TimeZone.UTC)), Speech.EN))
    }

    @Test
    fun nothingToSayIsNoBoard() {
        assertNull(LiveBoard.parse("""{"area":"sample","now":1,"read":false,"status":null}"""))
        assertNull(LiveBoard.parse("<html>"))
        assertEquals(emptyList(), LiveBoard.parse(body(emptyList()))?.items)
    }

    @Test
    fun askedRarelyAndOnlyTheAreaIsSent() {
        assertEquals("/api/live?area=sample&here=1", ServerApi.liveBoard("sample", here = true).path)
        assertEquals("/api/live?area=sample", ServerApi.liveBoard("sample", here = false).path)
        fun due(last: LiveBoardCache?, after: Double, here: Boolean = true, looking: Boolean = true) = LiveBoardCache.due(last, "sample", here, looking, now + after)
        val fresh = LiveBoardCache("sample", body(emptyList()), now)
        assertTrue(due(null, 0.0)); assertTrue(LiveBoardCache.due(fresh, "other", false, false, now))
        assertFalse(due(fresh, 480.0)); assertTrue(due(fresh, 600.0))
        // The server can read this resort's page and is about to: soon again, but only for someone there, looking.
        val none = LiveBoardCache("sample", """{"area":"sample","now":1,"read":true,"status":null}""", now)
        assertTrue(due(none, 120.0)); assertFalse(due(none, 120.0, here = false)); assertFalse(due(none, 120.0, looking = false))
        assertFalse(due(LiveBoardCache("sample", """{"area":"sample","now":1,"read":false,"status":null}""", now), 120.0))
    }
}
