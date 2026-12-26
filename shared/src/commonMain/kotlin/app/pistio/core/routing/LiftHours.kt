package app.pistio.core.routing

import app.pistio.core.i18n.Speech
import app.pistio.core.live.LiveBoard
import app.pistio.core.map.DayHours
import app.pistio.core.map.MapWay
import app.pistio.core.map.OpeningHours
import app.pistio.core.map.Places
import app.pistio.core.map.ResortHours
import app.pistio.core.map.ResortMap
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime

/** Whose hours a lift's are, best first. */
enum class HoursSource(val key: String) {
    /** The lift's own: the resort's status page or site, else the map. */
    LIFT("lift"),
    /** The ski area's. */
    RESORT("resort"),
    /** What most lifts here do, going by the ones whose hours are mapped. */
    MOST_LIFTS("most_lifts"),
    /** Nobody has said: routes count on [LiftHours.TYPICAL_CLOSE]. */
    UNKNOWN("unknown"),
}

/** One day at a lift or ski area. [hours] null: closed all day, or not known when [source] is UNKNOWN. */
data class HoursToday(val hours: DayHours?, val source: HoursSource) {
    val closed: Boolean get() = hours == null && source != HoursSource.UNKNOWN
}

/** One lift's hours today on the resort page ("08:00–17:00", or "Closed"). [way]: its piece on our map, null when it isn't on it. */
data class HoursRow(val id: String, val name: String, val words: String, val way: String?)

/**
 * The opening and closing times of a ski area and of each of its lifts, for one day. A lift without its own hours
 * follows the ski area; an area nobody gave hours for follows its lifts; else they are unknown and said to be.
 */
class LiftHours private constructor(
    areaId: String,
    private val map: ResortMap?,
    private val date: LocalDate,
    private val zone: TimeZone,
    board: LiveBoard?,
) {
    /** What the resort's status page goes by, while it's good. */
    private val said = board?.takeIf { it.area == areaId }
    private val posted = said?.hours?.takeIf { date <= it.until }
    private val official = ResortHours.of(areaId)

    /** The whole ski area's hours today. */
    val resort: HoursToday by lazy {
        posted?.let { HoursToday(it.area, HoursSource.RESORT) } ?: today(official?.hours, HoursSource.RESORT) ?: mostLifts() ?: HoursToday(null, HoursSource.UNKNOWN)
    }

    /** Lifts that have hours of their own today. */
    private val own: Map<String, HoursToday> by lazy {
        map?.ways?.values.orEmpty().filter { it.isLift }.mapNotNull { w ->
            val named = official?.lifts?.let { l -> w.name?.let { l[Places.fold(it)] } }
            (posted?.lifts?.get(w.id)?.let { HoursToday(it, HoursSource.LIFT) } ?: today(named, HoursSource.LIFT) ?: today(map?.liftSchedules?.get(w.id), HoursSource.LIFT))?.let { w.id to it }
        }.toMap()
    }

    fun of(lift: MapWay): HoursToday = own[lift.id] ?: resort

    private fun today(schedule: OpeningHours?, source: HoursSource): HoursToday? = when (val d = schedule?.on(date)) {
        is OpeningHours.Day.Open -> HoursToday(d.hours, source)
        OpeningHours.Day.Closed -> HoursToday(null, source)
        OpeningHours.Day.Unknown, null -> null
    }

    /** The commonest opening and closing times (the earlier one on a tie), from at least [ENOUGH] lifts. */
    private fun mostLifts(): HoursToday? {
        val all = own.values.mapNotNull { it.hours }
        if (all.size < ENOUGH) return null
        fun common(v: List<Int>) = v.groupingBy { it }.eachCount().entries.sortedWith(compareBy({ -it.value }, { it.key })).first().key
        val opens = common(all.map { it.opens })
        val closes = common(all.map { it.closes })
        return if (opens < closes) HoursToday(DayHours(opens, closes), HoursSource.MOST_LIFTS) else null
    }

    private fun epoch(minutes: Int): Double = midnight + minutes * 60
    private val midnight: Double by lazy {
        // From noon, so a night when the clocks change doesn't shift the day.
        date.atStartOfDayIn(zone).epochSeconds.let { s ->
            val noon = Instant.fromEpochSeconds(s + 12 * 3600).toLocalDateTime(zone)
            s.toDouble() - ((noon.hour - 12) * 3600 + noon.minute * 60)
        }
    }

    /** Whether [lift] takes skiers at a moment, and if not, why. */
    sealed interface Boarding {
        /** After waiting [wait] seconds for it to open (0: it's running). */
        data class Yes(val wait: Double) : Boarding
        data class NotYet(val opens: DayHours) : Boarding
        /** [assumed]: nobody knows its hours, it's past the usual closing time. */
        data class Closed(val assumed: Boolean) : Boarding
    }

    fun boarding(lift: MapWay, at: Double): Boarding {
        val t = of(lift)
        if (t.source == HoursSource.UNKNOWN) return if (at > epoch(TYPICAL_CLOSE)) Boarding.Closed(assumed = true) else Boarding.Yes(0.0)
        val h = t.hours ?: return Boarding.Closed(assumed = false)
        if (at > epoch(h.closes)) return Boarding.Closed(assumed = false)
        // Valley lifts often open before the rest: "most lifts" isn't a reason to make anyone wait for this one.
        val early = if (t.source == HoursSource.MOST_LIFTS) 0.0 else epoch(h.opens) - at
        return if (early <= 0) Boarding.Yes(0.0) else if (early <= WORTH_WAITING) Boarding.Yes(early) else Boarding.NotYet(h)
    }

    /** The lift's line on its card. */
    fun liftLine(lift: MapWay, sp: Speech): String {
        val t = of(lift)
        val h = t.hours?.label
        return when {
            t.source == HoursSource.UNKNOWN -> sp.texts.liftHoursUnknown
            h == null -> sp.texts.liftClosedByTimetable
            t.source == HoursSource.LIFT -> sp.texts.liftHoursOwn(h)
            t.source == HoursSource.RESORT -> sp.texts.liftHoursResort(h)
            else -> sp.texts.liftHoursMost(h)
        }
    }

    /** The ski area's line, on its page. */
    fun resortLine(sp: Speech): String {
        val h = resort.hours?.label
        return when {
            resort.source == HoursSource.UNKNOWN -> sp.texts.liftHoursUnknown
            h == null -> sp.texts.liftClosedByTimetable
            resort.source == HoursSource.RESORT -> sp.texts.resortLiftsRun(h)
            else -> sp.texts.resortMostLiftsRun(h)
        }
    }

    /**
     * Every lift's hours, for the resort page: the lifts the resort lists, in its order; without a list, the map's by
     * name. A lift the resort closed today says so instead of its hours. Lifts nobody has hours for are left out.
     */
    fun rows(now: Double, sp: Speech): List<HoursRow> {
        fun words(t: HoursToday) = t.hours?.label ?: if (t.closed) sp.texts.boardClosed else null
        val listed = said?.items.orEmpty().filter { it.isLift }
        if (said != null && listed.isNotEmpty()) return listed.mapNotNull { i ->
            // Without the map, its hours come from the status page or by its name.
            val t = i.ways.firstNotNullOfOrNull { own[it] ?: posted?.lifts?.get(it)?.let { h -> HoursToday(h, HoursSource.LIFT) } }
                ?: today(official?.lifts?.get(Places.fold(i.name)), HoursSource.LIFT) ?: resort
            (if (said.isClosed(i, now)) said.words(i, now, sp) else words(t))?.let { HoursRow(i.id, i.name, it, i.ways.firstOrNull()) }
        }
        return map?.ways?.values.orEmpty().filter { it.isLift && it.isNamed && !it.closedForGood }.distinctBy { sp.shortName(it) }
            .mapNotNull { w -> words(of(w))?.let { HoursRow(w.id, sp.shortName(w), it, w.id) } }.sortedBy { it.name }
    }

    /** Lifts with hours of their own, for the logs. */
    val ownCount: Int get() = own.size

    companion object {
        /** Minutes after midnight. */
        const val TYPICAL_CLOSE = 16 * 60
        /** Mapped hours of this many lifts say something about the others. */
        const val ENOUGH = 3
        /** A lift opening within this long (s) is waited for; before that, the route is for when it opens. */
        const val WORTH_WAITING = 30 * 60.0

        /** [map]'s hours on the day [now] falls in, by this phone's clock. [board]: what the resort said last. */
        fun today(map: ResortMap, now: Double, board: LiveBoard? = null): LiftHours = today(map.id, map, now, TimeZone.currentSystemDefault(), board)

        /** Without its map (a resort page that hasn't loaded one), [areaId]'s own hours only. */
        fun today(areaId: String, map: ResortMap?, now: Double, board: LiveBoard? = null): LiftHours = today(areaId, map, now, TimeZone.currentSystemDefault(), board)

        fun today(areaId: String, map: ResortMap?, now: Double, zone: TimeZone, board: LiveBoard? = null): LiftHours =
            LiftHours(areaId, map, Instant.fromEpochMilliseconds((now * 1000).toLong()).toLocalDateTime(zone).date, zone, board)
    }
}
