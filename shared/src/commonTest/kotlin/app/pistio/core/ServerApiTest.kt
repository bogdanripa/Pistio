package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.net.FailedCalls
import app.pistio.core.net.ServerApi
import app.pistio.core.net.ServerCall
import app.pistio.core.net.ServerReply
import app.pistio.core.social.Invite
import app.pistio.core.social.ShareDestination
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerApiTest {
    @Test fun idsAndNamesAreEscaped() {
        assertEquals("/api/friends/google%3A12%2F3", ServerApi.removeFriend("google:12/3").path)
        assertEquals("/api/friend-requests/people?q=%C8%98tefan%20%26%20Ana", ServerApi.nearbyPeople("Ștefan & Ana").path)
        assertEquals("/api/backup/days/a%20b/r-1", ServerApi.backupPath("a b", "r-1"))
    }

    @Test fun bodiesAreWhatTheServerReads() {
        assertEquals(ServerCall("POST", "/api/session", """{"idToken":"t"}""", auth = false), ServerApi.signIn("t", null))
        assertEquals("""{"id":"g1","name":"Crew \"A\"","memberIds":["a","b"]}""", ServerApi.createGroup("g1", "Crew \"A\"", listOf("a", "b")).body)
        assertEquals("""{"country":null}""", ServerApi.setHomeCountry(null).body)
        assertEquals("""{"country":"RO"}""", ServerApi.setHomeCountry("RO").body)
        // Never closer than about 5 km.
        assertEquals("""{"lat":46.75,"lon":23.6}""", ServerApi.firstPlace(46.7712, 23.6236, null).body)
        assertEquals("""{"lat":45.6,"lon":25.55,"area":"poiana-brasov"}""", ServerApi.firstPlace(45.5951, 25.5533, "poiana-brasov").body)
        assertEquals("{}", ServerApi.groupLink("g", reset = false).body)
        assertEquals("""{"reset":true}""", ServerApi.groupLink("g", reset = true).body)
        assertEquals("""{"destination":{"lat":46.2,"lon":10.8,"name":"Graffer","kind":"poi"},"area":"x"}""",
            ServerApi.createShare(ShareDestination(46.2, 10.8, "Graffer", "poi"), "x").body)
        assertEquals("""{"id":"i","expiresAt":2.0,"groupId":"g"}""",
            ServerApi.registerInvite(Invite("i", "me", "Ana", groupId = "g", createdAt = 1.0, expiresAt = 2.0)).body)
        assertNull(ServerApi.leaveGroup("g").body)
        assertEquals("""{"wait":8,"accuracy":12.5}""", ServerApi.shake(null, 10.0, 12.5).body)
        assertEquals("""{"wait":8,"again":true}""", ServerApi.shake(null, null, null, again = true).body)
    }

    @Test fun iWantToGoOrNot() {
        assertEquals(ServerCall("PUT", "/api/event-saves/e", """{"friends":true}"""), ServerApi.saveEvent("e", on = true, friends = true))
        assertEquals(ServerCall("PUT", "/api/event-saves/e"), ServerApi.saveEvent("e", on = true, friends = false))
        assertEquals(ServerCall("DELETE", "/api/event-saves/e"), ServerApi.saveEvent("e", on = false, friends = true))
    }

    @Test fun pushTokens() {
        assertEquals("""{"token":"t","platform":"android","lang":"ro","build":49,"texts":true,"chat":true,"tz":"Europe/Bucharest"}""",
            ServerApi.putPushToken("t", "android", null, "ro", 49, null, receipts = false, tz = "Europe/Bucharest").body)
        assertEquals("""{"token":"t","platform":"ios","env":"sandbox","lang":"en","build":49,"channel":"testflight","texts":true,"chat":true,"receipts":true,"tz":"UTC"}""",
            ServerApi.putPushToken("t", "ios", "sandbox", "en", 49, "testflight", receipts = true, tz = "UTC").body)
    }

    @Test fun whereIAmForThePoll() {
        assertEquals("/api/locations", ServerApi.locations(null, "x").path)
        assertEquals("/api/locations?lat=46.12346&lon=-0.00001", ServerApi.locations(Coordinate(46.123456, -0.00001), null).path)
        assertEquals("/api/locations?lat=45.00000&lon=0.00000&area=osm%3A1%262", ServerApi.locations(Coordinate(45.0, -0.000001), "osm:1&2").path)
        assertEquals("/api/locations?live=1", ServerApi.locations(null, null, live = true).path)
    }

    @Test fun signedIn() {
        val known = ServerReply.signedIn("""{"token":"t","user":{"id":"u","name":"Ana","known":true}}""")
        assertEquals("Ana", known?.knownName)
        assertEquals("u", known?.id)
        assertNull(ServerReply.signedIn("""{"token":"t","user":{"id":"u","name":"Ana"}}""")?.knownName)
        assertEquals("t", ServerReply.signedIn("""{"token":"t"}""")?.token)
        assertNull(ServerReply.signedIn("""{"error":"bad"}"""))
        assertNull(ServerReply.signedIn("<html>Log in to the hotel Wi-Fi</html>"))
        assertFalse(ServerReply.ok("<html>"))
        assertTrue(ServerReply.ok("""{"ok":true}"""))
        assertEquals("bad", ServerReply.error("""{"error":"bad"}"""))
    }

    @Test fun anAnswerWithoutFriendsIsNotNoFriends() {
        assertFails { ServerReply.social("{}") }
        assertFails { ServerReply.social("<html>") }
        assertFails { ServerReply.locations("{}") }
        assertEquals(0, ServerReply.social("""{"friends":[],"groups":[]}""").friends.size)
        assertNull(ServerReply.pickedShake("""{"matched":false}"""))
        assertNotNull(ServerReply.pickedShake("""{"matched":true,"friends":[{"id":"a","name":"Ana","since":1}],"groups":[]}"""))
    }

    @Test fun whereFriendsAre() {
        val list = ServerReply.locations("""{"friends":[
            {"id":"a","name":"Ana","friend":true,"lat":46.2,"lon":10.8,"activity":"LIFT","way":"Grostè","battery":80,"paused":false,
             "skiing":true,"updatedAt":1000,"heading":{"name":"Graffer","lat":46.2,"lon":10.8,"etaAt":1400},"charging":false,"stillSince":900.5,"seenAt":1300.5},
            {"id":"b","name":"Bogdan","paused":true,"skiing":false,"updatedAt":1000,"friend":false},
            {"id":"c"},
            {"id":"d","name":"Dan","lat":46.2,"lon":10.8,"activity":"FLYING","updatedAt":1000,"heading":{"name":"?"}}]}""")
        assertEquals(listOf("a", "b", "d"), list.map { it.id })
        val (a, b, d) = list
        assertEquals(Coordinate(46.2, 10.8), a.position)
        assertEquals(ActivityKind.LIFT, a.kind)
        assertEquals(80, a.battery)
        assertEquals("Graffer", a.headingAt(1010.0)?.name)
        assertFalse(a.sharingPaused)
        assertEquals(1300.5, a.seenAt)
        assertNull(d.seenAt)
        assertTrue(b.sharingPaused)
        assertFalse(b.isFriend)
        assertTrue(d.isFriend)
        assertEquals(ActivityKind.STOPPED, d.kind)
        assertNull(d.headingAt(1010.0))
        assertNull(d.skiing)
    }

    @Test fun badgeLinkAndPicture() {
        val b = ServerReply.founderBadge("""{"badges":[{"kind":"other"},{"kind":"founding_skier","title":"Founding Skier","days":1,
            "requiredDays":3,"activated":0,"requiredFriends":3,"remaining":10,"badge":null,"earnedOn":null,"limit":10000}]}""")
        assertEquals(3, b.requiredFriends)
        assertNull(b.badge)
        assertFails { ServerReply.founderBadge("""{"badges":[]}""") }
        val i = ServerReply.groupLink("""{"invite":{"id":"i","fromId":"me","expiresAt":9e9}}""", "g", now = 5.0)
        assertTrue(i.link)
        assertEquals(5.0, i.createdAt)
        assertFails { ServerReply.groupLink("{}", "g", 5.0) }
        assertEquals("https://x/y.jpg", ServerReply.me("""{"picture":"https://x/y.jpg"}""").picture)
        assertNull(ServerReply.country("""{"country":null}"""))
        assertEquals(49, ServerReply.latestBuild("""{"version":"1.0.9","build":49,"url":"https://x"}""")?.build)
        assertNull(ServerReply.latestBuild("""{"version":null}"""))
    }

    @Test fun failedCallsAreLoggedOnceInAWhileAndWithoutIds() {
        val calls = FailedCalls()
        val block = ServerApi.unblock("google:1234567890123456789012")
        val line = calls.failed(block, 503, "http_503", 10_000.0)
        assertEquals("/api/blocks/:id", line?.path)
        assertEquals("error", line?.level)
        assertNull(calls.failed(ServerApi.unblock("google:9"), 503, "http_503", 10_100.0))
        assertEquals("warn", calls.failed(block, 0, "offline", 10_100.0)?.level)
        assertNotNull(calls.failed(block, 503, "http_503", 10_700.0))
        assertEquals("/api/locations", ServerApi.locations(Coordinate(46.0, 10.0), "a").shape)
    }
}
