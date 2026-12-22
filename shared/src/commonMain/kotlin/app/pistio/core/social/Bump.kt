package app.pistio.core.social

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.uuid.Uuid

/**
 * Bump to add a friend (iPhone only, NameDrop-like): two iPhones with Pistio open, held top to top,
 * become friends. The phones find each other over the local network (MultipeerConnectivity, encrypted),
 * measure their distance with Ultra Wideband (Nearby Interaction), and only once they touch do they
 * swap who they are. The friendship itself is made by the server, from a short-lived invite, exactly
 * like an invite link: one phone registers an invite, the other accepts it.
 *
 * Phones without UWB (iPhone SE) fall back to: both on the Add Friend screen, and a bump (one jolt) felt
 * on both phones within [Bump.JOLT_WINDOW_S].
 *
 * Everything here is pure logic, shared so it can be unit-tested; the radios live in the iOS app.
 */
object Bump {
    /** Bump protocol version, in every message. A phone ignores messages from another major version. */
    const val VERSION = 1
    /** Bonjour service type for MultipeerConnectivity (≤15 chars): _pistio-bump._tcp / _udp. */
    const val SERVICE = "pistio-bump"

    /** UWB: the phones touch (top to top reads about 3 to 12 cm). */
    const val CLOSE_M = 0.12
    /** UWB: a bump is a movement, so the phones must have been at least this far apart just before... */
    const val FAR_M = 0.30
    /** ...within this many seconds. Two phones lying side by side on a table never bump. */
    const val APPROACH_S = 4.0
    /** A peer's hello counts when this phone also saw them closer than this, this recently. */
    const val AGREE_M = 0.30
    const val AGREE_S = 3.0
    /** The same two phones bump again only after this long (a bump is a few readings in a row). */
    const val COOLDOWN_S = 20.0

    /** No UWB: the two jolts (one per phone) at most this far apart, as each phone receives them. */
    const val JOLT_WINDOW_S = 1.5

    /** The invite behind a bump lives this long on the server. */
    const val INVITE_TTL_S = 300.0
    /** Battery: discovery stops after this long without a touch on the screen. */
    const val IDLE_S = 120.0
    /** At most this many phones connected at once (a full gondola stays cheap). */
    const val MAX_PEERS = 4
    /** "Add?" stays up this long; waiting for the other phone this long. */
    const val ASK_S = 60.0
    const val CONFIRM_WAIT_S = 45.0

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    fun encode(m: BumpMessage): String = json.encodeToString(BumpMessage.serializer(), m)

    /** Null for anything that isn't a bump message of this version. */
    fun decode(s: String): BumpMessage? {
        val m = runCatching { json.decodeFromString(BumpMessage.serializer(), s) }.getOrNull() ?: return null
        return if (m.v == VERSION && m.type in BumpMessage.TYPES) m else null
    }

    /** First message on a new connection: can I measure distance (UWB), and my Nearby Interaction token. */
    fun caps(uwb: Boolean, token: String?) = BumpMessage(BumpMessage.TYPE_CAPS, uwb = uwb, token = token)
    /** No-UWB fallback: I just felt a bump (sent without any identity). */
    fun jolt() = BumpMessage(BumpMessage.TYPE_JOLT)
    /** Sent only after a bump: who I am. */
    fun hello(id: String, name: String, picture: String?, addFriend: Boolean) =
        BumpMessage(BumpMessage.TYPE_HELLO, id = id, name = name, picture = picture, addFriend = addFriend)
    fun yes(invite: String?) = BumpMessage(BumpMessage.TYPE_YES, invite = invite)
    fun no() = BumpMessage(BumpMessage.TYPE_NO)
    fun done() = BumpMessage(BumpMessage.TYPE_DONE)

    /** The store reviewer and guests have demo friends: bump is off for them. */
    fun isDemo(userId: String): Boolean = userId.startsWith("review:") || userId.startsWith("guest-")

    /** Distance measured when both phones have UWB; the jolt fallback otherwise. */
    fun usesUwb(meUwb: Boolean, peerUwb: Boolean?): Boolean = meUwb && peerUwb == true

    /** No UWB: only between two phones that both have the Add Friend screen open. */
    fun joltAllowed(meOnAddFriend: Boolean): Boolean = meOnAddFriend

    /** Two jolts, each timed on this phone as it felt or received it, are one bump. */
    fun joltsMatch(mine: Double?, theirs: Double?): Boolean =
        mine != null && theirs != null && kotlin.math.abs(mine - theirs) <= JOLT_WINDOW_S

    /** Only the phone with the larger id registers an invite; the other accepts it (one server call each). */
    fun registersInvite(meId: String, peerId: String): Boolean = meId > peerId

    /** Swift sees it as `doNewInviteId` (Objective-C keeps names that start with "new" for itself). */
    fun newInviteId(): String = Uuid.random().toString()
    fun inviteExpiry(now: Double): Double = now + INVITE_TTL_S
}

/** One message between two phones over the encrypted local connection (JSON). */
@Serializable
data class BumpMessage(
    val type: String,
    val v: Int = Bump.VERSION,
    /** caps: Nearby Interaction discovery token, base64. */
    val token: String? = null,
    val uwb: Boolean? = null,
    /** hello: the Pistio user id, name and picture (as friends would see them). */
    val id: String? = null,
    val name: String? = null,
    val picture: String? = null,
    /** hello: the sender has the Add Friend screen open (then both auto-confirm). */
    val addFriend: Boolean? = null,
    /** yes: the invite id to accept (only from the phone that registers it). */
    val invite: String? = null,
) {
    companion object {
        const val TYPE_CAPS = "caps"
        const val TYPE_JOLT = "jolt"
        const val TYPE_HELLO = "hello"
        const val TYPE_YES = "yes"
        const val TYPE_NO = "no"
        const val TYPE_DONE = "done"
        val TYPES = setOf(TYPE_CAPS, TYPE_JOLT, TYPE_HELLO, TYPE_YES, TYPE_NO, TYPE_DONE)
    }
}

/** UWB distance readings from one peer, in seconds and metres: tells when the two phones bumped. */
class BumpProximity {
    private val readings = ArrayDeque<Pair<Double, Double>>()
    private var lastBump = -1e18

    /** A new reading. True when this one is the bump: close now, apart a moment ago, not just bumped. */
    fun feed(distanceM: Double, at: Double): Boolean {
        readings.addLast(at to distanceM)
        while (readings.isNotEmpty() && at - readings.first().first > Bump.APPROACH_S) readings.removeFirst()
        if (distanceM < 0 || distanceM > Bump.CLOSE_M) return false
        if (at - lastBump < Bump.COOLDOWN_S) return false
        if (readings.none { it.second >= Bump.FAR_M }) return false
        lastBump = at
        return true
    }

    /** This phone also saw the other one close, recently: their hello is believable. */
    fun agrees(at: Double): Boolean = readings.any { at - it.first <= Bump.AGREE_S && it.second in 0.0..Bump.AGREE_M }
}

enum class BumpDecision {
    /** Show "Add Anca?" (one tap). */
    ASK,
    /** Both phones are on the Add Friend screen: no question, straight to friends. */
    AUTO_ACCEPT,
    /** Already friends: nothing happens (same as shake). */
    IGNORE_EXISTING,
    IGNORE_SELF,
    IGNORE_DEMO,
    IGNORE_BAD,
}

enum class BumpStep {
    /** Waiting for my tap or theirs. */
    WAIT,
    /** Both said yes and I make the friendship: accept [BumpHandshake.inviteToAccept] on the server. */
    ACCEPT,
    /** Both said yes and the other phone makes it: wait for their "done". */
    AWAIT_DONE,
    DECLINED,
    FRIENDS,
}

/**
 * One bump between this phone and one other, after the touch: hello both ways, each side confirms (or
 * auto-confirms), then exactly one phone makes the friendship and tells the other.
 */
class BumpHandshake(
    val meId: String,
    val meOnAddFriend: Boolean,
    private val friendIds: Set<String>,
) {
    var peer: BumpMessage? = null
        private set
    var decision: BumpDecision? = null
        private set
    var confirmed = false
        private set
    var theirYes = false
        private set
    var theirInvite: String? = null
        private set
    private var declined = false
    private var done = false

    val peerId: String? get() = peer?.id

    fun hello(h: BumpMessage): BumpDecision {
        val id = h.id
        val d = when {
            h.type != BumpMessage.TYPE_HELLO || id.isNullOrBlank() -> BumpDecision.IGNORE_BAD
            id == meId -> BumpDecision.IGNORE_SELF
            Bump.isDemo(meId) || Bump.isDemo(id) -> BumpDecision.IGNORE_DEMO
            id in friendIds -> BumpDecision.IGNORE_EXISTING
            meOnAddFriend && h.addFriend == true -> BumpDecision.AUTO_ACCEPT
            else -> BumpDecision.ASK
        }
        decision = d
        if (d == BumpDecision.ASK || d == BumpDecision.AUTO_ACCEPT) peer = h
        return d
    }

    /** Whether this phone registers an invite before saying yes (the other accepts it). */
    val registersInvite: Boolean get() = peerId?.let { Bump.registersInvite(meId, it) } ?: false

    /** I tapped Add (or auto-confirmed). */
    fun confirm(): BumpStep {
        confirmed = true
        return step()
    }

    /** I tapped Not now. */
    fun decline(): BumpStep {
        declined = true
        return step()
    }

    fun receive(m: BumpMessage): BumpStep {
        when (m.type) {
            BumpMessage.TYPE_YES -> { theirYes = true; theirInvite = m.invite ?: theirInvite }
            BumpMessage.TYPE_NO -> declined = true
            BumpMessage.TYPE_DONE -> done = true
        }
        return step()
    }

    /** The server made us friends (I accepted their invite). */
    fun accepted(): BumpStep {
        done = true
        return step()
    }

    fun step(): BumpStep {
        val id = peerId
        return when {
            done -> BumpStep.FRIENDS
            declined -> BumpStep.DECLINED
            id == null || !confirmed || !theirYes -> BumpStep.WAIT
            !Bump.registersInvite(meId, id) -> if (theirInvite != null) BumpStep.ACCEPT else BumpStep.WAIT
            else -> BumpStep.AWAIT_DONE
        }
    }

    /** The other phone's invite, when this phone is the one to make the friendship. */
    val inviteToAccept: String? get() = if (step() == BumpStep.ACCEPT) theirInvite else null
}
