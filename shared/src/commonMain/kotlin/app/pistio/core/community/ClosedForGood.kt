package app.pistio.core.community

import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay
import app.pistio.core.map.ResortMap

/** The "Closed for good?" part of the slope card, ready to draw. A null button isn't there. */
data class ClosedForGoodCard(
    val title: String,
    val text: String,
    /** "It's closed". */
    val closed: String?,
    /** "It still runs". */
    val runs: String?,
    val undo: String?,
    /** It's off my map. */
    val off: Boolean,
)

/** What someone answers on the card. */
enum class ClosedAnswer { CLOSED, RUNS, UNDO }

/**
 * "This lift hasn't run for years." Unlike a live report, it's something people know, so anyone can say it from
 * anywhere. For whoever says it, it goes off their map and routes at once; for everyone else once the server says
 * enough people agree (community.js). The team checks each one and takes it out of the map itself (closedways.js).
 */
object ClosedForGood {
    /** What's said about [way], by me or others. */
    fun about(way: MapWay, all: List<Contribution>): Contribution? =
        all.lastOrNull { it.kind == ContributionKind.CLOSED_FOR_GOOD && it.wayId == way.id && it.queuedVote?.vote != "withdraw" }

    /**
     * Whether [c] takes its way off my map: what I said counts first, then what enough others say. On a phone,
     * confirmations and disputes only ever hold its own user.
     */
    fun applies(c: Contribution, now: Double): Boolean =
        c.queuedVote?.vote != "withdraw" && c.disputes.isEmpty() && (c.confirmations.isNotEmpty() || c.communityConfirmed(now))

    fun card(way: MapWay, all: List<Contribution>, online: Boolean, now: Double, sp: Speech): ClosedForGoodCard {
        val t = sp.texts
        val c = about(way, all) ?: return ClosedForGoodCard(t.closedForGoodAsk, t.closedForGoodInvite, t.itsClosed, null, null, false)
        val say = c.evidence?.confirmations ?: 0
        return when {
            c.disputes.isNotEmpty() -> ClosedForGoodCard(t.closedForGoodAsk, t.youSaidItRuns, null, null, t.undo, false)
            c.confirmations.isNotEmpty() -> ClosedForGoodCard(t.closedForGood, t.offYourMap + " " + when {
                c.queuedVote != null -> if (online) t.savedOthersSeeItOnce else t.savedOfflineWellSendIt
                c.communityConfirmed(now) -> t.offEveryonesMap
                else -> t.offForEveryoneOnce
            }, null, null, t.undo, true)
            c.communityConfirmed(now) -> ClosedForGoodCard(t.closedForGood, t.closedForGoodAgreed(say), null, t.itStillRuns, null, true)
            else -> ClosedForGoodCard(t.closedForGoodAsk, t.closedForGoodSaid(say), t.itsClosed, t.itStillRuns, null, false)
        }
    }

    /** [answer] from [user] about [way], and about the other pieces of the same slope ([ResortMap.slopePieces]). */
    fun say(answer: ClosedAnswer, way: MapWay, map: ResortMap, book: ContributionBook, user: String, now: Double) {
        for (piece in map.slopePieces(way)) {
            val said = about(piece, book.forResort(map.id))
            when (answer) {
                ClosedAnswer.CLOSED -> if (said != null) book.confirm(said.id, user, now) else book.submit(report(piece, map.id, user, now), now)
                ClosedAnswer.RUNS -> if (said != null) book.dispute(said.id, user, now)
                ClosedAnswer.UNDO -> if (said != null && user in said.confirmations + said.disputes) book.withdraw(said.id, user, now)
            }
        }
    }

    /** What I say about [way] now. The spot is the way's own: where I am doesn't matter, and isn't noted. */
    fun report(way: MapWay, resortId: String, user: String, now: Double): Contribution =
        Contribution.create(ContributionKind.CLOSED_FOR_GOOD, resortId, way.id, way.geometry[way.geometry.size / 2], "", user, now)
}
