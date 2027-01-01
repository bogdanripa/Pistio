package app.pistio.core.routing

import app.pistio.core.Coordinate
import app.pistio.core.i18n.Speech
import app.pistio.core.map.LIFT_SECTION
import app.pistio.core.map.LiftType
import app.pistio.core.map.MapWay
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.WayType

/** What a skier does on one leg of the itinerary. */
enum class LegKind { RIDE, SKI, WALK }

/**
 * One line of the itinerary as people read it: "Take gondola 37 Spinale", "Ski blue/red 73 Spinale".
 * Every lift and every named run is its own line; short walks and unnamed bits are folded into the run next to them
 * (its distance and time with them), a long walk ([Itinerary.LONG_WALK]) is a line too. An unnamed run with nothing to fold into says where it leads.
 * The turn-by-turn [RouteStep]s stay untouched underneath (guidance still announces every junction).
 */
data class ItineraryLeg(
    val kind: LegKind,
    val title: String,
    /** The run a ski leg follows ("73 Spinale"); empty for lifts. */
    val via: List<String>,
    val distance: Double,
    val duration: Double,
    /** Indices into [Route.geometry]. */
    val startIndex: Int,
    val endIndex: Int,
    /** The hardest colour on a ski leg (its colour chip). */
    val difficulty: PisteDifficulty?,
    val liftType: LiftType?,
    val steps: List<RouteStep>,
) {
    /** Lifts: the expected wait before boarding (s), included in [duration]. */
    val wait: Double get() = steps.sumOf { it.wait }
    /** Lifts: [wait] is what skiers there are measuring now. */
    val liveWait: Boolean get() = steps.any { it.liveWait }

    /** Lifts: where [wait] comes from ([WaitSource.key]). */
    val waitSource: String get() = steps.firstOrNull { it.waitSource.isNotEmpty() }?.waitSource ?: ""
    /** Lifts: when the skier reaches the lift (epoch s). */
    val waitAt: Double get() = steps.firstOrNull { it.waitSource.isNotEmpty() }?.waitAt ?: 0.0

    /**
     * "~6 min wait · live · ride 6 min", "~8 min wait · usual at 11:00 · ride 6 min" or "~4 min wait · typical ·
     * ride 6 min" for a lift line; null for slopes and walks. [zone]: the resort's time zone, for the clock.
     */
    fun rideLine(sp: Speech): String? = rideLine(sp, kotlinx.datetime.TimeZone.currentSystemDefault())

    fun rideLine(sp: Speech, zone: kotlinx.datetime.TimeZone): String? {
        if (kind != LegKind.RIDE) return null
        if (steps.any { it.riding }) {
            val left = kotlin.math.max(1, kotlin.math.round(duration / 60).toInt())
            return sp.texts.minToTheTop(left)
        }
        val w = kotlin.math.max(1, kotlin.math.round(wait / 60).toInt())
        val ride = kotlin.math.max(1, kotlin.math.round((duration - wait) / 60).toInt())
        return when {
            liveWait -> sp.texts.minWaitLiveRideMin(w = w, ride = ride)
            waitSource == WaitSource.USUAL.key -> {
                val at = LiftWaits.slotClock(waitAt, zone)
                sp.texts.minWaitUsualAtRide(w = w, at = at, ride = ride)
            }
            waitSource == WaitSource.OWN.key -> {
                val at = LiftWaits.slotClock(waitAt, zone)
                sp.texts.minWaitYoursAtRide(w = w, at = at, ride = ride)
            }
            else -> sp.texts.minWaitTypicalRideMin(w = w, ride = ride)
        }
    }
}

/** A stretch of the route line drawn one way: a lift cable, a slope in its colour, or a walk. */
data class RouteSegment(
    val kind: LegKind,
    val difficulty: PisteDifficulty?,
    val points: List<Coordinate>,
    /** Which [ItineraryLeg] this belongs to. */
    val leg: Int,
)

object Itinerary {
    private fun kindOf(step: RouteStep) = when (step.type) {
        WayType.LIFT -> LegKind.RIDE
        WayType.PISTE -> LegKind.SKI
        WayType.CONNECTOR -> LegKind.WALK
    }

    /** Which run a slope piece belongs to: its number, else its name; null for unnamed bits. */
    private fun runKey(way: MapWay?): String? =
        way?.ref?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: way?.name?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

    private class Draft(val kind: LegKind, val key: String?) { val steps = mutableListOf<RouteStep>() }

    /** Take a lift, ski a run, ski the next run, take a lift…, and walk only when it's far. */
    fun legs(route: Route, ways: Map<String, MapWay>): List<ItineraryLeg> = legs(route, ways, Speech.EN)

    /** The same with its titles in the skier's language: "Ia telegondola 37 Spinale", "Coboară pe roșie 73 Spinale". */
    fun legs(route: Route, ways: Map<String, MapWay>, sp: Speech): List<ItineraryLeg> {
        val drafts = mutableListOf<Draft>()
        // Walks, skating and unnamed slope bits waiting for a home, each run with the index of the draft before it.
        val loose = mutableListOf<Pair<Int, MutableList<RouteStep>>>()
        for (s in route.steps) {
            val way = ways[s.wayId]
            val key = if (s.type == WayType.PISTE) runKey(way) else null
            when {
                s.type == WayType.LIFT && s.stayOn && drafts.lastOrNull()?.kind == LegKind.RIDE && loose.lastOrNull()?.first != drafts.lastIndex ->
                    drafts.last().steps += s
                s.type == WayType.CONNECTOR && s.distance >= LONG_WALK -> drafts += Draft(LegKind.WALK, null).also { it.steps += s }
                s.type == WayType.LIFT -> drafts += Draft(LegKind.RIDE, s.wayId).also { it.steps += s }
                key != null -> {
                    val last = drafts.lastOrNull()
                    val pending = loose.lastOrNull()?.takeIf { it.first == drafts.lastIndex }
                    if (last != null && last.kind == LegKind.SKI && last.key == key) {
                        // Same run again (it changed colour, or was mapped in pieces): the bits in between belong to it.
                        pending?.let { last.steps += it.second; loose.removeAt(loose.lastIndex) }
                        last.steps += s
                    } else drafts += Draft(LegKind.SKI, key).also { it.steps += s }
                }
                else -> {
                    val pending = loose.lastOrNull()?.takeIf { it.first == drafts.lastIndex }
                    if (pending != null) pending.second += s else loose += drafts.lastIndex to mutableListOf(s)
                }
            }
        }
        // Give each loose stretch a home: the run before it, else the run after it, else whatever is next to it.
        // An unnamed slope between two lifts (nothing to fold it into) gets its own "Ski blue" line.
        val extraAfter = mutableMapOf<Int, MutableList<RouteStep>>()  // appended to draft i
        val extraBefore = mutableMapOf<Int, MutableList<RouteStep>>() // prepended to draft i
        val own = mutableMapOf<Int, Draft>()                          // a line of its own after draft i
        for ((after, bits) in loose) {
            val prev = drafts.getOrNull(after); val next = drafts.getOrNull(after + 1)
            val skiing = bits.filter { it.type == WayType.PISTE }.sumOf { it.distance }
            when {
                prev?.kind == LegKind.SKI -> extraAfter.getOrPut(after) { mutableListOf() } += bits
                next?.kind == LegKind.SKI -> extraBefore.getOrPut(after + 1) { mutableListOf() } += bits
                skiing >= UNNAMED_RUN || (prev == null && next == null) ->
                    own[after] = Draft(if (skiing > 0) LegKind.SKI else LegKind.WALK, null).also { it.steps += bits }
                prev != null -> extraAfter.getOrPut(after) { mutableListOf() } += bits
                else -> extraBefore.getOrPut(after + 1) { mutableListOf() } += bits
            }
        }
        val ordered = mutableListOf<Draft>()
        own[-1]?.let { ordered += it }
        drafts.forEachIndexed { i, d ->
            val all = Draft(d.kind, d.key)
            extraBefore[i]?.let { all.steps += it }
            all.steps += d.steps
            extraAfter[i]?.let { all.steps += it }
            ordered += all
            own[i]?.let { ordered += it }
        }
        // A few metres of some run on the way to a lift ("Ski blue 85, 23 m") is not a step either.
        var i = 0
        while (ordered.size > 1 && i < ordered.size) {
            val d = ordered[i]
            if (isShort(d)) {
                val prev = ordered.getOrNull(i - 1); val next = ordered.getOrNull(i + 1)
                if (prev != null && (prev.kind == LegKind.SKI || next == null)) prev.steps += d.steps
                else next!!.steps.addAll(0, d.steps)
                ordered.removeAt(i)
            } else i++
        }
        val legs = ordered.map { leg(it, ways, sp) }
        // A run with no name of its own says where it goes: "Ski red towards drag lift 2 Baby", never "Unnamed".
        return legs.mapIndexed { k, leg ->
            val next = legs.getOrNull(k + 1)
            if (leg.kind != LegKind.SKI || leg.via.isNotEmpty() || next == null || next.kind == LegKind.WALK) leg
            else leg.copy(title = "${leg.title} ${sp.texts.towardsLower} ${towards(next, ways, sp)}")
        }
    }

    private fun isShort(d: Draft): Boolean = when (d.kind) {
        LegKind.RIDE -> false
        LegKind.WALK -> d.steps.sumOf { it.distance } < SHORT_RUN
        LegKind.SKI -> d.steps.filter { it.type == WayType.PISTE }.sumOf { it.distance } < SHORT_RUN && d.steps.sumOf { it.distance } < LONG_WALK
    }

    /** "drag lift 2 Baby", "red 12 Busa del Vigo": the next line's title without its verb. */
    private fun towards(leg: ItineraryLeg, ways: Map<String, MapWay>, sp: Speech): String =
        if (leg.kind == LegKind.RIDE) liftLabel(leg.steps, ways, sp).let { (noun, name) -> tidy("$noun $name") }
        else leg.title.removePrefix(sp.texts.legSki("").trim()).trim()

    /** The lift ridden in [steps]: "gondola", "A1 Silvrettabahn" (without "I" when both its sections are ridden). */
    private fun liftLabel(steps: List<RouteStep>, ways: Map<String, MapWay>, sp: Speech): Pair<String, String> {
        val step = steps.first { it.type == WayType.LIFT }
        val way = ways[step.wayId] ?: return sp.liftNoun(null) to step.title
        val name = label(way.refBesideName, way.name, drop = listOf(way.liftType?.displayName ?: "lift", sp.liftNoun(way.liftType), sp.liftKind(way.liftType)))
        val sections = steps.count { it.type == WayType.LIFT } > 1
        return sp.liftNoun(way.liftType) to if (sections) name.replace(LIFT_SECTION, "") else name
    }

    /** Closes the gap a missing name leaves in a sentence. */
    private fun tidy(s: String) = s.split(' ').filter { it.isNotEmpty() }.joinToString(" ")

    /** Runs shorter than this are folded into the step next to them (m): "if it's a few metres, don't bother saying it". */
    const val SHORT_RUN = 120.0

    /** Walks and skates at least this long get a line of their own (m). */
    const val LONG_WALK = 300.0

    /** Unnamed slope stretches at least this long, with no named run next to them, get a line (m). */
    const val UNNAMED_RUN = 150.0

    private fun label(ref: String?, name: String?, drop: List<String> = emptyList()): String {
        var n = name?.trim().orEmpty()
        val r = ref?.trim().orEmpty()
        // "Gondola Spinale" → "Spinale" after "Take gondola" (in English or the app's language: "Telescaun Dorului" after "telescaun");
        // "73 Spinale" → "Spinale" after "73".
        drop.firstOrNull { it.isNotBlank() && n.lowercase().startsWith(it.lowercase() + " ") }?.let { n = n.substring(it.length + 1).trim() }
        if (r.isNotEmpty() && (n.equals(r, ignoreCase = true))) n = ""
        if (r.isNotEmpty() && n.lowercase().startsWith(r.lowercase() + " ")) n = n.substring(r.length + 1).trim()
        return listOf(r, n).filter { it.isNotEmpty() }.joinToString(" ")
    }

    private fun leg(d: Draft, ways: Map<String, MapWay>, sp: Speech): ItineraryLeg {
        val steps = d.steps
        val distance = steps.sumOf { it.distance }
        val duration = steps.sumOf { it.duration }
        val start = steps.first().startIndex
        val end = steps.last().endIndex
        if (d.kind == LegKind.RIDE) {
            val step = steps.first { it.type == WayType.LIFT }
            val way = ways[step.wayId]
            val (noun, name) = liftLabel(steps, ways, sp)
            return ItineraryLeg(LegKind.RIDE, tidy(if (step.riding) sp.texts.legRide(lift = noun, name = name)
                else if (step.down) sp.texts.legTakeDown(lift = noun, name = name) else sp.texts.legTake(lift = noun, name = name)),
                emptyList(), distance, duration, start, end, null, way?.liftType, steps)
        }
        val pistes = steps.filter { it.type == WayType.PISTE }
        if (d.kind == LegKind.WALK || pistes.isEmpty()) {
            return ItineraryLeg(LegKind.WALK, sp.texts.walk, emptyList(), distance, duration, start, end, null, null, steps)
        }
        // The run's own pieces give its colours, in order ("blue/red"); unnamed bits only when that's all there is.
        val own = pistes.filter { runKey(ways[it.wayId]) == d.key }.ifEmpty { pistes }
        val colours = mutableListOf<PisteDifficulty>()
        own.mapNotNull { ways[it.wayId]?.signedDifficulty }.forEach { if (colours.lastOrNull() != it) colours += it }
        val main = own.maxBy { it.distance }
        val way = ways[main.wayId]
        val name = if (d.key != null && way != null) label(way.refBesideName, way.name) else ""
        val colourText = colours.map { sp.colour(it) }.distinct().joinToString("/")
        // "Coboară pe roșie 73", but "Coboară pe pârtia 73" when the colour is unknown or is not one ("de freeride").
        val run = if (colours.isEmpty() || colours.first() == PisteDifficulty.FREERIDE) sp.texts.legRunPlain(colourText) else colourText
        val title = tidy(sp.texts.legSki("$run $name"))
        val hardest = own.mapNotNull { ways[it.wayId]?.signedDifficulty }.maxByOrNull { it.ordinal }
        return ItineraryLeg(LegKind.SKI, title, listOfNotNull(name.ifBlank { null }), distance, duration, start, end, hardest, null, steps)
    }

    /** The route line in pieces: lifts, slopes in their colours, walks. */
    fun segments(route: Route, ways: Map<String, MapWay>, legs: List<ItineraryLeg> = legs(route, ways)): List<RouteSegment> {
        val out = mutableListOf<RouteSegment>()
        val g = route.geometry
        legs.forEachIndexed { li, leg ->
            for (s in leg.steps) {
                val a = s.startIndex.coerceIn(0, g.lastIndex.coerceAtLeast(0))
                val b = s.endIndex.coerceIn(a, g.lastIndex.coerceAtLeast(0))
                if (b <= a) continue
                val kind = kindOf(s)
                val diff = if (kind == LegKind.SKI) ways[s.wayId]?.signedDifficulty else null
                val last = out.lastOrNull()
                if (last != null && last.kind == kind && last.difficulty == diff && last.leg == li) {
                    out[out.lastIndex] = last.copy(points = last.points + g.subList(a + 1, b + 1))
                } else {
                    out += RouteSegment(kind, diff, g.subList(a, b + 1), li)
                }
            }
        }
        return out
    }
}
