package app.pistio.core.guidance

import app.pistio.core.Coordinate
import app.pistio.core.Geo
import app.pistio.core.i18n.Speech
import app.pistio.core.map.LIFT_SECTION
import app.pistio.core.map.LiftKind
import app.pistio.core.map.MapWay
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import app.pistio.core.routing.Itinerary
import app.pistio.core.routing.Route
import app.pistio.core.routing.RouteStep
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Direction of a maneuver, relative to the way the skier is heading. */
@Serializable
enum class Turn { STRAIGHT, KEEP_LEFT, KEEP_RIGHT, LEFT, RIGHT }

/**
 * One instruction worth speaking: a fork where the skier has to choose, a lift to board, or a sharp
 * turn. Places where the route simply continues are not maneuvers, so guidance stays quiet there.
 */
data class Maneuver(
    /** Index of the [Route.steps] entry the skier starts at this maneuver. */
    val stepIndex: Int,
    val at: Coordinate,
    /** Metres from the start of the route. */
    val distanceAlong: Double,
    val turn: Turn,
    val isLift: Boolean,
    /** Comes right after riding a lift: phrased "At the top, …". */
    val atLiftTop: Boolean,
    /** Full sentence, e.g. "Take the Fortini chairlift, on your left. It's the one with the blue bubble." */
    val text: String,
    /** Compact form for a watch or banner, e.g. "Keep left · Red 53". */
    val short: String,
    /** The lift to board, for its icon in the banner; null when this isn't a lift. */
    val liftKind: LiftKind? = null,
    /** [text] already says what comes at this step, a short slope further: no heads-up of its own. */
    val saysStep: Int? = null,
)

/** Something to say. [turn] lets a watch pick a haptic pattern. */
data class Announcement(val text: String, val kind: Kind, val turn: Turn? = null, val short: String? = null) {
    enum class Kind { START, PREPARE, ACT, ARRIVE, REROUTE, INFO }
}

object ManeuverBuilder {
    /** Below this a bend is "straight on"; above [TURN] it's a turn rather than a fork. */
    private const val STRAIGHT = 25.0
    private const val TURN = 70.0
    /** Lifts starting this close to the one to take need telling apart. */
    private const val NEIGHBOUR_LIFT_RADIUS = 250.0
    /** Maneuvers closer than this are chained into one sentence. */
    private const val CHAIN = 60.0
    /** A slope left again within this is said together with what follows: "…onto blue 65 for 200 meters, then turn right onto red 66". */
    const val SHORT_SLOPE = 300.0

    /** Where the route changes slope or takes a lift, also where guidance has no instruction for it. */
    private class Change(val step: Int, val distanceAlong: Double, val text: String)

    fun build(route: Route, map: ResortMap): List<Maneuver> = build(route, map, Speech.EN)

    fun build(route: Route, map: ResortMap, speech: Speech): List<Maneuver> {
        val along = cumulative(route.geometry)
        val out = mutableListOf<Maneuver>()
        val changes = mutableListOf<Change>()
        /** For each of [out], the step and distance where the last thing it says starts (two close junctions are one instruction). */
        val said = mutableListOf<Pair<Int, Double>>()
        val steps = route.steps
        var lastName: String? = null
        var i = 0
        while (i < steps.size) {
            // Walk/skate connectors and short unnamed bits of slope are folded into the instruction for what comes
            // after them: "Start down blue 7, Panoramica", not "Start down the blue slope, then continue onto blue 7".
            var target = i
            while (target < steps.size - 1 && (foldable(steps[target], map) || inPassing(steps, target, map))) target++
            val step = steps[target]
            if (step.type == WayType.CONNECTOR) {
                finalWalk(route, steps.getOrNull(i - 1), steps.subList(i, steps.size), along, map, speech)?.let {
                    out += it.copy(stepIndex = i)
                    said += i to it.distanceAlong
                    changes += Change(i, it.distanceAlong, it.text)
                }
                break
            }
            val boundaryIdx = steps[i].startIndex
            val d = along.getOrElse(boundaryIdx) { 0.0 }
            val prev = steps.getOrNull(i - 1)
            val way = map.ways[step.wayId]
            val atLiftTop = prev?.type == WayType.LIFT && !prev.down
            val isLift = step.type == WayType.LIFT

            val incoming = heading(route.geometry, along, d - 60, d - 15)
            val turn: Turn
            val decision: Boolean
            if (step.stayOn) {
                // The same lift goes on past its middle station: stay in, nothing to do.
                turn = Turn.STRAIGHT
                decision = false
            } else if (step.riding) {
                // Already on it: nothing to choose, just say so.
                turn = Turn.STRAIGHT
                decision = true
            } else if (isLift) {
                // Where the bottom station lies relative to the approach.
                val lead = pointAt(route.geometry, along, d - 30)
                val station = route.geometry[steps[target].startIndex]
                turn = side(incoming, if (lead.distanceTo(station) > 5) bearing(lead, station) else null)
                decision = true // boarding a lift is always worth saying
            } else {
                val outgoing = heading(route.geometry, along, d, d + 35)
                val node = steps[i].startNode
                val options = if (node >= 0) alternatives(map, node, steps[i], prev) else emptyList()
                val rel = relative(incoming, outgoing)
                if (options.isNotEmpty() && rel != null) {
                    val others = options.mapNotNull { relative(incoming, it) }
                    turn = when {
                        abs(rel) >= TURN -> if (rel < 0) Turn.LEFT else Turn.RIGHT
                        others.all { it > rel + 10 } -> Turn.KEEP_LEFT
                        others.all { it < rel - 10 } -> Turn.KEEP_RIGHT
                        rel <= -STRAIGHT -> Turn.KEEP_LEFT
                        rel >= STRAIGHT -> Turn.KEEP_RIGHT
                        else -> Turn.STRAIGHT
                    }
                    decision = true
                } else {
                    turn = if (rel != null && abs(rel) >= TURN) (if (rel < 0) Turn.LEFT else Turn.RIGHT) else Turn.STRAIGHT
                    // Quiet on simple continuations; still speak after a lift or at the very start.
                    decision = turn != Turn.STRAIGHT || atLiftTop || i == 0
                }
            }
            if (!step.stayOn) {
                // An unnamed piece of slope goes by the run it belongs to, else by where it leads.
                val called = UnnamedSlopes.resolve(steps, target, map)
                // Staying on through the middle station, it's the whole lift: "Fimbabahn", not "Fimbabahn I".
                val whole = way?.takeIf { isLift && steps.getOrNull(target + 1)?.stayOn == true }?.let { it.copy(name = it.name?.replace(LIFT_SECTION, "")) }
                val named = called.run ?: whole ?: way
                val name = called.text(speech) ?: named?.let { speech.name(it) } ?: step.title
                val prevWay = if (i > 0) UnnamedSlopes.resolve(steps, i - 1, map).let { it.run ?: map.ways[steps[i - 1].wayId] } else null
                val sameSlope = !isLift && prevWay != null && prevWay.type == WayType.PISTE && named != null &&
                    (named.name ?: named.ref) != null && named.name == prevWay.name && named.ref == prevWay.ref
                if (!sameSlope && name != lastName && !step.riding && (decision || (named?.isNamed == true)))
                    changes += Change(target, d, phrase(turn, isLift, atLiftTop, name, null, false, speech, step.down))
                lastName = name
                val text = when {
                    !decision -> null
                    step.riding -> speech.texts.rideToTheTop(name)
                    i == 0 && !isLift -> speech.texts.startDown(name) + (way?.hint?.let { speech.texts.lookFor(it) } ?: "")
                    sameSlope && turn != Turn.STRAIGHT -> stayOn(turn, name, speech)
                    sameSlope -> null // just a new OSM segment of the same slope
                    else -> phrase(turn, isLift, atLiftTop, name, way, liftNeighbours(map, way, step), speech, step.down)
                }
                if (text != null) {
                    val m = Maneuver(target, route.geometry[boundaryIdx], d, turn, isLift, atLiftTop, text,
                        "${if (step.riding) speech.texts.rideToTheTopTitle else shortTurn(turn, isLift, speech)} · ${called.short(speech) ?: named?.let { speech.nickname(it) ?: speech.shortName(it) } ?: step.title}",
                        liftKind = if (isLift) LiftKind.of(way?.liftType) else null)
                    val last = out.lastOrNull()
                    // Junctions this close together are said in one breath: "Turn left, then keep right onto …".
                    if (last != null && !last.isLift && d - last.distanceAlong < CHAIN) {
                        out[out.size - 1] = last.copy(text = last.text.removeSuffix(".") + speech.texts.then +
                            text.replaceFirstChar { it.lowercaseChar() })
                        said[said.size - 1] = target to d
                    } else {
                        out += m
                        said += target to d
                    }
                }
            }
            i = target + 1
        }
        return out.mapIndexed { k, m -> withWhatFollows(m, said[k], changes, speech) }
    }

    /** Bogdan, 2026-12-24: on a slope for just a few metres, say the next one too: "take 65 blue for 200 meters then 66 red". */
    private fun withWhatFollows(m: Maneuver, said: Pair<Int, Double>, changes: List<Change>, sp: Speech): Maneuver {
        if (m.isLift) return m
        val next = changes.firstOrNull { it.step > said.first } ?: return m
        val metres = next.distanceAlong - said.second
        if (metres > SHORT_SLOPE) return m
        val then = next.text.replaceFirstChar { it.lowercaseChar() }
        val text = when {
            // It ends in a hint ("Look for the yellow sign."): what follows gets its own sentence.
            ". " in m.text -> "${m.text} ${sp.texts.inLabel}${sp.distance(metres)}, $then"
            metres < CHAIN -> m.text.removeSuffix(".") + sp.texts.then + then
            else -> sp.texts.forDistance(what = m.text.removeSuffix("."), distance = sp.distance(metres)) + sp.texts.then + then
        }
        return m.copy(text = text, saysStep = next.step)
    }

    /** Shorter than this, the walk/skate at the very end goes unsaid: you can see where you're going. */
    private const val FINAL_WALK = 40.0

    /**
     * The route ends on foot ([tail] is all walk/skate): "Leave the slope and walk the last 230 m to the top station of the Spinale
     * Express gondola." Without it the last thing said was "continue onto red 73", which leads down to the village.
     */
    private fun finalWalk(route: Route, before: RouteStep?, tail: List<RouteStep>, along: DoubleArray, map: ResortMap, speech: Speech): Maneuver? {
        val metres = tail.sumOf { it.distance }
        if (metres < FINAL_WALK) return null
        val end = tail.last().endNode
        val at = if (end >= 0) map.nodes[end] else tail.last().endCoordinate
        val lift = map.ways.values.firstOrNull { it.isLift && it.geometry.size >= 2 && it.geometry.last().distanceTo(at) < 1.0 }
        val m = ((metres / 10).roundToInt() * 10)
        val fromSlope = before?.type == WayType.PISTE
        val lead = if (fromSlope) speech.texts.leaveTheSlopeAndWalk else speech.texts.walkThere
        val text = if (lift != null) speech.texts.theLastMToThe(lead = lead, m = m, name = speech.name(lift))
            else speech.texts.theLastMToYour(lead = lead, m = m)
        val short = speech.texts.walkM(m) + (lift?.let { " · ${speech.texts.topStation} ${speech.nickname(it) ?: speech.shortName(it)}" } ?: "")
        val startIdx = tail.first().startIndex
        return Maneuver(0, route.geometry.getOrElse(startIdx) { at }, along.getOrElse(startIdx) { 0.0 }, Turn.STRAIGHT,
            isLift = false, atLiftTop = false, text = text, short = short)
    }

    /** "the Fortini chairlift", "red 53, Lupului". */
    fun spokenName(way: MapWay): String = Speech.EN.officialName(way)

    /**
     * A few metres of a slope with a name, on the way to a lift or another slope (89 m of red 1a from the bar to the
     * gondola): goes unsaid, unless there is another way to take where it starts or where it ends.
     */
    private fun inPassing(steps: List<RouteStep>, i: Int, map: ResortMap): Boolean {
        val step = steps[i]
        if (step.type != WayType.PISTE || step.distance >= Itinerary.SHORT_RUN) return false
        val next = (i + 1 until steps.size).firstOrNull { !foldable(steps[it], map) }?.let { steps[it] } ?: return false
        fun junction(s: RouteStep, before: RouteStep?) = s.startNode >= 0 && alternatives(map, s.startNode, s, before).isNotEmpty()
        return next.type != WayType.CONNECTOR && !junction(step, steps.getOrNull(i - 1)) && (next.type == WayType.LIFT || !junction(next, step))
    }

    /** Not worth an instruction of its own: a walk/skate, or a few metres of unnamed slope. */
    private fun foldable(step: RouteStep, map: ResortMap): Boolean = step.type == WayType.CONNECTOR ||
        (step.type == WayType.PISTE && step.distance < UnnamedSlopes.SHORT && map.ways[step.wayId]?.isNamed == false)

    private fun phrase(turn: Turn, isLift: Boolean, atTop: Boolean, name: String, way: MapWay?, neighbours: Boolean, sp: Speech, down: Boolean = false): String {
        val prefix = if (atTop) sp.texts.atTheTop else ""
        // Hints are the skiers' own words ("the one with the blue bubble").
        val hint = way?.hint
        if (isLift) {
            val where = when (turn) {
                Turn.LEFT, Turn.KEEP_LEFT -> sp.texts.onYourLeft
                Turn.RIGHT, Turn.KEEP_RIGHT -> sp.texts.onYourRight
                Turn.STRAIGHT -> sp.texts.straightAhead
            }
            val look = hint?.removePrefix("the one with ")?.removePrefix("with ")?.let { sp.texts.itsTheOneWith(it) }
                ?: if (neighbours && way != null) describe(way, sp) else null
            return capitalize(prefix + if (down) sp.texts.takeDown(name = name, value = where) else sp.texts.take(name = name, value = where)) + (look ?: "")
        }
        val go = when (turn) {
            Turn.STRAIGHT -> sp.texts.continueOnto(name)
            Turn.KEEP_LEFT -> sp.texts.keepLeftOnto(name)
            Turn.KEEP_RIGHT -> sp.texts.keepRightOnto(name)
            Turn.LEFT -> sp.texts.turnLeftOnto(name)
            Turn.RIGHT -> sp.texts.turnRightOnto(name)
        }
        return capitalize(prefix + go) + (hint?.let { sp.texts.lookFor(it) } ?: "")
    }

    /** The same run goes on past a fork: "Keep left to stay on red 53." */
    private fun stayOn(turn: Turn, name: String, sp: Speech): String = when (turn) {
        Turn.STRAIGHT -> sp.texts.continueToStayOn(name)
        Turn.KEEP_LEFT -> sp.texts.keepLeftToStayOn(name)
        Turn.KEEP_RIGHT -> sp.texts.keepRightToStayOn(name)
        Turn.LEFT -> sp.texts.turnLeftToStayOn(name)
        Turn.RIGHT -> sp.texts.turnRightToStayOn(name)
    }

    /** What tells a lift apart from its neighbours: "It's the 6-seater with a bubble." / "Are 6 locuri și cupolă." */
    private fun describe(way: MapWay, sp: Speech): String? {
        val n = way.occupancy
        return when {
            way.bubble == true && n != null -> sp.texts.itsTheSeaterWithA(n)
            way.bubble == true -> sp.texts.itsTheWithABubble(sp.liftKind(way.liftType))
            way.bubble == false && n != null -> sp.texts.itsTheSeaterWithoutA(n)
            n != null -> sp.texts.itsTheSeater(n)
            else -> null
        }
    }

    private fun liftNeighbours(map: ResortMap, way: MapWay?, step: RouteStep): Boolean {
        if (way?.type != WayType.LIFT) return false
        val bottom = way.geometry.first()
        return map.ways.values.any { it.type == WayType.LIFT && it.id != way.id && it.geometry.first().distanceTo(bottom) < NEIGHBOUR_LIFT_RADIUS }
    }

    private fun shortTurn(turn: Turn, isLift: Boolean, sp: Speech): String = if (isLift) when (turn) {
        Turn.LEFT, Turn.KEEP_LEFT -> sp.texts.liftOnLeft
        Turn.RIGHT, Turn.KEEP_RIGHT -> sp.texts.liftOnRight
        Turn.STRAIGHT -> sp.texts.liftAhead
    } else when (turn) {
        Turn.STRAIGHT -> sp.texts.straightOn
        Turn.KEEP_LEFT -> sp.texts.keepLeft
        Turn.KEEP_RIGHT -> sp.texts.keepRight
        Turn.LEFT -> sp.texts.turnLeft
        Turn.RIGHT -> sp.texts.turnRight
    }

    /** Headings of the other ways the skier could take at [node], the slope they're leaving ([prev]) included where it goes on. */
    private fun alternatives(map: ResortMap, node: Int, step: RouteStep, prev: RouteStep?): List<Double> {
        val here = map.nodes[node]
        return map.edges.filter { e ->
            e.from == node && e.wayId != step.wayId && map.ways[e.wayId]?.type != WayType.CONNECTOR &&
                (e.wayId != prev?.wayId || (prev.type == WayType.PISTE && map.ways[e.wayId]?.bidirectional == false))
        }.mapNotNull { e ->
            val to = map.nodes[e.to]
            if (here.distanceTo(to) < 1) null else bearing(here, to)
        }
    }

    private fun side(incoming: Double?, toward: Double?): Turn {
        val rel = relative(incoming, toward) ?: return Turn.STRAIGHT
        return when {
            rel <= -STRAIGHT -> Turn.LEFT
            rel >= STRAIGHT -> Turn.RIGHT
            else -> Turn.STRAIGHT
        }
    }

    internal fun cumulative(g: List<Coordinate>): DoubleArray {
        val out = DoubleArray(g.size)
        for (i in 1 until g.size) out[i] = out[i - 1] + g[i - 1].distanceTo(g[i])
        return out
    }

    internal fun pointAt(g: List<Coordinate>, along: DoubleArray, d: Double): Coordinate {
        if (g.isEmpty()) return Coordinate(0.0, 0.0)
        if (d <= 0) return g.first()
        for (i in 1 until g.size) {
            if (along[i] >= d) {
                val seg = along[i] - along[i - 1]
                val t = if (seg > 0) (d - along[i - 1]) / seg else 0.0
                return Coordinate(g[i - 1].latitude + (g[i].latitude - g[i - 1].latitude) * t,
                    g[i - 1].longitude + (g[i].longitude - g[i - 1].longitude) * t)
            }
        }
        return g.last()
    }

    /** Bearing from the point at [from] to the point at [to] metres along the route; null if too short. */
    private fun heading(g: List<Coordinate>, along: DoubleArray, from: Double, to: Double): Double? {
        val total = along.lastOrNull() ?: return null
        val a = pointAt(g, along, max(0.0, from))
        val b = pointAt(g, along, min(total, to))
        return if (a.distanceTo(b) < 5) null else bearing(a, b)
    }

    fun bearing(a: Coordinate, b: Coordinate): Double {
        val r = PI / 180
        val y = sin((b.longitude - a.longitude) * r) * cos(b.latitude * r)
        val x = cos(a.latitude * r) * sin(b.latitude * r) - sin(a.latitude * r) * cos(b.latitude * r) * cos((b.longitude - a.longitude) * r)
        return (atan2(y, x) / r + 360) % 360
    }

    /** Signed angle from [a] to [b] in degrees, negative = to the left. */
    private fun relative(a: Double?, b: Double?): Double? {
        if (a == null || b == null) return null
        var d = (b - a) % 360
        if (d > 180) d -= 360
        if (d <= -180) d += 360
        return d
    }

    private fun capitalize(s: String) = s.replaceFirstChar { it.uppercaseChar() }
}

/**
 * Waze-style voice guidance for one route. Feed it every GPS fix; it returns what to say, if anything.
 * Each maneuver is announced at most twice: a heads-up ahead of time and the instruction itself.
 * Thresholds scale with speed, so a fast skier hears it early enough.
 */
class VoiceGuide(val route: Route, val maneuvers: List<Maneuver>, val destinationName: String, val speech: Speech) {
    constructor(route: Route, maneuvers: List<Maneuver>, destinationName: String) : this(route, maneuvers, destinationName, Speech.EN)

    private val along = ManeuverBuilder.cumulative(route.geometry)
    private val total = along.lastOrNull() ?: 0.0
    private var progressIndex = 0
    private val prepared = mutableSetOf<Int>()
    private val acted = mutableSetOf<Int>()
    private var arrived = false

    /** Metres travelled along the route at the last fix. */
    var progress = 0.0
        private set

    val next: Maneuver? get() = maneuvers.firstOrNull { it.distanceAlong > progress + 5 }

    val distanceToNext: Double? get() = next?.let { it.distanceAlong - progress }

    /** Seconds left, scaled from the route estimate by the distance still to go. */
    val remainingSeconds: Double get() = if (total > 0) route.duration * max(0.0, total - progress) / total else 0.0

    fun start(): Announcement {
        val first = maneuvers.firstOrNull()
        val soon = first?.takeIf { it.distanceAlong < 400 }
        val then = soon?.let { " ${it.text}" } ?: ""
        if (soon != null) {
            prepared += 0
            if (soon.distanceAlong < 60) acted += 0
            saidToo(soon)
        }
        val mins = speech.minutes(route.duration)
        return Announcement(speech.texts.routeToAbout(destinationName = destinationName, mins = mins) + then,
            Announcement.Kind.START, first?.turn, first?.short)
    }

    fun update(position: Coordinate, speed: Double?): Announcement? {
        if (arrived) return null
        progress = project(position)
        if (total - progress < 40 || position.distanceTo(route.geometry.lastOrNull() ?: position) < 40) {
            arrived = true
            return Announcement(speech.texts.youveArrivedAt(destinationName), Announcement.Kind.ARRIVE)
        }
        val v = max(speed ?: 5.0, 3.0)
        val prepareAt = (v * 20).coerceIn(120.0, 350.0)
        val actAt = (v * 6).coerceIn(35.0, 90.0)
        for ((k, m) in maneuvers.withIndex()) {
            val remaining = m.distanceAlong - progress
            if (remaining < -15 || k in acted) continue
            if (remaining <= actAt) {
                acted += k
                prepared += k
                saidToo(m)
                return Announcement(m.text, Announcement.Kind.ACT, m.turn, m.short)
            }
            if (remaining <= prepareAt && k !in prepared && remaining > actAt + 40) {
                prepared += k
                val lead = if (m.atLiftTop) "" else speech.texts.inLabel + speech.distance(remaining) + ", "
                val text = if (lead.isEmpty()) m.text else lead + m.text.replaceFirstChar { it.lowercaseChar() }
                return Announcement(text, Announcement.Kind.PREPARE, m.turn, m.short)
            }
            break // only the next maneuver matters
        }
        return null
    }

    /** [m] already told what comes after its short slope: that one is only said again right where it is. */
    private fun saidToo(m: Maneuver) {
        val k = maneuvers.indexOfFirst { it.stepIndex == m.saysStep }
        if (k >= 0) prepared += k
    }

    /** "What's next?" on request. */
    fun repeat(): Announcement {
        val m = next ?: return Announcement(speech.texts.keepGoingTo(destinationName), Announcement.Kind.INFO)
        val d = m.distanceAlong - progress
        return Announcement(speech.texts.inLabel + speech.distance(d) + ", " + m.text.replaceFirstChar { it.lowercaseChar() }, Announcement.Kind.INFO, m.turn, m.short)
    }

    fun eta(): Announcement {
        val mins = speech.minutes(remainingSeconds)
        return Announcement(speech.texts.aboutTo(mins = mins, destinationName = destinationName), Announcement.Kind.INFO)
    }

    /** Nearest point on the route, searching forward from the last fix so switchbacks don't confuse it. */
    private fun project(p: Coordinate): Double {
        val g = route.geometry
        if (g.size < 2) return 0.0
        var bestI = progressIndex
        var bestD = Double.POSITIVE_INFINITY
        val from = max(1, progressIndex - 2)
        for (i in from until g.size) {
            val d = Geo.distanceToSegment(p, g[i - 1], g[i])
            if (d < bestD - 1) { bestD = d; bestI = i }
            if (along[i - 1] - along[max(0, progressIndex - 1)] > 1500 && bestD < 30) break
        }
        progressIndex = max(1, bestI)
        val a = g[bestI - 1]
        val b = g[bestI]
        val seg = a.distanceTo(b)
        val t = if (seg > 0) (p.distanceTo(a) / (p.distanceTo(a) + p.distanceTo(b))).coerceIn(0.0, 1.0) else 0.0
        return along[bestI - 1] + seg * t
    }

    companion object {
        fun create(route: Route, map: ResortMap, destinationName: String): VoiceGuide =
            VoiceGuide(route, ManeuverBuilder.build(route, map), destinationName)

        fun create(route: Route, map: ResortMap, destinationName: String, speech: Speech): VoiceGuide =
            VoiceGuide(route, ManeuverBuilder.build(route, map, speech), destinationName, speech)

        val reroute = Announcement("Rerouting.", Announcement.Kind.REROUTE)

        fun rerouteIn(speech: Speech) = Announcement(speech.texts.aNewRoute, Announcement.Kind.REROUTE)

        fun roundDistance(m: Double): String = Speech.EN.distance(m)
    }
}

/**
 * What to call a piste way with no number or name on a route. Never "Unnamed blue slope": in order,
 * - the run it belongs to, a same-colour named slope it continues into or comes out of ("blue 7, Panoramica");
 * - else the blue slope towards the next named slope or lift ("the blue slope towards the Vigo chairlift");
 * - else just "the blue slope".
 */
object UnnamedSlopes {
    /** Unnamed slope pieces shorter than this are folded into the next instruction (m). */
    const val SHORT = 80.0

    /** [run]: the named slope it belongs to; [towards]: where it leads; [colour] for the bare "the blue slope". */
    data class Called(val run: MapWay?, val towards: MapWay?, val way: MapWay?) {
        /** Sentence form, or null when [run] (or the way itself) names it. */
        fun text(sp: Speech): String? {
            if (run != null || way == null || way.type != WayType.PISTE || way.isNamed) return null
            val bare = bare(sp, way)
            return towards?.let { sp.texts.towards(bare = bare, officialName = sp.officialName(it)) } ?: bare
        }

        /** Card form: "Blue slope towards Chairlift 5 Vigo" / "Pârtie albastră către Telescaun 5 Vigo". */
        fun short(sp: Speech): String? {
            if (run != null || way == null || way.type != WayType.PISTE || way.isNamed) return null
            val bare = sp.shortName(way)
            return towards?.let { sp.texts.towards(bare = bare, officialName = sp.shortName(it)) } ?: bare
        }

        private fun bare(sp: Speech, way: MapWay): String {
            val d = way.signedDifficulty
            return d?.let { sp.texts.slopeWithColour(sp.colour(it)) } ?: sp.texts.slopeUnmarkedOnRoute
        }
    }

    /** What to call `steps[index]`. Named ways and lifts come back as they are (`run` null, `towards` null). */
    fun resolve(steps: List<RouteStep>, index: Int, map: ResortMap): Called {
        val step = steps.getOrNull(index) ?: return Called(null, null, null)
        val way = map.ways[step.wayId]
        if (way == null || way.type != WayType.PISTE || way.isNamed) return Called(null, null, way)
        val colour = way.signedDifficulty
        val next = neighbour(steps, index, +1, map)
        val prev = neighbour(steps, index, -1, map)
        fun sameRun(w: MapWay?) = w != null && w.type == WayType.PISTE && colour != null && w.signedDifficulty == colour
        val run = next.takeIf { sameRun(it) } ?: prev.takeIf { sameRun(it) }
        return Called(run, if (run == null) next ?: liftAtEnd(steps, map) else null, way)
    }

    /** A route that ends at a lift's bottom station is going to that lift. */
    private fun liftAtEnd(steps: List<RouteStep>, map: ResortMap): MapWay? {
        val end = steps.lastOrNull()?.endCoordinate ?: return null
        return map.ways.values.asSequence()
            .filter { it.isLift && it.isNamed && it.geometry.isNotEmpty() }
            .map { it to it.geometry.first().distanceTo(end) }
            .filter { it.second < LIFT_AT_END }
            .minByOrNull { it.second }?.first
    }

    /** How close a lift's bottom station is to the end of the route for the route to be heading there (m). */
    private const val LIFT_AT_END = 60.0

    /** The first named slope or lift from [index] in [dir], past walks and other unnamed bits; stops at a lift. */
    private fun neighbour(steps: List<RouteStep>, index: Int, dir: Int, map: ResortMap): MapWay? {
        var k = index + dir
        while (k in steps.indices) {
            val w = map.ways[steps[k].wayId]
            if (w != null && (w.type == WayType.LIFT || (w.type == WayType.PISTE && w.isNamed))) return w
            k += dir
        }
        return null
    }
}
