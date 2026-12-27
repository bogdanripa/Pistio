package app.pistio.core.community

import app.pistio.core.Coordinate
import app.pistio.core.i18n.Speech
import app.pistio.core.live.LiveBoard
import app.pistio.core.live.LoosePieces
import app.pistio.core.map.LiftType
import app.pistio.core.map.OperatingStatus
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.Provenance
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.map.PointOfInterest
import app.pistio.core.map.ToiletLevel
import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

@Serializable
enum class ContributionKind(val isTemporary: Boolean, /** Seconds without re-confirmation. */ val lifetime: Double) {
    // Permanent map facts
    NAME(false, Double.POSITIVE_INFINITY),
    NUMBER(false, Double.POSITIVE_INFINITY),
    DIFFICULTY(false, Double.POSITIVE_INFINITY),
    LIFT_TYPE(false, Double.POSITIVE_INFINITY),
    MISSING_CONNECTOR(false, Double.POSITIVE_INFINITY),
    /** A restaurant, bar or toilets the map doesn't have: a [MissingPlace]. */
    POINT_OF_INTEREST(false, Double.POSITIVE_INFINITY),
    /** How to recognise a lift or slope ("blue bubble"), spoken by voice guidance. */
    LANDMARK(false, Double.POSITIVE_INFINITY),
    /** At a hut: "slope level", "stairs" or "none". */
    TOILETS(false, Double.POSITIVE_INFINITY),
    /** Doesn't run any more, ever. Anyone who knows the place can say so, from anywhere (see [ClosedForGood]). */
    CLOSED_FOR_GOOD(false, Double.POSITIVE_INFINITY),
    /** A slope or lift the map puts at this spot and I don't see there; [Contribution.value]: the lift or slope I came from (see [MapFixes]). */
    NOT_HERE(false, Double.POSITIVE_INFINITY),
    /** One I see that the map doesn't have: a [MissingWay]. */
    MISSING_WAY(false, Double.POSITIVE_INFINITY),
    // Temporary conditions
    CLOSURE(true, 3 * 3600.0),
    LONG_QUEUE(true, 45 * 60.0),
    CROWDING(true, 45 * 60.0),
    ICY(true, 4 * 3600.0),
    HAZARD(true, 4 * 3600.0),
    ACCIDENT(true, 60 * 60.0),
    FOG(true, 2 * 3600.0),
    GREAT_SNOW(true, 4 * 3600.0),
    /** A wait measured automatically from a recorded track ([measuredSeconds]); see LiftQueueDetector. */
    QUEUE_TIME(true, 30 * 60.0);

    /** What it is, in the skier's language. */
    fun label(sp: Speech): String = when (this) {
        NAME -> sp.texts.nameLabel
        NUMBER -> sp.texts.number
        DIFFICULTY -> sp.texts.difficulty
        LIFT_TYPE -> sp.texts.liftType
        MISSING_CONNECTOR -> sp.texts.missingConnection
        POINT_OF_INTEREST -> sp.texts.restaurantMeetingPoint
        LANDMARK -> sp.texts.howToRecogniseIt
        TOILETS -> sp.texts.toilets
        CLOSED_FOR_GOOD -> sp.texts.closedForGood
        NOT_HERE -> sp.texts.notHere
        MISSING_WAY -> sp.texts.somethingMissing
        CLOSURE -> sp.texts.closed
        LONG_QUEUE -> sp.texts.longQueue
        CROWDING -> sp.texts.crowded
        ICY -> sp.texts.icy
        HAZARD -> sp.texts.hazard
        ACCIDENT -> sp.texts.accident
        FOG -> sp.texts.poorVisibility
        GREAT_SNOW -> sp.texts.greatSnow
        QUEUE_TIME -> sp.texts.queueTime
    }

    /** Low-stakes facts show after one report; a wrong one costs a walk, not a fall. */
    val appliesOnOneReport: Boolean get() = isTemporary || this == TOILETS

    /** Live, Waze-style conditions a skier reports with one tap. */
    val isLiveReport: Boolean get() = this in liveReports

    /** Goes to the server as this person's vote, and comes back as what everyone there says ([WayVote]). */
    val isShared: Boolean get() = isLiveReport || this == CLOSED_FOR_GOOD

    /** Changes my own map at once and nobody else's: nothing for others to confirm ([MapFixes], [MapPlaces]). */
    val isMine: Boolean get() = this == NOT_HERE || this == MISSING_WAY || this == POINT_OF_INTEREST

    companion object {
        /** One-tap live reports, most common first (the order of the report grid). */
        val liveReports = listOf(CROWDING, LONG_QUEUE, ACCIDENT, ICY, CLOSURE, FOG, GREAT_SNOW, HAZARD)
    }
}

/** Whether a person reported it or the app measured it (queue times from the track). */
@Serializable
enum class ReportSource { MANUAL, AUTO }

@Serializable
enum class ContributionStatus { PENDING, VERIFIED, REJECTED, EXPIRED }

/**
 * A community edit or report. Permanent facts change the catalog once verified; temporary
 * reports affect routing only while fresh, and always expire. Times are epoch seconds.
 */
@Serializable
data class Contribution(
    val id: String,
    val kind: ContributionKind,
    val resortId: String,
    val wayId: String?,
    val coordinate: Coordinate,
    /** "Fortini", "53", "intermediate", "15 min". */
    val value: String,
    val authorId: String,
    val createdAt: Double,
    val confirmations: Set<String>,
    val disputes: Set<String> = emptySet(),
    val status: ContributionStatus = ContributionStatus.PENDING,
    /** Reporter's GPS accuracy (m); poor fixes can be weighted down. */
    val reporterAccuracy: Double? = null,
    /** The hut or bar it is about, for facts about places rather than slopes. */
    val poiId: String? = null,
    val source: ReportSource = ReportSource.MANUAL,
    /** Measured value in seconds ([ContributionKind.QUEUE_TIME]: the wait). */
    val measuredSeconds: Double? = null,
    /** When the server accepted it; null while it waits in the local outbox. */
    val syncedAt: Double? = null,
    val evidence: WayEvidence? = null,
    val queuedVote: WayVote? = null,
    val voter: String? = null,
) {
    val expiresAt: Double? get() = if (kind.isTemporary) createdAt + kind.lifetime else null

    fun visibleReport(now: Double): Boolean = kind.isLiveReport && queuedVote?.vote != "withdraw" &&
        status != ContributionStatus.REJECTED && now < createdAt + kind.lifetime

    fun communityConfirmed(now: Double): Boolean = evidence?.let {
        val stands = visibleReport(now) || kind == ContributionKind.CLOSED_FOR_GOOD
        stands && queuedVote == null && it.confirmed && now < it.refreshAt &&
            it.confirmations - it.disputes >= (if (kind == ContributionKind.CLOSED_FOR_GOOD) maxOf(1, it.required) else maxOf(2, it.required))
    } == true

    /** Net support from distinct users. */
    val score: Int get() = (confirmations - disputes).size - (disputes - confirmations).size

    companion object {
        fun create(kind: ContributionKind, resortId: String, wayId: String?, coordinate: Coordinate, value: String,
                   authorId: String, now: Double, reporterAccuracy: Double? = null, poiId: String? = null) =
            Contribution(Uuid.random().toString(), kind, resortId, wayId, coordinate, value, authorId, now,
                confirmations = setOf(authorId), reporterAccuracy = reporterAccuracy, poiId = poiId)

        /**
         * A lift queue measured from the track, shared as live community data ("typical queue now at Spinale").
         * Pinned to the bottom station and timestamped at boarding, so it describes the line as it was then.
         */
        fun queueTime(queue: app.pistio.core.activity.LiftQueue, resortId: String, authorId: String,
                      reporterAccuracy: Double? = null): Contribution {
            val minutes = kotlin.math.round(queue.wait / 60).toInt()
            return create(ContributionKind.QUEUE_TIME, resortId, queue.liftId, queue.bottom, "$minutes min", authorId,
                queue.boardedAt, reporterAccuracy).copy(source = ReportSource.AUTO, measuredSeconds = queue.wait)
        }

        /** "The toilets at this hut are at slope level / down the stairs / there are none." */
        fun toilets(poi: PointOfInterest, level: ToiletLevel?, resortId: String, authorId: String, now: Double) =
            create(ContributionKind.TOILETS, resortId, null, poi.coordinate, toiletValue(level), authorId, now, poiId = poi.id)

        fun toiletValue(level: ToiletLevel?): String = when (level) {
            null -> "none"
            ToiletLevel.SLOPE_LEVEL -> "slope level"
            ToiletLevel.STAIRS -> "stairs"
            ToiletLevel.UNKNOWN -> "yes"
        }
    }
}

/** Validation rules, shared by the apps and (later) the server. */
data class ModerationPolicy(
    /** Independent confirmations before a permanent fact applies without a moderator. */
    val confirmationsForPermanent: Int = 3,
    /** Independent confirmations before a temporary report affects routing. */
    val confirmationsForTemporary: Int = 1,
    val disputesToReject: Int = 2,
) {
    fun evaluate(c: Contribution, now: Double): ContributionStatus {
        if (c.status == ContributionStatus.REJECTED) return ContributionStatus.REJECTED
        c.expiresAt?.let { if (now >= it) return ContributionStatus.EXPIRED }
        // Never promote a local report or trust a legacy VERIFIED flag for a community closure.
        if (c.kind == ContributionKind.CLOSED_FOR_GOOD || c.kind.isLiveReport && (c.kind == ContributionKind.CLOSURE || c.evidence != null || c.queuedVote != null)) {
            return if (c.communityConfirmed(now)) ContributionStatus.VERIFIED else ContributionStatus.PENDING
        }
        if ((c.disputes - c.confirmations).size >= disputesToReject && c.score <= 0) return ContributionStatus.REJECTED
        if (c.status == ContributionStatus.VERIFIED) return ContributionStatus.VERIFIED // moderator decision sticks
        val needed = if (c.kind.appliesOnOneReport) confirmationsForTemporary else confirmationsForPermanent
        return if (c.confirmations.size >= needed && c.score > 0) ContributionStatus.VERIFIED else ContributionStatus.PENDING
    }
}

/**
 * Applies verified permanent facts to the catalog. Unverified edits never touch the map, and
 * only what I added to my own map myself ([MapFixes]) adds routable geometry.
 */
fun ResortMap.applying(contributions: List<Contribution>, now: Double, policy: ModerationPolicy = ModerationPolicy()): ResortMap {
    // My own fixes: what I added first, so that "not here" can be said about it too.
    val mine = contributions.filter { it.resortId == id && it.kind.isMine }
    return MapFixes.cut(MapPlaces.add(MapFixes.add(this, mine), mine).corrected(contributions, now, policy), MapFixes.marks(mine))
}

private fun ResortMap.corrected(contributions: List<Contribution>, now: Double, policy: ModerationPolicy): ResortMap {
    val updated = ways.toMutableMap()
    val toiletReports = mutableListOf<Contribution>()
    for (c in contributions) {
        if (c.resortId == id && c.kind == ContributionKind.CLOSED_FOR_GOOD) {
            val way = updated[c.wayId]
            if (way != null && ClosedForGood.applies(c, now)) updated[way.id] = way.copy(status = OperatingStatus.CLOSED, closedForGood = true)
            continue
        }
        if (c.resortId != id || c.kind.isTemporary || policy.evaluate(c, now) != ContributionStatus.VERIFIED) continue
        if (c.kind == ContributionKind.TOILETS) { toiletReports += c; continue }
        val wid = c.wayId ?: continue
        val way = updated[wid] ?: continue
        val changed = when (c.kind) {
            ContributionKind.NAME -> way.copy(name = c.value)
            ContributionKind.NUMBER -> way.copy(ref = c.value)
            ContributionKind.LANDMARK -> way.copy(hint = c.value.trim().takeIf { it.isNotEmpty() })
            ContributionKind.DIFFICULTY ->
                if (way.type == WayType.PISTE) PisteDifficulty.parse(c.value)?.let { way.copy(difficulty = it) } else null
            ContributionKind.LIFT_TYPE ->
                if (way.type == WayType.LIFT) LiftType.fromOsm(c.value)?.let { way.copy(liftType = it) } else null
            else -> null
        } ?: continue
        val provenance = if (way.provenance == Provenance.OPEN_STREET_MAP || way.provenance == Provenance.INFERRED)
            Provenance.COMMUNITY else way.provenance
        updated[wid] = changed.copy(provenance = provenance)
    }
    if (toiletReports.isEmpty()) return copy(ways = updated).withSlopeColours()
    val pois = pointsOfInterest.map { poi ->
        val latest = toiletReports.filter { it.poiId == poi.id }.maxByOrNull { it.createdAt } ?: return@map poi
        when (latest.value.trim().lowercase()) {
            "none", "no" -> poi.copy(toilets = false, toiletLevel = ToiletLevel.UNKNOWN, toiletSource = Provenance.COMMUNITY)
            "slope level" -> poi.copy(toilets = true, toiletLevel = ToiletLevel.SLOPE_LEVEL, toiletSource = Provenance.COMMUNITY)
            "stairs" -> poi.copy(toilets = true, toiletLevel = ToiletLevel.STAIRS, toiletSource = Provenance.COMMUNITY)
            else -> poi.copy(toilets = true, toiletSource = Provenance.COMMUNITY)
        }
    }
    return copy(ways = updated, pointsOfInterest = pois).withSlopeColours()
}

/**
 * Folds active temporary reports into routing: verified closures avoid the way; queue reports add
 * their minutes. A "long queue" without minutes makes the router lean away from that lift by 10; that is only for
 * choosing a way, never shown as the lift's wait ([LiftWaits.estimate], [QueueTimes.estimate]).
 */
fun RoutingConditions.applying(contributions: List<Contribution>, policy: ModerationPolicy = ModerationPolicy()): RoutingConditions {
    val closed = closedWays.toMutableSet()
    val queues = queueDelay.toMutableMap()
    for (c in contributions) {
        if (!c.kind.isTemporary || policy.evaluate(c, now) != ContributionStatus.VERIFIED) continue
        val wid = c.wayId ?: continue
        when (c.kind) {
            ContributionKind.CLOSURE -> closed += wid
            ContributionKind.LONG_QUEUE -> {
                val minutes = c.value.filter { it.isDigit() }.toDoubleOrNull() ?: 10.0
                queues[wid] = maxOf(queues[wid] ?: 0.0, minutes * 60)
            }
            else -> {}
        }
    }
    // Measured waits: the typical one now, so one unlucky skier doesn't reroute everyone.
    for (wid in contributions.filter { it.kind == ContributionKind.QUEUE_TIME }.mapNotNull { it.wayId }.toSet()) {
        val estimate = QueueTimes.estimate(contributions, wid, now, policy) ?: continue
        queues[wid] = maxOf(queues[wid] ?: 0.0, estimate.seconds)
    }
    return copy(closedWays = closed, queueDelay = queues)
}

/**
 * The slopes and lifts to draw as closed today: closed on the map itself, by the resort ([board]), or by verified reports still standing.
 * Not the ones that only stopped for the evening: at night everything would be. The pieces of slope the resort's list
 * doesn't have follow the ones they join ([LoosePieces]).
 */
fun ResortMap.closedToday(contributions: List<Contribution>, now: Double, board: LiveBoard? = null): Set<String> {
    val here = board?.takeIf { it.area == id }
    val reports = contributions.filter { it.resortId == id && it.kind == ContributionKind.CLOSURE }
    val closed = closedWays + here?.closedWays(now).orEmpty() + RoutingConditions(now).applying(reports).closedWays
    if (here == null) return closed
    return closed + LoosePieces.closed(this, listed = here.items.flatMapTo(HashSet()) { it.ways }, closed = closed)
}

/** "Typical queue now": what the community's recent measurements and reports say about one lift. */
data class QueueEstimate(val liftId: String, val seconds: Double, val samples: Int, val latestAt: Double) {
    val minutes: Int get() = kotlin.math.round(seconds / 60).toInt()
}

object QueueTimes {
    /** How far back measurements count for "now". */
    const val WINDOW = 30 * 60.0

    /**
     * The median of measured waits for [liftId] boarded in the last [window] seconds. A "long queue" report counts
     * only with the minutes someone gave: on its own it says there's a queue, not how long, so no number is made up
     * from it. Null when nobody has measured anything lately.
     */
    fun estimate(contributions: List<Contribution>, liftId: String, now: Double,
                 policy: ModerationPolicy = ModerationPolicy(), window: Double = WINDOW): QueueEstimate? {
        val recent = contributions.filter {
            it.wayId == liftId && now - it.createdAt in 0.0..window &&
                (it.kind == ContributionKind.QUEUE_TIME || it.kind == ContributionKind.LONG_QUEUE) &&
                policy.evaluate(it, now) == ContributionStatus.VERIFIED
        }
        val waits = recent.mapNotNull { c ->
            (c.measuredSeconds ?: c.value.filter { it.isDigit() }.toDoubleOrNull()?.let { it * 60 })?.let { c to it }
        }
        val median = app.pistio.core.Median.of(waits.map { it.second }) ?: return null
        return QueueEstimate(liftId, median, waits.size, waits.maxOf { it.first.createdAt })
    }
}

/** Pinning a one-tap live report: to the lift or slope the skier is on, else just the spot. */
object LiveReports {
    /** Further than this from every lift and slope, a report is about the place, not a way. */
    const val PIN_DISTANCE = 60.0

    /** How old a fix may be, and how far from the nearest lift or slope (m), to still count as being at the resort. */
    const val ON_SITE_FIX_AGE = 30 * 60.0
    const val ON_SITE_DISTANCE = 1_500.0

    /**
     * My own GPS puts me at [map]'s resort: only then may I report, confirm or dispute there. Checked on the phone
     * when tapped, so it works offline and with location sharing off, and no position has to leave the phone.
     */
    fun onSite(map: ResortMap?, at: Coordinate?, fixTime: Double, now: Double): Boolean =
        map != null && at != null && now - fixTime <= ON_SITE_FIX_AGE && map.nearestWay(at, ON_SITE_DISTANCE) != null

    fun pin(map: ResortMap, at: Coordinate): app.pistio.core.map.MapWay? = map.nearestWay(at, PIN_DISTANCE)

    /** The other lifts and slopes a report made here could be about (m), and how many are offered. */
    const val CHOICE_DISTANCE = 150.0
    const val CHOICES = 3

    /** What else than [chosen] a report at [at] could be about, nearest first: where lifts and slopes meet, GPS can pick the wrong one. */
    fun others(map: ResortMap, at: Coordinate, chosen: app.pistio.core.map.MapWay?): List<app.pistio.core.map.MapWay> =
        map.waysNear(at, CHOICE_DISTANCE).filter { it.id != chosen?.id }.take(CHOICES)

    /** The report grid's order: at a lift, what happens at lifts comes first. */
    fun order(way: app.pistio.core.map.MapWay?): List<ContributionKind> =
        if (way?.isLift != true) ContributionKind.liveReports
        else listOf(ContributionKind.LONG_QUEUE, ContributionKind.CLOSURE).let { it + (ContributionKind.liveReports - it.toSet()) }

    /** The same report by the same person within this time is a double tap, not news (s). */
    const val REPEAT = 10 * 60.0

    /**
     * My own [kind] report about [wayId] (null: about a spot) from the last ten minutes: its tile stays ticked, also
     * after the sheet was closed, and it can be undone. Null once undone or old enough to report again.
     */
    fun mine(contributions: List<Contribution>, user: String, resortId: String?, wayId: String?, kind: ContributionKind, now: Double): Contribution? =
        contributions.lastOrNull {
            it.resortId == resortId && it.wayId == wayId && it.kind == kind && it.authorId == user &&
                now - it.createdAt < REPEAT && it.visibleReport(now)
        }

    /** My newest report about [wayId] from the last ten minutes, for the line under the tiles. */
    fun latestMine(contributions: List<Contribution>, user: String, resortId: String?, wayId: String?, now: Double): Contribution? =
        ContributionKind.liveReports.mapNotNull { mine(contributions, user, resortId, wayId, it, now) }.maxByOrNull { it.createdAt }

    /** Active warnings near [at], nearest first, including reports awaiting confirmation. */
    fun nearby(contributions: List<Contribution>, resortId: String?, at: Coordinate?, now: Double,
               radius: Double = 3_000.0, policy: ModerationPolicy = ModerationPolicy()): List<Contribution> =
        contributions.filter {
            it.resortId == resortId && it.visibleReport(now) &&
                (at == null || it.coordinate.distanceTo(at) <= radius)
        }.sortedWith(compareBy({ at?.let { a -> it.coordinate.distanceTo(a) } ?: 0.0 }, { -it.createdAt }))
}

/** In-memory set of contributions with the moderation workflow; serialise it with [app.pistio.core.PistioJson]. */
class ContributionBook(initial: List<Contribution> = emptyList(), val policy: ModerationPolicy = ModerationPolicy()) {
    private val items = initial.toMutableList()
    val diagnostics = ReportDiagnostics()

    val all: List<Contribution> get() = items.toList()

    fun forResort(resortId: String?): List<Contribution> = items.filter { it.resortId == resortId }

    fun pending(resortId: String?): List<Contribution> =
        forResort(resortId).filter { it.status == ContributionStatus.PENDING && !it.kind.isShared && !it.kind.isMine }.sortedByDescending { it.createdAt }

    fun activeReports(resortId: String?): List<Contribution> =
        forResort(resortId).filter { it.visibleReport(app.pistio.core.Time.now()) || (it.kind == ContributionKind.QUEUE_TIME && it.status == ContributionStatus.VERIFIED) }

    fun submit(c: Contribution, now: Double) {
        if (c.kind.isShared && c.wayId != null) {
            items.removeAll { it.resortId == c.resortId && it.wayId == c.wayId && it.kind == c.kind }
            items += c.withVote(c.authorId, "confirm", c.createdAt)
        } else items += c
        refresh(now)
    }

    private fun Contribution.withVote(user: String, action: String, at: Double): Contribution {
        if (wayId == null) return this
        return copy(voter = user, queuedVote = WayVote(resortId, wayId, kind, action, at),
            syncedAt = null, createdAt = if (action == "confirm") at else createdAt)
    }

    fun votes(area: String, user: String, now: Double): List<WayVote> =
        items.filter { it.voter == user }.mapNotNull { it.queuedVote }
            .filter { it.area == area && it.observedAt + it.kind.lifetime > now }.sortedBy { it.observedAt }

    // Rotate failed observations behind fresh edits. In particular, a rejected offline
    // confirmation must not block a withdrawal or another skier's fresh snapshot.
    private val retryAt = mutableMapOf<WayVote, Double>()

    fun nextVotes(area: String, user: String, now: Double): List<WayVote> {
        retryAt.keys.removeAll { it.observedAt + it.kind.lifetime <= now }
        return votes(area, user, now).filter { (retryAt[it] ?: 0.0) <= now }
            .sortedBy { retryAt[it] ?: 0.0 }.take(5)
    }

    fun retryLater(vote: WayVote, status: Int, now: Double) {
        retryAt[vote] = now + when (status) {
            400 -> vote.kind.lifetime
            403, 429 -> 120.0
            else -> 30.0
        }
    }

    /** Replace one resort atomically. Keep offline edits, including a newer tap during a request. */
    fun mergeReports(body: String, map: ResortMap, user: String, sent: WayVote?, now: Double, elapsedMs: Int = 0): Boolean {
        val snapshot = decodeWayReports(body)
        if (snapshot == null || snapshot.area != map.id) {
            diagnostics.failed(sent, 200, "bad_snapshot", elapsedMs)
            return false
        }
        if (sent != null) retryAt.remove(sent)
        val pending = votes(map.id, user, now).filterNot { it == sent }
        val fresh = snapshot.reports.mapNotNull { it.contribution(map, user, snapshot.required) }
            .filter { it.visibleReport(now) || it.kind == ContributionKind.CLOSED_FOR_GOOD }
            .filterNot { c -> pending.any { it.wayId == c.wayId && it.kind == c.kind } }
        val before = all
        items.removeAll { c ->
            c.resortId == map.id && c.kind.isShared && c.wayId != null &&
                (c.queuedVote == null || (c.voter == user && c.queuedVote !in pending))
        }
        items += fresh
        refresh(now)
        diagnostics.merged(sent, snapshot, before != items, elapsedMs)
        return before != items
    }

    /** Takes back a [ContributionKind.isMine] one: as if it was never said. */
    fun remove(id: String) { items.removeAll { it.id == id && it.kind.isMine } }

    /** The same one, with more known about it. */
    fun replace(c: Contribution, now: Double) = mutate(c.id, now) { c }

    fun confirm(id: String, user: String, now: Double) =
        mutate(id, now) {
            val changed = it.copy(confirmations = it.confirmations + user, disputes = it.disputes - user)
            if (it.kind.isShared) changed.withVote(user, "confirm", now) else changed
        }

    fun dispute(id: String, user: String, now: Double) =
        mutate(id, now) {
            val changed = it.copy(disputes = it.disputes + user, confirmations = it.confirmations - user)
            when {
                !it.kind.isShared -> changed
                it.wayId == null -> changed.copy(status = ContributionStatus.REJECTED)
                else -> changed.withVote(user, if (it.authorId == user) "withdraw" else "dispute", now)
            }
        }

    /** Takes back what [user] said about it, whichever it was. */
    fun withdraw(id: String, user: String, now: Double) =
        mutate(id, now) { it.copy(confirmations = it.confirmations - user, disputes = it.disputes - user).withVote(user, "withdraw", now) }

    /** What [user] said is closed for good at other ski areas than [area] and the server doesn't have yet: it goes from anywhere. */
    fun nextVotesElsewhere(area: String, user: String, now: Double): List<WayVote> =
        items.filter { it.voter == user && it.resortId != area }.mapNotNull { it.queuedVote }
            .filter { it.kind == ContributionKind.CLOSED_FOR_GOOD && (retryAt[it] ?: 0.0) <= now }.take(5)

    /** The server has [vote], about a ski area that isn't open now. */
    fun delivered(vote: WayVote, now: Double) {
        retryAt.remove(vote)
        items.removeAll { it.queuedVote == vote && vote.vote == "withdraw" }
        for (i in items.indices) if (items[i].queuedVote == vote) items[i] = items[i].copy(queuedVote = null, syncedAt = now)
    }

    fun moderate(id: String, approve: Boolean, now: Double) =
        mutate(id, now) { it.copy(status = if (approve) ContributionStatus.VERIFIED else ContributionStatus.REJECTED) }

    /** Re-evaluates statuses (expiry, thresholds). */
    fun refresh(now: Double) {
        for (i in items.indices) items[i] = items[i].copy(status = policy.evaluate(items[i], now))
    }

    private fun mutate(id: String, now: Double, change: (Contribution) -> Contribution) {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return
        items[i] = change(items[i])
        refresh(now)
    }
}
