package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.i18n.Lang
import app.pistio.core.social.FriendRequest
import app.pistio.core.social.FriendRequestPrompt
import app.pistio.core.social.FriendRequests
import app.pistio.core.social.RequestPerson
import app.pistio.core.social.SendRequestReply
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FriendRequestTest {
    private val bogdan = RequestPerson("google:b", "Bogdan")
    private val ana = RequestPerson("google:a", "Ana")
    private val reqs = FriendRequests(incoming = listOf(FriendRequest("r2", from = ana, createdAt = 20.0), FriendRequest("r1", from = bogdan, createdAt = 10.0)))

    @Test fun decodesTheServerSocialReply() {
        val s = """{"friends":[],"groups":[],"incoming":[{"id":"r1","from":{"id":"google:b","name":"Bogdan"},"createdAt":1.5}],
            "outgoing":[{"id":"r9","to":{"id":"apple:s","name":"Sergiu","picture":"/api/photos/x"},"createdAt":2}]}"""
        val r = PistioJson.decodeFriendRequests(s)
        assertEquals("Bogdan", r.incoming.single().other?.name)
        assertEquals("Sergiu", r.outgoing.single().to?.name)
        // Older servers: no requests at all.
        assertTrue(PistioJson.decodeFriendRequests("""{"friends":[],"groups":[]}""").isEmpty)
        assertEquals(r, PistioJson.decodeFriendRequests(PistioJson.encodeFriendRequests(r)))
        assertEquals("sent", PistioJson.decodeSendRequest("""{"status":"sent","request":{"id":"r","to":{"id":"x","name":"Dan"},"createdAt":1}}""").status)
        assertEquals("Dan", PistioJson.decodeNearbyPeople("""{"people":[{"id":"x","name":"Dan","requested":true}]}""").single().name)
    }

    @Test fun notChattyWhileSkiing() {
        // Not recording: right away, oldest first.
        assertEquals("r1", FriendRequestPrompt.next(reqs, emptySet(), recording = false, paused = false, activity = null)?.id)
        // Mid-run or on a lift: wait.
        assertNull(FriendRequestPrompt.next(reqs, emptySet(), recording = true, paused = false, activity = ActivityKind.SKIING))
        assertNull(FriendRequestPrompt.next(reqs, emptySet(), recording = true, paused = false, activity = ActivityKind.LIFT))
        assertNull(FriendRequestPrompt.next(reqs, emptySet(), recording = true, paused = false, activity = null))
        // At the next stop, or paused.
        assertEquals("r1", FriendRequestPrompt.next(reqs, emptySet(), recording = true, paused = false, activity = ActivityKind.STOPPED)?.id)
        assertEquals("r1", FriendRequestPrompt.next(reqs, emptySet(), recording = true, paused = true, activity = ActivityKind.SKIING)?.id)
        // "Later" skips it until the app comes back to the front.
        assertEquals("r2", FriendRequestPrompt.next(reqs, setOf("r1"), recording = false, paused = false, activity = null)?.id)
        assertNull(FriendRequestPrompt.next(reqs, setOf("r1", "r2"), recording = false, paused = false, activity = null))
    }

    @Test fun wordsInBothLanguages() {
        assertEquals("Bogdan wants to be your friend", FriendRequestPrompt.title("Bogdan", Lang.EN))
        assertEquals("Bogdan vrea să fie prietenul tău", FriendRequestPrompt.title("Bogdan", Lang.RO))
        assertEquals("Acceptă", FriendRequestPrompt.accept(Lang.RO))
        assertEquals("Refuză", FriendRequestPrompt.decline(Lang.RO))
        assertEquals("Waiting for Sergiu", FriendRequestPrompt.waiting("Sergiu", Lang.EN))
        assertTrue(FriendRequestPrompt.sendResult(SendRequestReply("no_match"), "x@y.com", Lang.EN).contains("invite link"))
        assertTrue(FriendRequestPrompt.sendResult(SendRequestReply("sent", FriendRequest("r", to = ana)), "", Lang.EN).contains("Ana"))
    }

    @Test fun acceptedNoticeWaitsForAStop() {
        val r = PistioJson.decodeFriendRequests("""{"accepted":[{"id":"r9","to":{"id":"apple:s","name":"Sergiu"},"createdAt":5}]}""")
        assertEquals("r9", FriendRequestPrompt.nextAccepted(r, recording = false, paused = false, activity = null)?.id)
        assertNull(FriendRequestPrompt.nextAccepted(r, recording = true, paused = false, activity = ActivityKind.SKIING))
        assertEquals("r9", FriendRequestPrompt.nextAccepted(r, recording = true, paused = false, activity = ActivityKind.STOPPED)?.id)
        assertNull(FriendRequestPrompt.nextAccepted(r.withoutAccepted("r9"), recording = false, paused = false, activity = null))
        assertEquals("Sergiu accepted your friend request", FriendRequestPrompt.acceptedTitle("Sergiu", Lang.EN))
        assertEquals("Sergiu a acceptat cererea ta de prietenie", FriendRequestPrompt.acceptedTitle("Sergiu", Lang.RO))
        assertEquals(FriendRequestPrompt.acceptedTitle("Sergiu", Lang.RO), FriendRequestPrompt.pushTitle("friend_accepted", "Sergiu", Lang.RO))
    }

    @Test fun emailOrName() {
        assertTrue(FriendRequestPrompt.looksLikeEmail(" sergiu@example.com "))
        assertFalse(FriendRequestPrompt.looksLikeEmail("Sergiu"))
        assertFalse(FriendRequestPrompt.looksLikeEmail("a@b"))
        assertFalse(FriendRequestPrompt.looksLikeEmail("a b@c.com"))
    }

    @Test fun pendingListUpdates() {
        val out = FriendRequests().withOutgoing(FriendRequest("r1", to = ana)).withOutgoing(FriendRequest("r2", to = ana))
        assertEquals(listOf("r2"), out.outgoing.map { it.id })
        assertTrue(out.withoutOutgoing("r2").isEmpty)
        assertEquals(listOf("r2"), reqs.withoutIncoming("r1").incoming.map { it.id })
    }

    @Test
    fun friendsStartingTheirDay() {
        val reply = """{"friends":[],"incoming":[],"skiing":[{"id":"7","friendId":"g:f","name":"Filip","areaName":"Madonna di Campiglio","at":2},
            {"id":"8","friendId":"g:d","name":"Daniel","at":3}]}"""
        val r = app.pistio.core.PistioJson.decodeFriendRequests(reply)
        assertEquals(2, r.skiing.size)
        val all = app.pistio.core.social.FriendDayStart.toShow(r, emptySet(), recording = false, paused = false, activity = null)
        assertEquals("Filip and Daniel are skiing at Madonna di Campiglio", app.pistio.core.social.FriendDayStart.title(all, app.pistio.core.i18n.Lang.EN))
        assertEquals("Filip și Daniel schiază la Madonna di Campiglio", app.pistio.core.social.FriendDayStart.title(all, app.pistio.core.i18n.Lang.RO))
        val one = app.pistio.core.social.FriendDayStart.toShow(r, setOf("8"), recording = false, paused = false, activity = null)
        assertEquals("Filip started skiing at Madonna di Campiglio", app.pistio.core.social.FriendDayStart.title(one, app.pistio.core.i18n.Lang.EN))
        assertEquals("Filip a început ziua de schi la Madonna di Campiglio", app.pistio.core.social.FriendDayStart.title(one, app.pistio.core.i18n.Lang.RO))
        // Not mid-run: it waits for a stop.
        assertTrue(app.pistio.core.social.FriendDayStart.toShow(r, emptySet(), recording = true, paused = false,
            activity = app.pistio.core.activity.ActivityKind.SKIING).isEmpty())
        assertEquals(2, app.pistio.core.social.FriendDayStart.toShow(r, emptySet(), recording = true, paused = false,
            activity = app.pistio.core.activity.ActivityKind.STOPPED).size)
    }
}
