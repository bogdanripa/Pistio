package app.pistio.core.social

import app.pistio.core.Coordinate
import app.pistio.core.i18n.Speech
import kotlinx.serialization.Serializable

/**
 * Share a ride: "Bogdan is heading to Rifugio Graffer · Follow?"
 *
 * While navigating, a skier shares the destination with friends live at the same ski area (the server
 * applies the live-location rules). A friend who follows gets their own route and ETA there. The share
 * ends when the sharer arrives, stops navigating, or after 30 minutes; followers then see a quiet
 * "ended" line. One system notification per share at most, never spoken.
 *
 * Field names match the server's JSON (server/rideshare.js).
 */
@Serializable
data class ShareDestination(
    val lat: Double,
    val lon: Double,
    val name: String,
    /** "slope", "lift_bottom", "lift_top", "poi", "friend" or "place". */
    val kind: String? = null,
    /** The slope, lift or hut id, when there is one. */
    val ref: String? = null,
) {
    val coordinate: Coordinate get() = Coordinate(lat, lon)
}

@Serializable
data class SharePerson(val id: String, val name: String, val picture: String? = null) {
    val firstName: String get() = name.trim().split(" ").firstOrNull()?.takeIf { it.isNotEmpty() } ?: name
}

@Serializable
data class RideShare(
    val id: String,
    val owner: SharePerson,
    val destination: ShareDestination,
    val area: String? = null,
    val createdAt: Double,
    val endsAt: Double,
    val ended: Boolean = false,
    /** I follow it. */
    val following: Boolean = false,
    val followerCount: Int = 0,
    /** Only on my own share: who follows, oldest first. */
    val followers: List<SharePerson> = emptyList(),
) {
    fun isLive(now: Double): Boolean = !ended && now < endsAt
}

/** GET /api/shares: friends' shares I can follow (and the one I follow), and my own live share. */
@Serializable
data class RideSharesReply(val shares: List<RideShare> = emptyList(), val mine: RideShare? = null)

/** POST /api/shares, POST /api/shares/:id/follow. */
@Serializable
data class RideShareReply(val share: RideShare)

/** What the phone remembers across polls (and restarts): shares already notified, cards dismissed. */
@Serializable
data class RideShareMemory(val notified: List<String> = emptyList(), val dismissed: List<String> = emptyList())

/** What to show after a poll. */
data class RideShareView(
    /** A friend's live share I could follow: the card ("… is heading to … · Follow?"). */
    val offer: RideShare? = null,
    /** The share I follow; `ended` once the sharer arrived, stopped, or its time ran out. */
    val following: RideShare? = null,
    /** My own live share, with who follows. */
    val mine: RideShare? = null,
    /** Shares seen for the first time: one quiet system notification each, never again. */
    val notify: List<RideShare> = emptyList(),
    val memory: RideShareMemory = RideShareMemory(),
)

object RideShares {
    /** Shares made on this phone for screenshots and demos only: never sent to the server. */
    const val LOCAL_PREFIX = "debug:"

    fun isLocal(id: String): Boolean = id.startsWith(LOCAL_PREFIX)

    /** How many share ids to remember (notified / dismissed). */
    private const val MEMORY = 40

    /**
     * Folds a poll into what to show. [followingId] is the share I follow (kept by the app), [previous]
     * its last known copy: if it vanished from the list (ended long ago, or I left the area) it shows
     * as ended rather than disappearing without a word.
     */
    fun view(reply: RideSharesReply, memory: RideShareMemory, now: Double, followingId: String?, previous: RideShare? = null): RideShareView {
        val live = reply.shares.filter { it.isLive(now) }
        // The server remembers what I follow too (after an app restart the phone doesn't).
        val followingId = followingId ?: reply.shares.firstOrNull { it.following && it.isLive(now) }?.id
        val following = followingId?.let { id ->
            reply.shares.firstOrNull { it.id == id }?.let { if (it.isLive(now)) it else it.copy(ended = true) }
                ?: previous?.takeIf { it.id == id }?.copy(ended = true)
        }
        val offer = if (following != null && !following.ended) null
            else live.firstOrNull { it.id != followingId && !it.following && it.id !in memory.dismissed }
        val fresh = live.filter { it.id !in memory.notified && it.id != followingId && !it.following }
        val notified = (memory.notified + fresh.map { it.id }).takeLast(MEMORY)
        return RideShareView(offer, following, reply.mine?.takeIf { it.isLive(now) }, fresh,
            memory.copy(notified = notified))
    }

    fun dismiss(memory: RideShareMemory, id: String): RideShareMemory =
        memory.copy(dismissed = (memory.dismissed + id).distinct().takeLast(MEMORY))

    /**
     * Whether my share should end now: I stopped navigating, arrived, or I'm on the way somewhere else.
     * [navigatingTo] is the destination title I'm guided to (null when not navigating).
     */
    fun shouldEnd(mine: RideShare, navigatingTo: String?, arrived: Boolean, now: Double): Boolean =
        !mine.isLive(now) || navigatingTo == null || arrived || navigatingTo != mine.destination.name

    /** "Bogdan is heading to Rifugio Graffer" */
    fun offerLine(s: RideShare, sp: Speech): String = sp.t(
        "${s.owner.firstName} is heading to ${s.destination.name}",
        "${s.owner.firstName} merge spre ${s.destination.name}")

    fun followQuestion(sp: Speech): String = sp.t("Follow?", "Îl urmezi?")

    /** On the nav card and the watch: "Following Bogdan → Rifugio Graffer". */
    fun followingLine(s: RideShare, sp: Speech): String = sp.t(
        "Following ${s.owner.firstName} → ${s.destination.name}",
        "Îl urmezi pe ${s.owner.firstName} → ${s.destination.name}")

    /** Quiet, once the sharer arrived or stopped: "Bogdan's ride to Rifugio Graffer ended". */
    fun endedLine(s: RideShare, sp: Speech): String = sp.t(
        "${s.owner.firstName}'s ride to ${s.destination.name} ended",
        "Drumul lui ${s.owner.firstName} spre ${s.destination.name} s-a încheiat")

    /** The sharer's line under the avatars: "Ana and Mihai follow you" / "2 following". */
    fun followersLine(mine: RideShare, sp: Speech): String {
        val names = mine.followers.map { it.firstName }
        return when (names.size) {
            0 -> sp.t("Shared with friends here", "Partajat cu prietenii de aici")
            1 -> sp.t("${names[0]} follows you", "${names[0]} te urmează")
            2 -> sp.t("${names[0]} and ${names[1]} follow you", "${names[0]} și ${names[1]} te urmează")
            else -> sp.t("${names.size} friends follow you", "${names.size} prieteni te urmează")
        }
    }

    fun notificationTitle(s: RideShare, sp: Speech): String = offerLine(s, sp)

    fun notificationText(sp: Speech): String =
        sp.t("Tap to follow with your own route.", "Atinge ca să mergi și tu, pe drumul tău.")

    /** A made-up share from a friend, for screenshots (debug builds only; [isLocal], so never sent anywhere). */
    fun local(owner: SharePerson, destination: ShareDestination, now: Double): RideShare =
        RideShare("$LOCAL_PREFIX${owner.id}", owner, destination, createdAt = now, endsAt = now + 30 * 60)
}
