package app.pistio.core

import app.pistio.core.community.ProblemKind
import app.pistio.core.community.ProblemReport
import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortFinder
import app.pistio.core.map.ResortInfo
import app.pistio.core.social.Crew
import app.pistio.core.social.Friend
import app.pistio.core.social.NearbyFriends
import app.pistio.core.social.NearbyMemory
import app.pistio.core.social.Sighting
import app.pistio.core.social.SocialGraph
import app.pistio.core.social.GroupMember
import app.pistio.core.social.SkiGroup
import app.pistio.core.social.SkiMode
import app.pistio.core.social.SkiModeState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CrewTest {
    private val me = Coordinate(46.2252, 10.8480)
    private val close = Coordinate(46.2262, 10.8482)   // ~110 m
    private val farAway = Coordinate(46.2400, 10.8300) // ~2 km
    private val t0 = 1_797_000_000.0

    @Test
    fun announcesAFriendOnlyAfterTheyWereAwayForAWhile() {
        val n = NearbyFriends()
        fun george(at: Coordinate, t: Double) = listOf(Sighting("g", "George", at, t, "Red 53"))
        // First sighting of the day: yes.
        var (alerts, mem) = n.check(me, george(close, t0), NearbyMemory(), t0, true, Speech.EN)
        assertEquals("George is nearby", alerts.single().title)
        assertTrue(alerts.single().spoken.contains("Red 53"))
        // Skiing together for the next 20 minutes: silence.
        for (m in 1..20) {
            val r = n.check(me, george(close, t0 + m * 60), mem, t0 + m * 60, true, Speech.EN)
            assertTrue(r.first.isEmpty()); mem = r.second
        }
        // Apart for an hour, then together again... but within the 2 h quiet period: silence.
        val back1 = t0 + 20 * 60 + 3600
        val r1 = n.check(me, george(close, back1), mem, back1, true, Speech.EN)
        assertTrue(r1.first.isEmpty())
        // Apart all afternoon, then bump into him: announced again, in Romanian.
        val back2 = back1 + 3 * 3600
        val r2 = n.check(me, george(close, back2), r1.second, back2, true, Speech.RO)
        assertEquals("George e prin apropiere", r2.first.single().title)
        // Far away or a stale position: nothing. Not out skiing: nothing.
        assertTrue(n.check(me, george(farAway, t0), NearbyMemory(), t0, true, Speech.EN).first.isEmpty())
        assertTrue(n.check(me, george(close, t0 - 3600), NearbyMemory(), t0, true, Speech.EN).first.isEmpty())
        assertTrue(n.check(me, george(close, t0), NearbyMemory(), t0, false, Speech.EN).first.isEmpty())
    }

    @Test
    fun crewIsTheGroupIPickedNotEveryFriend() {
        val friends = (1..100).map { Friend("f$it", "Friend $it", t0) } + Friend("g", "George", t0) + Friend("a", "Ana", t0)
        var graph = SocialGraph(friends = friends)
        var mode = SkiModeState()
        assertNull(Crew.of(graph, mode, t0))
        // George and Ana are at Campiglio too: suggest a group with them only.
        val s = Crew.suggestion(graph, mode, listOf("g", "a", "stranger"), "Campiglio", t0, Speech.EN)
        assertNotNull(s)
        assertEquals(listOf("g", "a"), s.friendIds)
        assertEquals("George and Ana are at Campiglio too", s.title)
        graph = graph.createGroup("grp", s.groupName, "me", "Me", s.friendIds + "stranger", t0)
        assertNull(graph.groups.single().expiresAt, "groups last")
        mode = SkiMode.choose("grp", t0)
        assertEquals(setOf("me", "g", "a"), Crew.memberIds(graph, mode, t0))
        // Already a crew: no suggestion.
        assertNull(Crew.suggestion(graph, mode, listOf("g", "a"), "Campiglio", t0, Speech.EN))
        // Skiing keeps group mode on for days; three days without skiing: back to friends mode.
        mode = SkiMode.skied(mode, t0 + 2 * 86400)
        assertNotNull(Crew.of(graph, mode, t0 + 4 * 86400))
        assertNull(Crew.of(graph, mode, t0 + 5 * 86400 + 1))
        assertEquals(SkiModeState(), SkiMode.current(graph, mode, t0 + 5 * 86400 + 1))
        // Picked again later: on again.
        assertNotNull(Crew.of(graph, SkiMode.choose("grp", t0 + 30 * 86400), t0 + 30 * 86400))
    }

    @Test
    fun groupModeShowsOnlyTheGroupFriendsModeOnlyFriends() {
        val g = SkiGroup("grp", "Madonna", "me", listOf("me", "g", "x"), t0,
            members = listOf(GroupMember("me", "Me"), GroupMember("g", "George"), GroupMember("x", "Xena")))
        // Xena isn't my friend: only in group mode. Filip is a friend not in the group: only in friends mode.
        assertTrue(SkiMode.shows("x", isFriend = false, group = g))
        assertTrue(!SkiMode.shows("f", isFriend = true, group = g))
        assertTrue(SkiMode.shows("f", isFriend = true, group = null))
        assertTrue(!SkiMode.shows("x", isFriend = false, group = null))
        val graph = SocialGraph(friends = listOf(Friend("g", "George", t0)), groups = listOf(g))
        assertEquals(listOf("x"), graph.notFriends(g, "me").map { it.id })
        // The server's copy wins; a group I was removed from goes; one made offline stays until sent.
        val offline = graph.createGroup("new", "Sinaia", "me", "Me", listOf("g"), t0)
        val synced = offline.withServer(offline.friends, emptyList())
        assertEquals(listOf("new"), synced.groups.map { it.id })
    }

    @Test
    fun findsTheSkiAreaFromWhereIAm() {
        // Known area first.
        assertEquals("madonna-di-campiglio", ResortFinder.known(me, ResortInfo.presets)?.id)
        assertNull(ResortFinder.known(Coordinate(44.43, 26.10), ResortInfo.presets))
        // Unknown: OpenStreetMap's named winter_sports areas, merged by name.
        val json = """{"elements":[
            {"type":"way","id":1,"bounds":{"minlat":47.00,"minlon":10.00,"maxlat":47.02,"maxlon":10.03},"tags":{"landuse":"winter_sports","name":"Skigebiet Test"}},
            {"type":"relation","id":2,"bounds":{"minlat":47.02,"minlon":10.02,"maxlat":47.05,"maxlon":10.06},"tags":{"landuse":"winter_sports","name":"Skigebiet Test"}},
            {"type":"way","id":3,"bounds":{"minlat":47.10,"minlon":10.10,"maxlat":47.11,"maxlon":10.11},"tags":{"landuse":"winter_sports","name":"Tiny Hill"}},
            {"type":"count","id":0,"tags":{"nodes":"0","ways":"42","relations":"0","total":"42"}}]}"""
        val area = ResortFinder.parse(json, Coordinate(47.01, 10.01))
        assertNotNull(area)
        assertEquals("Skigebiet Test", area.name)
        assertTrue(area.box.contains(Coordinate(47.045, 10.055)))
        // Pistes but no named area: a generic one. No pistes: no ski area at all.
        assertNotNull(ResortFinder.parse("""{"elements":[{"type":"count","tags":{"total":"30"}}]}""", me))
        assertNull(ResortFinder.parse("""{"elements":[{"type":"count","tags":{"total":"2"}}]}""", me))
        assertTrue(ResortFinder.query(me).contains("winter_sports"))
    }

    @Test
    fun problemReports() {
        val r = ProblemReport.create(ProblemKind.OFFENSIVE, "  rude nickname ", "me", t0, contributionId = "c1")
        assertEquals("rude nickname", r.text)
        assertTrue(ProblemKind.DANGER.hint(Speech.EN).contains("112"))
        assertTrue(ProblemReport.general.contains(ProblemKind.APP_BUG))
        val json = PistioJson.encodeProblems(listOf(r))
        assertEquals(r, PistioJson.decodeProblems(json).single())
    }
}
