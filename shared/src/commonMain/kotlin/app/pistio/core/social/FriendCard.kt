package app.pistio.core.social

import app.pistio.core.activity.ActivityKind
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.map.LiftType
import app.pistio.core.map.MapWay
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.WayType
import app.pistio.core.routing.Route
import app.pistio.core.routing.RouteAdvice
import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.roundToInt

/** `blocked` in the server's replies (server/moderation.js). */
@Serializable
data class BlockedPeople(val blocked: List<RequestPerson>? = null)

/** [FriendCard.bond]. */
enum class Bond { FRIENDS, NOT_YET, ASKED, THEY_ASKED }

/** A big number with its small unit: "1.1" "KM". */
data class CardNumber(val value: String, val unit: String)

/**
 * The words of the friend card (the sheet a tap on a friend opens), shared so both apps say the same thing. Layout
 * follows the approved mockup (docs/design-system.md, "Friend card"): dark header with who, how far, where and
 * battery; the conversation; one-tap tiles and "Write your own"; GET TOGETHER; and a quiet "Report or block".
 */
object FriendCard {
    /** Messages shown before "Earlier messages". */
    const val SHOWN = 5

    /**
     * The message tiles, row by row (their places in [labels]): two side by side. A tile with a long word ("Meet at
     * Gschößwandhaus?") gets a row to itself, so the word isn't broken in the middle, and so does one left over.
     */
    fun tileRows(labels: List<String>): List<List<Int>> {
        val rows = mutableListOf<List<Int>>()
        val long = mutableListOf<Int>()
        var waiting: Int? = null
        labels.forEachIndexed { i, label ->
            if (label.split(' ').any { it.length > LONG_WORD }) { long += i; return@forEachIndexed }
            val first = waiting
            if (first == null) waiting = i else { rows += listOf(first, i); waiting = null }
        }
        waiting?.let { rows += listOf(it) }
        return (rows + long.map { listOf(it) })
    }

    /** Letters that fit on one line of half a small phone, next to the tile's icon. */
    private const val LONG_WORD = 11

    // The header.

    /**
     * "Live · 1 min ago" / "Last seen 25 min ago". "Last seen" is when their phone was last in touch: on a break
     * indoors that's [seenAt], long after the last fix. How old the position is, [placeLabel] and the map say.
     */
    fun kicker(updatedAt: Double, seenAt: Double?, now: Double, stale: Boolean, sp: Speech): String {
        fun ago(at: Double) = FriendLive.ago(max(0.0, now - at), sp)
        return if (stale) sp.texts.lastSeen(ago(max(updatedAt, seenAt ?: updatedAt))) else "Live · ${ago(updatedAt)}"
    }

    /** Their phone was in touch clearly after its last fix. */
    private fun inTouch(updatedAt: Double, seenAt: Double?) = seenAt != null && seenAt - updatedAt >= 60

    fun paused(sp: Speech) = sp.texts.locationPaused
    fun notSharing(sp: Speech) = sp.texts.notSharingLocationRightNow

    /**
     * Nothing live to show. A friend isn't sharing; someone I only share a group with may well be, but I see group
     * members' positions in group mode only, so the card says where I know them from instead.
     */
    fun nothingLive(id: String, graph: SocialGraph, now: Double, sp: Speech): String =
        if (graph.isFriend(id)) notSharing(sp)
        else graph.activeGroups(now).firstOrNull { id in it.memberIds }?.let { sp.texts.inLabelWithName(it.name) } ?: notSharing(sp)

    fun distance(m: Double, sp: Speech): CardNumber = when {
        m >= 9_950 -> CardNumber((m / 1000).roundToInt().toString(), "KM")
        m >= 950 -> CardNumber(((m / 100).roundToInt() / 10.0).toString().removeSuffix(".0").replace(".", sp.texts.decimalSeparator), "KM")
        else -> CardNumber((max(1, (m / 10).roundToInt()) * 10).toString(), "M")
    }
    fun away(sp: Speech) = sp.texts.away

    /** The slope or lift they're on, or what they're doing. */
    fun place(way: String?, activity: ActivityKind, sp: Speech): String = placeWords(way, activity, sp).uppercase()

    /** The same, not in capitals: "Red 77", "On a lift". */
    fun placeWords(way: String?, activity: ActivityKind, sp: Speech): String = way?.takeIf { it.isNotBlank() }?.let { wayWords(it, sp) } ?: when (activity) {
        ActivityKind.SKIING -> sp.texts.friendIsSkiing
        ActivityKind.LIFT -> sp.texts.onADragLift
        else -> sp.texts.standingStill
    }

    /**
     * A slope or lift as a friend's phone sent it ([MapWay.displayName], always English), in the reader's language:
     * "Red 77 Fortini" is "Roșie 77 Fortini". Anything else stays as it came.
     */
    fun wayWords(way: String, sp: Speech): String {
        if (sp.lang == Lang.EN) return way
        fun label(kind: String): String? = when {
            way.equals(kind, ignoreCase = true) -> ""
            way.startsWith("$kind ", ignoreCase = true) -> way.drop(kind.length + 1)
            else -> null
        }
        fun named(type: WayType, rest: String, colour: PisteDifficulty? = null, lift: LiftType? = null) =
            sp.shortName(MapWay("", type, difficulty = colour, liftType = lift, name = rest.ifEmpty { null }, geometry = emptyList()))
        for (d in PisteDifficulty.entries) {
            label(d.colorName)?.let { return named(WayType.PISTE, if (it == "slope") "" else it, colour = d) }
        }
        for (t in LiftType.entries) label(t.displayName)?.let { return named(WayType.LIFT, it, lift = t) }
        label("lift")?.let { return named(WayType.LIFT, it) }
        label("slope")?.let { return named(WayType.PISTE, it) }
        return way
    }

    /**
     * Under [place]: "skiing now", "on the lift", "stopped here". An old position says "last seen", or how old it is
     * ("1 h ago") when their phone was in touch since.
     */
    fun placeLabel(way: String?, activity: ActivityKind, updatedAt: Double, seenAt: Double?, now: Double, stale: Boolean, sp: Speech): String = when {
        stale && inTouch(updatedAt, seenAt) -> FriendLive.ago(now - updatedAt, sp)
        stale -> sp.texts.lastSeenLower
        way.isNullOrBlank() -> sp.texts.rightNow
        activity == ActivityKind.SKIING -> sp.texts.skiingNow
        activity == ActivityKind.LIFT -> sp.texts.onTheLift
        else -> sp.texts.stoppedHere
    }

    /** For screen readers: "Battery 64%". */
    fun batteryName(sp: Speech) = sp.texts.battery

    /** Under the battery: "battery", or its age when the reading is old. */
    fun batteryLabel(updatedAt: Double, now: Double, sp: Speech): String =
        if (BatteryGauge.isStale(updatedAt, now)) FriendLive.ago(now - updatedAt, sp) else sp.texts.batteryLower

    // Someone from a group who isn't my friend (yet).

    /** Where the two of us stand: a request I sent, one they sent, or neither. */
    fun bond(id: String, graph: SocialGraph, requests: FriendRequests): Bond = when {
        graph.isFriend(id) -> Bond.FRIENDS
        requests.incoming.any { it.from?.id == id } -> Bond.THEY_ASKED
        requests.outgoing.any { it.to?.id == id } -> Bond.ASKED
        else -> Bond.NOT_YET
    }
    fun addFriend(sp: Speech) = sp.texts.addFriend
    fun requestSent(sp: Speech) = sp.texts.requestSent
    fun acceptRequest(sp: Speech) = sp.texts.acceptFriendRequest

    // The conversation.

    fun earlier(sp: Speech) = sp.texts.earlierMessages
    fun writeYourOwn(sp: Speech) = sp.texts.writeYourOwn
    /** In the empty box: "Message Matei". */
    fun placeholder(name: String, sp: Speech) = FriendsSkiing.firstName(name).let { sp.texts.message(it) }
    fun send(sp: Speech) = sp.texts.send

    /** Before the first typed message (the stores ask for it): the rules, agreed once per phone. */
    fun rulesTitle(sp: Speech) = sp.texts.keepItFriendly
    fun rulesText(sp: Speech) = sp.texts.byWritingMessagesYouAgree
    fun rulesAgree(sp: Speech) = sp.texts.agree
    fun rulesRead(sp: Speech) = sp.texts.readTheTerms
    fun cancel(sp: Speech) = sp.texts.cancel

    // Get together.

    fun getTogether(sp: Speech) = sp.texts.toGetTogether.uppercase()
    fun takeMeThere(sp: Speech) = sp.texts.takeMeThere
    /** Under it: "≈ 9 min · 1 lift". */
    fun wayLine(route: Route, sp: Speech): String {
        val n = RouteAdvice.lifts(route)
        return RouteAdvice.about(route.duration) + when (n) { 0 -> ""; 1 -> " · 1 lift"; else -> sp.texts.liftsPart(n) }
    }
    fun showOnMap(sp: Speech) = sp.texts.showOnMap

    // Report or block.

    fun reportOrBlock(sp: Speech) = sp.texts.reportOrBlock
    fun report(sp: Speech) = sp.texts.reportMessages
    fun block(name: String, sp: Speech) = FriendsSkiing.firstName(name).let { sp.texts.block(it) }
    fun blockText(sp: Speech) = sp.texts.blockingEndsTheFriendshipNeither
    fun reportText(sp: Speech) = sp.texts.reportingSendsUsTheLast
    fun reported(sp: Speech) = sp.texts.reportedThanksWellReadIt
    fun blockedTitle(sp: Speech) = sp.texts.blocked
    fun unblock(sp: Speech) = sp.texts.unblock
    fun unblockNote(sp: Speech) = sp.texts.unblockingDoesntMakeYouFriends
    fun offline(sp: Speech) = sp.texts.couldntReachPistioTryAgain

    /** Is there something typed by [fromId], to me or in a group, that could be reported? */
    fun canReport(messages: List<QuickMessage>, fromId: String): Boolean = messages.any { it.isTyped && it.fromId == fromId }
}
