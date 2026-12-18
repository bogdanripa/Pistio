package app.pistio.core.guidance

import app.pistio.core.Coordinate
import app.pistio.core.Geo
import app.pistio.core.i18n.Speech
import app.pistio.core.map.LiftKind
import app.pistio.core.map.MapWay
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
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

    fun build(route: Route, map: ResortMap): List<Maneuver> = build(route, map, Speech.EN)

    fun build(route: Route, map: ResortMap, speech: Speech): List<Maneuver> {
        val ro = speech.isRomanian
        val along = cumulative(route.geometry)
        val out = mutableListOf<Maneuver>()
        val steps = route.steps
        var i = 0
        while (i < steps.size) {
            // Walk/skate connectors and short unnamed bits of slope are folded into the instruction for what comes
            // after them: "Start down blue 7, Panoramica", not "Start down the blue slope, then continue onto blue 7".
            var target = i
            while (target < steps.size - 1 && foldable(steps[target], map)) target++
            val step = steps[target]
            if (step.type == WayType.CONNECTOR) {
                finalWalk(route, steps.getOrNull(i - 1), steps.subList(i, steps.size), along, map, speech)?.let { out += it.copy(stepIndex = i) }
                break
            }
            val boundaryIdx = steps[i].startIndex
            val d = along.getOrElse(boundaryIdx) { 0.0 }
            val prev = steps.getOrNull(i - 1)
            val way = map.ways[step.wayId]
            val atLiftTop = prev?.type == WayType.LIFT
            val isLift = step.type == WayType.LIFT

            val incoming = heading(route.geometry, along, d - 60, d - 15)
            val turn: Turn
            val decision: Boolean
            if (step.riding) {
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
            if (decision) {
                // An unnamed piece of slope goes by the run it belongs to, else by where it leads.
                val called = UnnamedSlopes.resolve(steps, target, map)
                val named = called.run ?: way
                val name = called.text(speech) ?: named?.let { speech.name(it) } ?: step.title
                val prevWay = if (i > 0) UnnamedSlopes.resolve(steps, i - 1, map).let { it.run ?: map.ways[steps[i - 1].wayId] } else null
                val sameSlope = !isLift && prevWay != null && prevWay.type == WayType.PISTE && named != null &&
                    (named.name ?: named.ref) != null && named.name == prevWay.name && named.ref == prevWay.ref
                val text = when {
                    step.riding -> speech.t("Ride $name to the top.", "Urcați cu $name până sus.")
                    i == 0 && !isLift -> speech.t("Start down $name.", "Porniți pe $name.") + (way?.hint?.let { speech.t(" Look for $it.", " Reper: $it.") } ?: "")
                    sameSlope && turn != Turn.STRAIGHT -> capitalize(speech.t("${verbOf(turn, false).substringBefore(" onto")} to stay on $name.",
                        "${verbOf(turn, true).substringBefore(" spre").substringBefore(" pe")} ca să rămâneți pe $name."))
                    sameSlope -> null // just a new OSM segment of the same slope
                    else -> phrase(turn, isLift, atLiftTop, name, way, liftNeighbours(map, way, step), ro)
                }
                if (text != null) {
                    val m = Maneuver(target, route.geometry[boundaryIdx], d, turn, isLift, atLiftTop, text,
                        "${if (step.riding) speech.t("Ride to the top", "Urcare până sus") else shortTurn(turn, isLift, ro)} · ${called.short(speech) ?: named?.let { speech.nickname(it) ?: speech.shortName(it) } ?: step.title}",
                        liftKind = if (isLift) LiftKind.of(way?.liftType) else null)
                    val last = out.lastOrNull()
                    // Junctions this close together are said in one breath: "Turn left, then keep right onto …".
                    if (last != null && !last.isLift && d - last.distanceAlong < CHAIN) {
                        out[out.size - 1] = last.copy(text = last.text.removeSuffix(".") + speech.t(", then ", ", apoi ") +
                            text.replaceFirstChar { it.lowercaseChar() })
                    } else out += m
                }
            }
            i = target + 1
        }
        return out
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
        val lead = if (fromSlope) speech.t("Leave the slope and walk", "Ieșiți de pe pârtie și mergeți pe jos") else speech.t("Walk", "Mergeți pe jos")
        val text = if (lift != null) speech.t("$lead the last $m m to the top station of ${speech.name(lift)}.",
            "$lead ultimii $m m, până la stația de sus: ${speech.name(lift)}.")
            else speech.t("$lead the last $m m to your destination.", "$lead ultimii $m m, până la destinație.")
        val short = speech.t("Walk $m m", "Pe jos $m m") + (lift?.let { " · ${speech.t("Top station", "Stația de sus")} ${speech.nickname(it) ?: speech.shortName(it)}" } ?: "")
        val startIdx = tail.first().startIndex
        return Maneuver(0, route.geometry.getOrElse(startIdx) { at }, along.getOrElse(startIdx) { 0.0 }, Turn.STRAIGHT,
            isLift = false, atLiftTop = false, text = text, short = short)
    }

    /** "the Fortini chairlift", "red 53, Lupului". */
    fun spokenName(way: MapWay): String = Speech.EN.officialName(way)

    /** Not worth an instruction of its own: a walk/skate, or a few metres of unnamed slope. */
    private fun foldable(step: RouteStep, map: ResortMap): Boolean = step.type == WayType.CONNECTOR ||
        (step.type == WayType.PISTE && step.distance < UnnamedSlopes.SHORT && map.ways[step.wayId]?.isNamed == false)

    private fun phrase(turn: Turn, isLift: Boolean, atTop: Boolean, name: String, way: MapWay?, neighbours: Boolean, ro: Boolean): String {
        val prefix = if (!atTop) "" else if (ro) "Sus, " else "At the top, "
        if (isLift) {
            val where = when (turn) {
                Turn.LEFT, Turn.KEEP_LEFT -> if (ro) ", pe stânga" else ", on your left"
                Turn.RIGHT, Turn.KEEP_RIGHT -> if (ro) ", pe dreapta" else ", on your right"
                Turn.STRAIGHT -> if (ro) ", drept înainte" else ", straight ahead"
            }
            val look = way?.hint?.let {
                if (ro) " Reper: $it." else " It's the one with ${it.removePrefix("the one with ").removePrefix("with ")}."
            } ?: if (neighbours && way != null) describe(way, ro)?.let { if (ro) " $it" else " It's the $it." } else null
            return capitalize("$prefix${if (ro) "luați" else "take"} $name$where.") + (look ?: "")
        }
        val verb = verbOf(turn, ro)
        val look = way?.hint?.let { if (ro) " Reper: $it." else " Look for $it." } ?: ""
        return capitalize("$prefix$verb $name.") + look
    }

    private fun verbOf(turn: Turn, ro: Boolean) = if (ro) when (turn) {
        Turn.STRAIGHT -> "continuați pe"
        Turn.KEEP_LEFT -> "țineți stânga spre"
        Turn.KEEP_RIGHT -> "țineți dreapta spre"
        Turn.LEFT -> "virați la stânga pe"
        Turn.RIGHT -> "virați la dreapta pe"
    } else when (turn) {
        Turn.STRAIGHT -> "continue onto"
        Turn.KEEP_LEFT -> "keep left onto"
        Turn.KEEP_RIGHT -> "keep right onto"
        Turn.LEFT -> "turn left onto"
        Turn.RIGHT -> "turn right onto"
    }

    /** Features that tell a lift apart from its neighbours: "6-seater with a bubble" / "Are 6 locuri și cupolă." */
    private fun describe(way: MapWay, ro: Boolean): String? {
        val n = way.occupancy
        if (ro) return when {
            way.bubble == true && n != null -> "Are $n locuri și cupolă."
            way.bubble == true -> "Are cupolă."
            way.bubble == false && n != null -> "Are $n locuri, fără cupolă."
            n != null -> "Are $n locuri."
            else -> null
        }
        val seats = n?.let { "$it-seater" }
        return when {
            way.bubble == true && seats != null -> "$seats with a bubble"
            way.bubble == true -> "${way.liftType?.displayName ?: "lift"} with a bubble"
            way.bubble == false && seats != null -> "$seats without a bubble"
            seats != null -> seats
            else -> null
        }
    }

    private fun liftNeighbours(map: ResortMap, way: MapWay?, step: RouteStep): Boolean {
        if (way?.type != WayType.LIFT) return false
        val bottom = way.geometry.first()
        return map.ways.values.any { it.type == WayType.LIFT && it.id != way.id && it.geometry.first().distanceTo(bottom) < NEIGHBOUR_LIFT_RADIUS }
    }

    private fun shortTurn(turn: Turn, isLift: Boolean, ro: Boolean): String = if (ro) when {
        isLift -> when (turn) {
            Turn.LEFT, Turn.KEEP_LEFT -> "Urcare pe stânga"
            Turn.RIGHT, Turn.KEEP_RIGHT -> "Urcare pe dreapta"
            Turn.STRAIGHT -> "Urcare înainte"
        }
        else -> when (turn) {
            Turn.STRAIGHT -> "Înainte"
            Turn.KEEP_LEFT -> "Țineți stânga"
            Turn.KEEP_RIGHT -> "Țineți dreapta"
            Turn.LEFT -> "Stânga"
            Turn.RIGHT -> "Dreapta"
        }
    } else when {
        isLift -> when (turn) {
            Turn.LEFT, Turn.KEEP_LEFT -> "Lift on left"
            Turn.RIGHT, Turn.KEEP_RIGHT -> "Lift on right"
            Turn.STRAIGHT -> "Lift ahead"
        }
        else -> when (turn) {
            Turn.STRAIGHT -> "Straight on"
            Turn.KEEP_LEFT -> "Keep left"
            Turn.KEEP_RIGHT -> "Keep right"
            Turn.LEFT -> "Turn left"
            Turn.RIGHT -> "Turn right"
        }
    }

    /** Headings of the other ways the skier could take at [node]. */
    private fun alternatives(map: ResortMap, node: Int, step: RouteStep, prev: RouteStep?): List<Double> {
        val here = map.nodes[node]
        return map.edges.filter { e ->
            e.from == node && e.wayId != step.wayId && e.wayId != prev?.wayId &&
                map.ways[e.wayId]?.type != WayType.CONNECTOR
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
        }
        val mins = speech.minutes(route.duration)
        return Announcement(speech.t("Route to $destinationName. About $mins.", "Traseu spre $destinationName. Aproximativ $mins.") + then,
            Announcement.Kind.START, first?.turn, first?.short)
    }

    fun update(position: Coordinate, speed: Double?): Announcement? {
        if (arrived) return null
        progress = project(position)
        if (total - progress < 40 || position.distanceTo(route.geometry.lastOrNull() ?: position) < 40) {
            arrived = true
            return Announcement(speech.t("You've arrived at $destinationName.", "Ați ajuns la $destinationName."), Announcement.Kind.ARRIVE)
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
                return Announcement(m.text, Announcement.Kind.ACT, m.turn, m.short)
            }
            if (remaining <= prepareAt && k !in prepared && remaining > actAt + 40) {
                prepared += k
                val lead = if (m.atLiftTop) "" else speech.t("In ", "În ") + speech.distance(remaining) + ", "
                val text = if (lead.isEmpty()) m.text else lead + m.text.replaceFirstChar { it.lowercaseChar() }
                return Announcement(text, Announcement.Kind.PREPARE, m.turn, m.short)
            }
            break // only the next maneuver matters
        }
        return null
    }

    /** "What's next?" on request. */
    fun repeat(): Announcement {
        val m = next ?: return Announcement(speech.t("Keep going to $destinationName.", "Continuați spre $destinationName."), Announcement.Kind.INFO)
        val d = m.distanceAlong - progress
        return Announcement(speech.t("In ", "În ") + speech.distance(d) + ", " + m.text.replaceFirstChar { it.lowercaseChar() }, Announcement.Kind.INFO, m.turn, m.short)
    }

    fun eta(): Announcement {
        val mins = speech.minutes(remainingSeconds)
        return Announcement(speech.t("About $mins to $destinationName.", "Aproximativ $mins până la $destinationName."), Announcement.Kind.INFO)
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

        fun rerouteIn(speech: Speech) = Announcement(speech.t("New route.", "Traseu nou."), Announcement.Kind.REROUTE)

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
            return towards?.let { sp.t("$bare towards ${sp.officialName(it)}", "$bare către ${sp.officialName(it)}") } ?: bare
        }

        /** Card form: "Blue slope towards Chairlift 5 Vigo" / "Pârtie albastră către Telescaun 5 Vigo". */
        fun short(sp: Speech): String? {
            if (run != null || way == null || way.type != WayType.PISTE || way.isNamed) return null
            val bare = sp.shortName(way)
            return towards?.let { sp.t("$bare towards ${sp.shortName(it)}", "$bare către ${sp.shortName(it)}") } ?: bare
        }

        private fun bare(sp: Speech, way: MapWay): String {
            val d = way.signedDifficulty
            return if (sp.isRomanian) (d?.let { "pârtia ${Speech.roColour(it)}" } ?: "pârtia")
            else "the ${d?.colorName ?: "unmarked"} slope"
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
