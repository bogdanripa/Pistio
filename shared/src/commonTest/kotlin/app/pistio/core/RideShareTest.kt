package app.pistio.core

import app.pistio.core.i18n.Speech
import app.pistio.core.social.RideShare
import app.pistio.core.social.RideShareMemory
import app.pistio.core.social.RideShares
import app.pistio.core.social.RideSharesReply
import app.pistio.core.social.ShareDestination
import app.pistio.core.social.SharePerson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RideShareTest {
    private val t0 = 1_800_000_000.0
    private val bogdan = SharePerson("google:1", "Bogdan Ripa")
    private val graffer = ShareDestination(46.2465, 10.8530, "Rifugio Graffer", "poi")
    private fun share(id: String = "s1", ended: Boolean = false, following: Boolean = false) =
        RideShare(id, bogdan, graffer, "madonna-di-campiglio", t0, t0 + 1800, ended, following)

    @Test
    fun aNewShareIsOfferedAndNotifiedOnce() {
        val reply = RideSharesReply(listOf(share()))
        val first = RideShares.view(reply, RideShareMemory(), t0 + 10, null)
        assertEquals("s1", first.offer?.id)
        assertEquals(listOf("s1"), first.notify.map { it.id })
        // The next polls show the card but never notify again.
        val second = RideShares.view(reply, first.memory, t0 + 25, null)
        assertEquals("s1", second.offer?.id)
        assertTrue(second.notify.isEmpty())
        // Dismissed: no card either.
        val third = RideShares.view(reply, RideShares.dismiss(second.memory, "s1"), t0 + 40, null)
        assertNull(third.offer)
        assertTrue(third.notify.isEmpty())
    }

    @Test
    fun followingThenEnded() {
        val following = RideShares.view(RideSharesReply(listOf(share(following = true))), RideShareMemory(), t0 + 10, "s1")
        assertEquals("s1", following.following?.id)
        assertFalse(following.following!!.ended)
        assertNull(following.offer)
        // The sharer arrived: the server says ended.
        val ended = RideShares.view(RideSharesReply(listOf(share(ended = true, following = true))), following.memory, t0 + 600, "s1", following.following)
        assertTrue(ended.following!!.ended)
        // Gone from the list altogether (I left the area, or long ago): still shown as ended, not silently dropped.
        val gone = RideShares.view(RideSharesReply(), ended.memory, t0 + 3600, "s1", ended.following)
        assertTrue(gone.following!!.ended)
        // Past its 30 minutes, even if the sharer never ended it.
        val expired = RideShares.view(RideSharesReply(listOf(share(following = true))), RideShareMemory(), t0 + 1801, "s1")
        assertTrue(expired.following!!.ended)
        assertNull(expired.offer)
    }

    @Test
    fun theServerRemembersWhatIFollowAfterARestart() {
        val v = RideShares.view(RideSharesReply(listOf(share(following = true))), RideShareMemory(), t0 + 10, null)
        assertEquals("s1", v.following?.id)
        assertNull(v.offer)
        assertTrue(v.notify.isEmpty())
    }

    @Test
    fun mySharesEndWhenIStopArriveOrGoElsewhere() {
        val mine = share()
        assertFalse(RideShares.shouldEnd(mine, "Rifugio Graffer", arrived = false, now = t0 + 60))
        assertTrue(RideShares.shouldEnd(mine, null, arrived = false, now = t0 + 60))
        assertTrue(RideShares.shouldEnd(mine, "Rifugio Graffer", arrived = true, now = t0 + 60))
        assertTrue(RideShares.shouldEnd(mine, "Top of Spinale", arrived = false, now = t0 + 60))
        assertTrue(RideShares.shouldEnd(mine, "Rifugio Graffer", arrived = false, now = t0 + 1801))
    }

    @Test
    fun linesInBothLanguages() {
        val s = share()
        assertEquals("Bogdan is heading to Rifugio Graffer", RideShares.offerLine(s, Speech.EN))
        assertEquals("Bogdan merge spre Rifugio Graffer", RideShares.offerLine(s, Speech.RO))
        assertEquals("Following Bogdan → Rifugio Graffer", RideShares.followingLine(s, Speech.EN))
        assertEquals("Îl urmezi pe Bogdan → Rifugio Graffer", RideShares.followingLine(s, Speech.RO))
        assertEquals("Bogdan's ride to Rifugio Graffer ended", RideShares.endedLine(s, Speech.EN))
        val mine = s.copy(followers = listOf(SharePerson("a", "Ana"), SharePerson("m", "Mihai Pop")))
        assertEquals("Ana and Mihai follow you", RideShares.followersLine(mine, Speech.EN))
        assertEquals("Ana și Mihai te urmează", RideShares.followersLine(mine, Speech.RO))
    }

    @Test
    fun decodesTheServerReply() {
        val json = """{"shares":[{"id":"s1","owner":{"id":"google:1","name":"Bogdan"},"destination":{"lat":46.2465,"lon":10.853,"name":"Rifugio Graffer","kind":"poi"},
            "area":"madonna-di-campiglio","createdAt":1800000000,"endsAt":1800001800,"ended":false,"following":false,"followerCount":2}],
            "mine":null}"""
        val r = PistioJson.decodeRideShares(json)
        assertEquals("Rifugio Graffer", r.shares.single().destination.name)
        assertEquals(2, r.shares.single().followerCount)
        assertNull(r.mine)
        val one = PistioJson.decodeRideShare("""{"share":{"id":"s2","owner":{"id":"x","name":"Ana"},"destination":{"lat":1,"lon":2,"name":"Top"},"createdAt":1,"endsAt":2,"followers":[{"id":"y","name":"Mihai"}]}}""")
        assertEquals(listOf("Mihai"), one.followers.map { it.name })
        assertTrue(RideShares.isLocal(RideShares.local(bogdan, graffer, t0).id))
        assertFalse(RideShares.isLocal("0b7f-uuid"))
    }
}
