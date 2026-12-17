package app.pistio.core.community

import app.pistio.core.Coordinate
import app.pistio.core.map.LiftType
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
enum class ContributionKind(val label: String, val isTemporary: Boolean, /** Seconds without re-confirmation. */ val lifetime: Double) {
    // Permanent map facts
    NAME("Name", false, Double.POSITIVE_INFINITY),
    NUMBER("Number", false, Double.POSITIVE_INFINITY),
    DIFFICULTY("Difficulty", false, Double.POSITIVE_INFINITY),
    LIFT_TYPE("Lift type", false, Double.POSITIVE_INFINITY),
    MISSING_CONNECTOR("Missing connection", false, Double.POSITIVE_INFINITY),
    POINT_OF_INTEREST("Restaurant / meeting point", false, Double.POSITIVE_INFINITY),
    /** How to recognise a lift or slope ("blue bubble"), spoken by voice guidance. */
    LANDMARK("How to recognise it", false, Double.POSITIVE_INFINITY),
    /** At a hut: "slope level", "stairs" or "none". */
    TOILETS("Toilets", false, Double.POSITIVE_INFINITY),
    // Temporary conditions
    CLOSURE("Closed", true, 3 * 3600.0),
    LONG_QUEUE("Long queue", true, 45 * 60.0),
    CROWDING("Crowded", true, 45 * 60.0),
    ICY("Icy", true, 4 * 3600.0),
    HAZARD("Hazard", true, 4 * 3600.0);

    /** Low-stakes facts show after one report; a wrong one costs a walk, not a fall. */
    val appliesOnOneReport: Boolean get() = isTemporary || this == TOILETS

    companion object {
        val quickReports = listOf(CLOSURE, LONG_QUEUE, ICY, CROWDING, HAZARD)
    }
}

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
) {
    val expiresAt: Double? get() = if (kind.isTemporary) createdAt + kind.lifetime else null

    /** Net support from distinct users. */
    val score: Int get() = (confirmations - disputes).size - (disputes - confirmations).size

    companion object {
        fun create(kind: ContributionKind, resortId: String, wayId: String?, coordinate: Coordinate, value: String,
                   authorId: String, now: Double, reporterAccuracy: Double? = null, poiId: String? = null) =
            Contribution(Uuid.random().toString(), kind, resortId, wayId, coordinate, value, authorId, now,
                confirmations = setOf(authorId), reporterAccuracy = reporterAccuracy, poiId = poiId)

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
        c.expiresAt?.let { if (now > it) return ContributionStatus.EXPIRED }
        if ((c.disputes - c.confirmations).size >= disputesToReject && c.score <= 0) return ContributionStatus.REJECTED
        if (c.status == ContributionStatus.VERIFIED) return ContributionStatus.VERIFIED // moderator decision sticks
        val needed = if (c.kind.appliesOnOneReport) confirmationsForTemporary else confirmationsForPermanent
        return if (c.confirmations.size >= needed && c.score > 0) ContributionStatus.VERIFIED else ContributionStatus.PENDING
    }
}

/**
 * Applies verified permanent facts to the catalog. Unverified edits never touch the map, and
 * contributions never add routable geometry here — new connectors need moderator review.
 */
fun ResortMap.applying(contributions: List<Contribution>, now: Double, policy: ModerationPolicy = ModerationPolicy()): ResortMap {
    val updated = ways.toMutableMap()
    val toiletReports = mutableListOf<Contribution>()
    for (c in contributions) {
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
    if (toiletReports.isEmpty()) return copy(ways = updated)
    val pois = pointsOfInterest.map { poi ->
        val latest = toiletReports.filter { it.poiId == poi.id }.maxByOrNull { it.createdAt } ?: return@map poi
        when (latest.value.trim().lowercase()) {
            "none", "no" -> poi.copy(toilets = false, toiletLevel = ToiletLevel.UNKNOWN, toiletSource = Provenance.COMMUNITY)
            "slope level" -> poi.copy(toilets = true, toiletLevel = ToiletLevel.SLOPE_LEVEL, toiletSource = Provenance.COMMUNITY)
            "stairs" -> poi.copy(toilets = true, toiletLevel = ToiletLevel.STAIRS, toiletSource = Provenance.COMMUNITY)
            else -> poi.copy(toilets = true, toiletSource = Provenance.COMMUNITY)
        }
    }
    return copy(ways = updated, pointsOfInterest = pois)
}

/**
 * Folds active temporary reports into routing: verified closures avoid the way; queue reports add
 * their minutes (10 by default).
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
    return copy(closedWays = closed, queueDelay = queues)
}

/** In-memory set of contributions with the moderation workflow; serialise it with [app.pistio.core.PistioJson]. */
class ContributionBook(initial: List<Contribution> = emptyList(), val policy: ModerationPolicy = ModerationPolicy()) {
    private val items = initial.toMutableList()

    val all: List<Contribution> get() = items.toList()

    fun forResort(resortId: String?): List<Contribution> = items.filter { it.resortId == resortId }

    fun pending(resortId: String?): List<Contribution> =
        forResort(resortId).filter { it.status == ContributionStatus.PENDING }.sortedByDescending { it.createdAt }

    fun activeReports(resortId: String?): List<Contribution> =
        forResort(resortId).filter { it.kind.isTemporary && it.status == ContributionStatus.VERIFIED }

    fun submit(c: Contribution, now: Double) { items += c; refresh(now) }

    fun confirm(id: String, user: String, now: Double) =
        mutate(id, now) { it.copy(confirmations = it.confirmations + user, disputes = it.disputes - user) }

    fun dispute(id: String, user: String, now: Double) =
        mutate(id, now) { it.copy(disputes = it.disputes + user, confirmations = it.confirmations - user) }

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
