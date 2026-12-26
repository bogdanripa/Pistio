package app.pistio.core

import app.pistio.core.social.Friend
import app.pistio.core.social.FriendRequest
import app.pistio.core.social.FriendRequests
import app.pistio.core.social.FriendSkiing
import app.pistio.core.social.RequestPerson
import app.pistio.core.social.SendRequestReply
import app.pistio.core.social.SkiMode
import app.pistio.core.social.SkiModeState
import app.pistio.core.social.SocialBook
import app.pistio.core.social.SocialGraph
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SocialBookTest {
    private val t = 1_797_000_000.0

    private class Saved {
        var graph: String? = null
        var requests: String? = null
        var days = emptySet<String>()
        var mode = SkiModeState()
        var modeSaves = 0
    }

    private val saved = Saved()
    /** What waits for the server, as the phone's upload queue keeps it. */
    private val waiting = mutableListOf<String>()
    private fun book(madeUp: FriendRequests? = null): SocialBook {
        lateinit var b: SocialBook
        b = SocialBook(saved.graph, saved.requests, saved.days, saved.mode, madeUp, { waiting.toList() }, { waiting += it }) {
            when (it) {
                SocialBook.Part.GRAPH -> saved.graph = b.graphJson
                SocialBook.Part.REQUESTS -> saved.requests = b.requestsJson
                SocialBook.Part.SEEN_DAYS -> saved.days = b.seenDays
                SocialBook.Part.MODE -> { saved.mode = b.mode; saved.modeSaves++ }
                SocialBook.Part.BLOCKED -> {}
            }
        }
        return b
    }

    private fun friend(id: String, via: String? = null) = """{"id":"$id","name":"$id","since":1${via?.let { ""","viaInvite":"$it"""" } ?: ""}}"""
    private fun social(vararg friends: String, incoming: String = "", blocked: String = "") =
        """{"friends":[${friends.joinToString(",")}],"groups":[{"id":"g","name":"Crew","ownerId":"me","memberIds":["me","ana","dan"],"createdAt":1,
            "members":[{"id":"dan","name":"Dan"}]}],"incoming":[$incoming],"outgoing":[],"blocked":[$blocked]}"""
    private val filip = """{"id":"r1","from":{"id":"filip","name":"Filip"},"createdAt":5}"""

    @Test
    fun aSyncIsKeptAcrossLaunches() {
        val b = book()
        assertNotNull(b.sync(social(friend("ana"), incoming = filip, blocked = """{"id":"x","name":"X"}"""), b.account))
        assertEquals(listOf("x"), b.blocked.map { it.id })
        val again = book()
        assertTrue(again.graph.isFriend("ana"))
        assertEquals(listOf("r1"), again.requests.incoming.map { it.id })
        assertEquals("Dan", again.person("dan")?.name)
        assertEquals("ana", again.person("ana")?.name)
        assertEquals(setOf("ana", "me", "dan"), again.linkedIds(t))
    }

    @Test
    fun someoneIRemovedStaysInOurGroup() {
        val b = book()
        b.sync(social(friend("ana")), b.account)
        val group = b.graph.groups.single()
        b.removeFriend("ana")
        assertFalse(b.graph.isFriend("ana"))
        assertEquals(group, b.graph.groups.single(), "the count and the faces stay as the server has them")
    }

    @Test
    fun theFirstSyncAnnouncesNobody() {
        val b = book()
        assertEquals(SocialBook.Synced(emptyList(), 0), b.sync(social(friend("ana"), incoming = filip), b.account))
        val next = assertNotNull(b.sync(social(friend("ana"), friend("bo", "i1"), friend("cy", "request"), incoming = filip), b.account))
        assertEquals(listOf("bo"), next.newFriends.map { it.id }, "cy's accepted request has its own message")
        assertEquals(0, next.newRequests)
    }

    @Test
    fun answersFromBeforeASignOutAreDropped() {
        val b = book()
        b.sync(social(friend("ana"), incoming = filip), b.account)
        b.choose("g", t)
        val before = b.account
        b.clear()
        assertNull(saved.graph)
        assertNull(saved.requests)
        assertEquals(SkiModeState(), saved.mode)
        assertNull(b.sync(social(friend("ana"), incoming = filip), before))
        b.reply(social(friend("ana"), incoming = filip), before)
        b.server(listOf(Friend("ana", "Ana", 1.0)), emptyList(), before)
        b.blockedReply(social(blocked = """{"id":"x","name":"X"}"""), before)
        b.sent(SendRequestReply("sent", FriendRequest("r2", to = RequestPerson("dan", "Dan"))), "{}", before)
        assertEquals(SocialGraph(), b.graph)
        assertEquals(FriendRequests(), b.requests)
        assertTrue(b.blocked.isEmpty())
        assertEquals(emptyList(), assertNotNull(b.sync(social(friend("bo", "i1")), b.account)).newFriends, "the next account's first sync")
    }

    @Test
    fun requestsICanAnswerCancelAndSend() {
        val b = book()
        b.sync(social(incoming = filip), b.account)
        b.answered(b.requests.incoming[0], accept = true)
        assertTrue(b.requests.incoming.isEmpty())
        val out = FriendRequest("r2", to = RequestPerson("dan", "Dan"))
        b.sent(SendRequestReply("sent", out), "{}", b.account)
        assertEquals(listOf(out), b.requests.outgoing)
        b.cancelled(out)
        assertTrue(b.requests.outgoing.isEmpty())
        b.sent(SendRequestReply("accepted"), social(friend("dan", "request")), b.account)
        assertTrue(b.graph.isFriend("dan"))
        waiting.clear()
        b.reply("""{"incoming":[$filip]}""", b.account)
        assertTrue(b.graph.isFriend("dan"), "a reply without friends leaves them alone")
        assertEquals(1, b.requests.incoming.size)
    }

    @Test
    fun anUnreadableAnswerChangesNothing() {
        val b = book()
        b.sync(social(friend("ana")), b.account)
        assertNull(b.sync("<html>", b.account))
        assertTrue(b.graph.isFriend("ana"))
    }

    @Test
    fun groupModeIsSavedNowAndThenWhileSkiing() {
        val b = book()
        b.sync(social(friend("ana")), b.account)
        b.skied(t)
        assertEquals(0, saved.modeSaves, "friends mode: nothing to save")
        b.choose("g", t)
        b.skied(t + 60)
        assertEquals(1, saved.modeSaves)
        b.skied(t + 700)
        assertEquals(t + 700, saved.mode.lastActiveAt)
        assertEquals("g", b.skiGroup(t + 700)?.id)
        b.skied(t + 700 + SkiMode.IDLE_RESET_S)
        assertNull(saved.mode.groupId)
        b.choose("g", t)
        b.leaveGroup("g", t)
        assertNull(b.mode.groupId)
        assertTrue(b.graph.groups.isEmpty())
    }

    @Test
    fun aGroupMadeOfflineWaitsForTheServer() {
        val b = book()
        b.createGroup("new", "Trip", "me", "Me", listOf("ana"), t)
        assertEquals(listOf("new"), b.pendingGroups.map { it.id })
        b.server(emptyList(), listOf(b.graph.groups[0].copy(pending = false)), b.account)
        assertNull(b.pendingGroup("new"))
        assertEquals(1, b.graph.groups.size)
    }

    @Test
    fun seenDaysStayFew() {
        val b = book()
        b.daysSeen((1..50).map { FriendSkiing("d$it", "f", "F") })
        assertEquals(50, saved.days.size)
        b.daysSeen(listOf(FriendSkiing("d51", "f", "F")))
        assertTrue(saved.days.isEmpty(), "none of them is on the server's list any more")
    }

    @Test
    fun madeUpRequestsAreNotReplacedOrSaved() {
        val b = book(FriendRequests(incoming = listOf(FriendRequest("fake"))))
        b.sync(social(incoming = filip), b.account)
        assertEquals(listOf("fake"), b.requests.incoming.map { it.id })
        b.answered(b.requests.incoming[0], accept = true)
        assertTrue(b.requests.incoming.isEmpty())
        assertNull(saved.requests)
    }

    @Test
    fun whatIDidStaysDoneUntilTheServerHearsIt() {
        val b = book()
        val said = social(friend("ana"), friend("bob"), incoming = filip)
        b.sync(said, b.account)
        b.removeFriend("ana")
        b.block(RequestPerson("bob", "Bob"))
        b.renameGroup("g", "Trip")
        b.removeMember("g", "dan")
        b.answered(b.requests.incoming[0], accept = true)
        assertEquals(5, waiting.size)
        // The server hasn't heard any of it.
        repeat(2) {
            assertTrue(b.graph.friends.isEmpty())
            assertEquals(listOf("bob"), b.blocked.map { it.id })
            assertEquals("Trip", b.graph.groups[0].name)
            assertEquals(listOf("me", "ana"), b.graph.groups[0].memberIds)
            assertTrue(b.requests.incoming.isEmpty())
            b.sync(said, b.account)
        }
        assertEquals("Filip", b.wentThrough(waiting.last(), ok = true))
        assertNull(b.wentThrough(waiting.last(), ok = false))
        assertNull(b.wentThrough(waiting.first(), ok = true))
        // It refused them: what it says is true again.
        waiting.clear()
        b.sync(said, b.account)
        assertEquals(listOf("ana", "bob"), b.graph.friends.map { it.id })
        assertTrue(b.blocked.isEmpty())
    }

    @Test
    fun nothingWaitsForAGroupTheServerDoesntHaveOrForDemos() {
        val b = book()
        b.sync(social(friend("ana")), b.account)
        b.createGroup("new", "Trip", "me", "Me", emptyList(), t)
        b.renameGroup("new", "Ski trip")
        b.addMembers("new", listOf("ana"))
        assertEquals("Ski trip" to listOf("me", "ana"), b.pendingGroup("new")!!.let { it.name to it.memberIds })
        b.leaveGroup("demo-group", t)
        b.block(RequestPerson("demo-x", "X"))
        assertEquals(listOf("demo-x"), b.blocked.map { it.id })
        assertTrue(b.nothingWaiting)
    }

    @Test
    fun signingOutForgetsTheBlocksToo() {
        val b = book()
        b.block(RequestPerson("bob", "Bob"))
        b.clear()
        assertTrue(b.blocked.isEmpty())
    }
}
