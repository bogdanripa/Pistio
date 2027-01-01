package app.pistio.core.routing

import app.pistio.core.live.LiveBoard
import app.pistio.core.Coordinate
import app.pistio.core.Geo
import app.pistio.core.i18n.Speech
import app.pistio.core.map.STREET_DETOUR
import app.pistio.core.map.VILLAGE_LINK
import app.pistio.core.map.VILLAGE_WALK
import app.pistio.core.map.Village
import app.pistio.core.map.VillagePart
import app.pistio.core.map.Elevation
import app.pistio.core.map.MapEdge
import app.pistio.core.map.OperatingStatus
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** How a skier moves: which slopes they accept and how fast they ski them. */
@Serializable
data class SkierProfile(
    val maxDifficulty: PisteDifficulty,
    /** Average speed along the slope (m/s), incl. turns and short pauses, at their level. */
    val cruisingSpeed: Double,
    /** Route over slopes whose difficulty the map doesn't know. */
    val allowUnknownDifficulty: Boolean = true,
    /** "Avoid black slopes": never on these (unless there is no other way, see [Router.routeRespecting]). */
    val avoid: Set<PisteDifficulty> = emptySet(),
    /** "Prefer red over black": these only when they save a lot of time. */
    val preferAvoid: Set<PisteDifficulty> = emptySet(),
    /** This skier's own pace per slope colour ([PaceBook.key]): 1.15 is 15% faster than the level's speed. */
    val pace: Map<String, Double> = emptyMap(),
    /** This skier's walking and skating pace on connectors, as a multiple of the default. */
    val walkPace: Double = 1.0,
    /** This skier's typical dead time at the bottom of each lift type (s), by [LiftType.osmValue]. */
    val liftDeadTime: Map<String, Double> = emptyMap(),
    /** This skier's own measured ride, bottom to top (s), per lift way id ([PaceBook.liftRides]). */
    val liftRide: Map<String, Double> = emptyMap(),
    /** This skier's own measured queues per lift way id, by local half hour ([PaceBook.liftQueueLog]). */
    val liftWaitLog: Map<String, List<OwnWait>> = emptyMap(),
) {
    fun accepts(d: PisteDifficulty?): Boolean =
        if (d == null) allowUnknownDifficulty else d <= maxDifficulty && d != PisteDifficulty.FREERIDE && d !in avoid

    /** Routing cost multiplier: a slope the skier would rather not take counts as [PREFER_AVOID_FACTOR] times longer. */
    fun weight(d: PisteDifficulty?): Double = if (d != null && d in preferAvoid) PREFER_AVOID_FACTOR else 1.0

    /** The same skier with the hard "avoid" lifted (no other way down). */
    fun relaxed(): SkierProfile = copy(avoid = emptySet(), preferAvoid = preferAvoid + avoid, maxDifficulty = PisteDifficulty.EXPERT)

    /** Slower on slopes near the skier's limit. */
    fun speedOn(d: PisteDifficulty?): Double = levelSpeedOn(d) * (pace[PaceBook.key(d)] ?: 1.0)

    /**
     * Along a skiable connector (a station exit, a short gap between slopes, a cat track): skied or skated,
     * well below cruising speed, never slower than walking. Measured ~3.2 m/s for an advanced skier.
     */
    val skateSpeed: Double get() = maxOf(Router.CONNECTOR_SPEED, cruisingSpeed * CONNECTOR_SKI_FACTOR)

    /** [speedOn] for the level alone, before this skier's own pace. */
    fun levelSpeedOn(d: PisteDifficulty?): Double {
        if (d == null) return cruisingSpeed * 0.85
        return when (maxDifficulty.ordinal - d.ordinal) {
            in Int.MIN_VALUE..0 -> cruisingSpeed * 0.75
            1 -> cruisingSpeed
            else -> cruisingSpeed * 1.1
        }
    }

    companion object {
        // Speeds along the mapped slope line, turns and short stops included. ADVANCED was calibrated on recorded
        // days at Madonna di Campiglio (EtaCalibrationTest): blues and reds ~7.5–7.8 m/s, blacks ~6.2, moved halfway
        // from the old 9.0; INTERMEDIATE moved by half as much, as nobody has measured it yet.
        val BEGINNER = SkierProfile(PisteDifficulty.EASY, 3.5, allowUnknownDifficulty = false)
        val INTERMEDIATE = SkierProfile(PisteDifficulty.INTERMEDIATE, 5.5)
        val ADVANCED = SkierProfile(PisteDifficulty.EXPERT, 7.8)
        const val PREFER_AVOID_FACTOR = 4.0
        /** [skateSpeed] as a share of cruising speed (raw fit 0.42–0.47 on recorded days, taken a little under). */
        const val CONNECTOR_SKI_FACTOR = 0.40
    }
}

/** Live conditions that affect routing. Times are epoch seconds. */
data class RoutingConditions(
    val now: Double,
    /** When the skier sets off: lift waits are looked up for the time each lift is reached. */
    val departAt: Double = now,
    /** When each lift opens and closes today (null: no limit). */
    val liftHours: LiftHours? = null,
    /** Reported or measured queue (s) per lift way id: replaces the default dead time when longer. */
    val queueDelay: Map<String, Double> = emptyMap(),
    /** Lift ids whose [queueDelay] is live (skiers measured or reported it in the last half hour). */
    val liveQueues: Set<String> = emptySet(),
    /** Closed for now because skiers say so, on top of [app.pistio.core.map.MapWay.status]. */
    val closedWays: Set<String> = emptySet(),
    /** What the resort itself says; its closures are [closedByResort]. */
    val board: LiveBoard? = null,
    /** When each live wait in [queueDelay] was measured (lift way id → epoch s); unknown means just now. */
    val liveWaitAt: Map<String, Double> = emptyMap(),
    /** The usual wait (s) per lift way id per [LiftWaits.slotKey] ("we-21"), from what skiers measured before. */
    val typicalWaits: Map<String, Map<String, Double>> = emptyMap(),
    /** The crowd's median ride, bottom to top (s), per lift way id. */
    val liftRides: Map<String, Double> = emptyMap(),
    /** Time zone for [typicalWaits] slots (the resort's); null: this device's. */
    val timeZone: String? = null,
    /** How busy the area is today against usual (1.4: waits 40% longer), from today's live samples. */
    val todayFactor: Double? = null,
    /** The same per lift, where that lift has its own samples today. */
    val liftTodayFactors: Map<String, Double> = emptyMap(),
    /** Today's remaining half hours: the usual wait × today's factor, per lift id per slot key; beats [typicalWaits]. */
    val forecastWaits: Map<String, Map<String, Double>> = emptyMap(),
    /** Ways to go round when another way will do, per way id: how many times longer they count ([Router.options]). */
    internal val wayWeights: Map<String, Double> = emptyMap(),
    /** The start is a spot picked on the map, on foot: under a cable isn't on the lift ([Router.pickedStart]). */
    internal val onFoot: Boolean = false,
) {
    /** Closed for now because the resort says so. Apart from [closedWays], so each closure keeps its reason. */
    val closedByResort: Set<String> by lazy { board?.closedWays(now).orEmpty() }

    /** Closed for now, whoever says so. Not the lifts outside their hours ([liftHours]), nor what's closed for good. */
    val closedForNow: Set<String> get() = closedWays + closedByResort
    fun isClosedForNow(wayId: String): Boolean = wayId in closedWays || wayId in closedByResort

    /** As if nothing were closed just for now. The lifts' hours and what's closed for good still count. */
    fun ignoringClosedForNow(): RoutingConditions = copy(closedWays = emptySet(), board = null)

    /** The same with [ids] gone round wherever there's another way ("avoid the Fortini chair"). */
    fun goingRound(ids: Set<String>): RoutingConditions =
        if (ids.isEmpty()) this else copy(wayWeights = wayWeights + ids.associateWith { GO_ROUND })

    /** How much busier than usual [liftId] is today (its own factor, else the area's); null when nobody knows. */
    fun todayFactorFor(liftId: String): Double? = liftTodayFactors[liftId] ?: todayFactor

    /** "Busier than usual today (×1.4)" / "Quieter than usual today (×0.7)"; null within 15% of usual. */
    fun busyLine(liftId: String, sp: app.pistio.core.i18n.Speech): String? {
        val f = todayFactorFor(liftId) ?: return null
        if (kotlin.math.abs(f - 1) < 0.15) return null
        val r = kotlin.math.round(f * 10).toInt()
        val x = "×${r / 10}${sp.texts.decimalSeparator}${r % 10}"
        return if (f > 1) sp.texts.busierThanUsualToday(x)
        else sp.texts.quieterThanUsualToday(x)
    }

    /** Looked up once: a route asks for it at every lift stretch, and each lookup reads the time zone's rules again. */
    val zone: kotlinx.datetime.TimeZone by lazy {
        timeZone?.let { runCatching { kotlinx.datetime.TimeZone.of(it) }.getOrNull() } ?: kotlinx.datetime.TimeZone.currentSystemDefault()
    }

    private companion object {
        /** Not closed: when it's the only way up, it's still the way. */
        const val GO_ROUND = 20.0
    }
}

/** One instruction: "Ski Red 53 — 1.2 km, ~4 min". */
@Serializable
data class RouteStep(
    val wayId: String,
    val title: String,
    val type: WayType,
    val distance: Double,
    val duration: Double,
    val endCoordinate: Coordinate,
    /** Indices into [Route.geometry] where this step starts and ends. */
    val startIndex: Int = 0,
    val endIndex: Int = 0,
    /** Graph nodes where this step starts and ends (decision points for guidance). */
    val startNode: Int = -1,
    val endNode: Int = -1,
    /** Lifts: the expected wait before boarding (s), part of [duration]. */
    val wait: Double = 0.0,
    /** Lifts: [wait] comes from skiers waiting there now, not a typical figure. */
    val liveWait: Boolean = false,
    /** Lifts: where [wait] comes from, a [WaitSource.key] ("live", "usual", "own", "personal", "default"). */
    val waitSource: String = "",
    /** Lifts: when the skier gets there (epoch s); a "usual" wait is the one for this half hour. */
    val waitAt: Double = 0.0,
    /** Lifts: the skier is already riding it (the route was asked for on the chair); just ride on to the top. */
    val riding: Boolean = false,
    /** Lifts: the next section of the lift before, without getting off at the middle station. */
    val stayOn: Boolean = false,
    /** Lifts: ridden from the top down. */
    val down: Boolean = false,
) {
    companion object {
        /** [wayId] of the walk from where the skier is to where the network starts (not a way on the map). */
        const val TO_START = "to-start"
    }

    val instruction: String
        get() = when (type) {
            WayType.LIFT -> "Take $title"
            WayType.PISTE -> "Ski $title"
            WayType.CONNECTOR -> title
        }
}

@Serializable
data class Route(
    val steps: List<RouteStep>,
    /** Seconds. */
    val duration: Double,
    val distance: Double,
    val geometry: List<Coordinate>,
    val destinationNode: Int,
    /** Slopes on this route the skier asked to avoid, the hardest first: there was no other way ("Only way down includes black 12"). */
    val avoidedSlopes: List<String> = emptyList(),
    /** The colours of [avoidedSlopes]: the app asks before it sends anyone there ([RouteAdvice.askAnyway]). */
    val avoidedColours: List<PisteDifficulty> = emptyList(),
    /** Its lifts aren't running at this time: this is the way for when they open ([RouteAdvice.closedLine] says why). */
    val liftsClosed: Boolean = false,
    /** With [liftsClosed]: they open later today, at this time ("08:30"). */
    val liftsOpenAt: String? = null,
    /** With [liftsClosed]: only going by the usual closing time, as nobody knows the hours here. */
    val liftsClosedAssumed: Boolean = false,
) {
    /** "Red 53 → Chairlift Fortini → Blue 12", each once when it comes in several pieces. */
    val summary: String
        get() = steps.filter { it.type != WayType.CONNECTOR }.map { it.title }
            .let { t -> t.filterIndexed { i, x -> i == 0 || t[i - 1] != x } }.joinToString(" → ")
}

/** Shortest-time tree from one start; reuse it to route to many destinations. */
class ShortestPathTree internal constructor(
    /** Seconds to each node along the way picked. */
    internal val time: DoubleArray,
    internal val viaEdge: IntArray,
    internal val startEdge: Map<Int, Int>,
    /** What the walks on that way weigh ([Router.walkWeight]), by node. */
    private val onFoot: DoubleArray,
) {
    fun isReachable(node: Int): Boolean = time[node].isFinite()
    /** Seconds from the start to [node]. */
    fun costTo(node: Int): Double = time[node]
    /** [costTo], and what the walks on the way weigh: for choosing between places. */
    fun effortTo(node: Int): Double = time[node] + onFoot[node]
}

/** [Router.pickedStart]: [at], [walk] metres from the slopes (0: on them), [moved] metres from the spot that was picked. */
data class PickedStart(val at: Coordinate, val walk: Double, val moved: Double)

/** Dijkstra over the directed piste/lift graph; edge costs are travel times in seconds. */
class Router(val map: ResortMap) {
    companion object {
        /** From a hotel or the village, how far Pistio will send you on foot to reach the slopes (m). */
        const val WALK_RADIUS = 2_500.0
        /** A lift bottom this close (m) means you're at a base area... */
        const val STATION_RADIUS = 200.0
        /** This close (m) to something on the map, the skier is at its height. */
        private const val NEARBY = 100.0
        /** ...where Pistio will send you on foot to another lift ([VILLAGE_WALK]), in ski boots (m/s). */
        const val VILLAGE_WALK_SPEED = 1.1
        /** Lifts of one village are about level: this much (m) up between them, or this share of the way. */
        private const val STATION_CLIMB = 60.0
        /** Flat enough to walk in ski boots: up or down no more than this (m), or this share of the way. */
        private const val FLAT = 12.0
        private const val FLAT_GRADE = 0.04
        /** A walk or skate this long (m) whose heights aren't known counts this many times longer: it may well be a climb. */
        private const val UNKNOWN_WALK = 150.0
        private const val UNKNOWN_WALK_FACTOR = 2.5
        private const val STATION_GRADE = 0.12
        /** [options]: how many ways to offer at most, */
        const val MAX_OPTIONS = 3
        private const val OPTION_SEARCHES = 9
        /** how much slower than the best one (times, or seconds on a short way), */
        private const val OPTION_SLOWER = 1.35
        private const val OPTION_LATER = 480.0
        /** how much more walking (m), past the few metres of each walk, */
        private const val OPTION_WALK = 20.0
        /** and what makes one another way: this far (m) from the others for at least this share of its length. */
        private const val OTHER_WAY = 250.0
        private const val OTHER_SHARE = 0.25
        /** Leaving a slope to come back to it saves less than this (s)? Then the way stays on the slope. */
        const val STAY_ON_SLOPE = 60.0
        /** A start picked on the map this close (m) to a slope, path or lift station is moved onto it. */
        const val PICK_SNAP = 150.0
        /** A route whose first point is further than this (m) from the skier gets a walk to it in front. */
        const val START_SNAP = 10.0
        /** Walking in ski boots (m/s): footpaths, stairs, back across a station area ([SkierProfile.skateSpeed] skis the rest). */
        const val CONNECTOR_SPEED = 1.7
        /** Riding a lift down counts this many times longer when picking the way: people come to ski, and take it when the slope isn't for them. */
        const val RIDE_DOWN_FACTOR = 2.5
        /** Up to a station this close (m) is getting on a lift, not a walk up ([options]). */
        private const val SHORT_CLIMB = 100.0
        /** This much slope (m) between two walks and they're two walks. */
        private const val REAL_RUN = 100.0
        /** The ropes and carpets of the learners' area aren't how people get about: they count this many times longer. */
        private val LEARNERS = setOf(app.pistio.core.map.LiftType.ROPE_TOW, app.pistio.core.map.LiftType.MAGIC_CARPET)
        const val LEARNERS_FACTOR = 4.0
        /** Walking with the skis on the shoulder to another lift of the village, the same way: not to save two minutes. */
        const val CARRY_FACTOR = 2.0
        /** A walk that probably goes up, steeper than this (rise over length), counts this many times longer: a lift is there for that. */
        const val LIKELY_CLIMB = 0.08
        const val LIKELY_CLIMB_FACTOR = 2.5
        /** A straight line the map doesn't know as a way, steeper than this down (drop over length) and longer than [OFF_PISTE_DROP] m of drop, ... */
        const val OFF_PISTE_GRADE = 0.15
        const val OFF_PISTE_DROP = 15.0
        /** ... is off the slopes, not a skate: it counts this many times longer when picking the way. */
        const val OFF_PISTE_FACTOR = 5.0
        /**
         * "We should only guide skiers to walk if there is really no other way. A few metres is obviously fine" (Bogdan,
         * 2027-01-01). So every metre of a walk past the first [FEW_METRES] weighs as much as [METRE_ON_FOOT] seconds of
         * slopes and lifts: 80 m is only the way when everything else takes some 20 minutes more.
         */
        const val FEW_METRES = 40.0
        const val METRE_ON_FOOT = 30.0
        /** Off a lift, the way out of its station comes on top of the few metres: nobody calls that a walk. */
        private const val STATION_EXIT = 20.0
        /** What a walk of [metres] weighs when picking the way (s), on top of its minutes. */
        fun walkWeight(metres: Double): Double = maxOf(0.0, metres - FEW_METRES) * METRE_ON_FOOT
        /**
         * The walk from where the skier stands to the network weighs less: in the village they have to walk anyway, and
         * the nearest gondola is the way, not a tour of the mountain that starts a street closer. To the lift they're
         * next to ([STATION_RADIUS]) it weighs nothing more: that may well be its queue.
         */
        private const val METRE_TO_START = 5.0
        private fun startWeight(metres: Double): Double = maxOf(0.0, metres - FEW_METRES) * METRE_TO_START
        /** A cat track of the map that goes down at least this steep (drop over length) is skied, not walked. */
        private const val GLIDE_GRADE = 0.03
    }

    /** The skier's language for step titles ("Red 53 Lupului" / "Roșie 53 Lupului"); the apps set it when it changes. */
    var speech: Speech = Speech.EN

    /** Walking / skating speed on connectors (m/s). */
    var connectorSpeed = CONNECTOR_SPEED
    private val outgoing: Array<MutableList<Int>> = Array(map.nodes.size) { mutableListOf() }

    init {
        map.edges.forEachIndexed { i, e -> outgoing[e.from] += i }
    }

    /** Where a way can start on foot: slopes, walks and lift stations, not a point of a cable up in the air. */
    private val startable: List<Int> by lazy {
        map.edges.filter { it.boardsLift || map.ways[it.wayId]?.isLift == false }.flatMap { if (it.boardsLift) listOf(it.from) else listOf(it.from, it.to) }.distinct()
    }

    /** Where lifts are boarded (bottom stations). */
    private val liftBoardingNodes: List<Int> by lazy { map.edges.filter { it.boardsLift }.map { it.from }.distinct() }

    /** Lifts that run both ways on the level (village links): neither way is "down". */
    private val levelLifts: Set<String> = app.pistio.core.map.ResortInfo.preset(map.id)?.twoWayLifts.orEmpty().map { "osm-way-$it" }.toSet()

    /** Edges of lifts ridden from the top down. */
    private val ridesDown: BooleanArray by lazy {
        BooleanArray(map.edges.size) { i ->
            val e = map.edges[i]
            val way = map.ways[e.wayId]
            way != null && way.isLift && way.bidirectional && way.id !in levelLifts && way.geometry.size >= 2 &&
                map.nodes[e.to].distanceTo(way.geometry.last()) > map.nodes[e.from].distanceTo(way.geometry.last())
        }
    }

    /** How much more than its minutes an edge weighs when picking the way ([edgeCost] with weighted = true has the rest). */
    private fun reluctance(i: Int): Double {
        val e = map.edges[i]
        val way = map.ways[e.wayId] ?: return 1.0
        return when {
            way.isLift -> if (ridesDown[i]) RIDE_DOWN_FACTOR else if (way.liftType in LEARNERS) LEARNERS_FACTOR else 1.0
            way.id.startsWith(VILLAGE_LINK) -> CARRY_FACTOR
            way.type == WayType.CONNECTOR && e.length > 0 -> {
                val drop = elevation.relativeHeight(e.from) - elevation.relativeHeight(e.to)
                when {
                    // edgeCost has the climbs that are beyond doubt; these are only likely, so they don't change the minutes.
                    !elevation.measured && e.length > UNKNOWN_WALK && way.provenance == app.pistio.core.map.Provenance.INFERRED -> UNKNOWN_WALK_FACTOR
                    -drop / e.length > LIKELY_CLIMB && elevation.climb(e.from, e.to) <= 0 -> LIKELY_CLIMB_FACTOR
                    way.provenance == app.pistio.core.map.Provenance.INFERRED && drop > OFF_PISTE_DROP && drop / e.length > OFF_PISTE_GRADE -> OFF_PISTE_FACTOR
                    else -> 1.0
                }
            }
            else -> 1.0
        }
    }

    /** Edges that are walked, or skated on the level: every connector but the cat tracks that go down. Not our own guessed links: nobody knows what's there. */
    private val onFootEdge: BooleanArray by lazy {
        BooleanArray(map.edges.size) { i ->
            val e = map.edges[i]
            val way = map.ways[e.wayId]
            way?.type == WayType.CONNECTOR && (way.walkOnly || way.provenance == app.pistio.core.map.Provenance.INFERRED || elevation.relativeHeight(e.from) - elevation.relativeHeight(e.to) < e.length * GLIDE_GRADE)
        }
    }

    /** Travel time for this skier, or null when the edge may not be used. */
    fun edgeCost(e: MapEdge, profile: SkierProfile, conditions: RoutingConditions, elapsed: Double, weighted: Boolean = true): Double? {
        val way = map.ways[e.wayId] ?: return null
        if (way.status == OperatingStatus.CLOSED || conditions.isClosedForNow(way.id)) return null
        return when (way.type) {
            WayType.PISTE -> if (!profile.accepts(way.difficulty)) null else e.length / profile.speedOn(way.difficulty) * (if (weighted) profile.weight(way.difficulty) else 1.0)
            WayType.LIFT -> {
                val t = way.liftType ?: return null
                var cost = rideTime(way, t, e, profile, conditions)
                if (e.boardsLift) {
                    cost += openingWait(way, conditions, elapsed) ?: return null
                    cost += LiftWaits.estimate(way, t, profile, conditions, elapsed).seconds + LiftWaits.UNLOAD
                }
                cost
            }
            WayType.CONNECTOR -> if (way.id.startsWith(VILLAGE_LINK)) e.length / VILLAGE_WALK_SPEED *
                Elevation.uphillTimeFactor(if (elevation.measured) maxOf(0.0, elevation.relativeHeight(e.to) - elevation.relativeHeight(e.from)) else 0.0, e.length) else {
                // Uphill is walked, skis or not: nobody skates up a climb. Tobler's pace for the minutes; for picking
                // the way, a climb in ski boots weighs more still, so a lift ending next door wins over a slog up.
                val climb = elevation.climb(e.from, e.to)
                if (climb > 0) {
                    val factor = if (weighted && !elevation.measured) Elevation.uphillRouteWeight(climb, e.length) else Elevation.uphillTimeFactor(climb, e.length)
                    e.length / (connectorSpeed * profile.walkPace) * factor
                } else e.length / ((if (way.walkOnly) connectorSpeed else maxOf(connectorSpeed, profile.skateSpeed)) * profile.walkPace)
            }
        }
    }

    /** Seconds until [lift] opens for a skier reaching it after [elapsed]; null when it's shut by then. */
    private fun openingWait(lift: app.pistio.core.map.MapWay, conditions: RoutingConditions, elapsed: Double): Double? =
        when (val b = conditions.liftHours?.boarding(lift, conditions.departAt + elapsed)) {
            null -> 0.0
            is LiftHours.Boarding.Yes -> b.wait
            else -> null
        }

    private val elevation: Elevation get() = map.elevation

    /** Worked out once and never changed: routes are asked for from more than one thread. */
    private val wayLength: Map<String, Double> by lazy { map.ways.values.filter { it.isLift }.associate { it.id to it.length } }

    /**
     * Riding edge [e] of lift [way]: its share of the whole ride, which is the crowd's median ride, else yours,
     * else the map's `aerialway:duration`, else length / the type's line speed. A ride far off the line speed
     * (a mis-tagged duration, a stop mid-ride) is not trusted.
     */
    private fun rideTime(way: app.pistio.core.map.MapWay, t: app.pistio.core.map.LiftType, e: MapEdge,
                         profile: SkierProfile, conditions: RoutingConditions): Double {
        val known = conditions.liftRides[way.id] ?: profile.liftRide[way.id] ?: way.rideTime
            ?: return e.length / t.lineSpeed
        val total = wayLength[way.id] ?: way.length
        if (total <= 0) return e.length / t.lineSpeed
        val nominal = total / t.lineSpeed
        if (known < nominal / 3 || known > nominal * 3) return e.length / t.lineSpeed
        return known * e.length / total
    }

    /** Tree from a GPS position; the skier is snapped onto the nearby network. */
    fun tree(from: Coordinate, profile: SkierProfile, conditions: RoutingConditions, snapRadius: Double = 150.0): ShortestPathTree {
        val seeds = mutableListOf<Seed>()
        val low = heightAt(from)
        val atLift = liftBoardingNodes.minByOrNull { map.nodes[it].distanceTo(from) }?.takeIf { map.nodes[it].distanceTo(from) <= STATION_RADIUS }
        fun walked(node: Int, time: Double, factor: Double = 1.0, metres: Double = map.nodes[node].distanceTo(from)) = Seed(node, time, metres = metres, weight =
            time * factor + (if (node == atLift) 0.0 else startWeight(metres)) + if (low != null) Elevation.climbOnFoot(elevation.relativeHeight(node) - low) else 0.0, low = low)
        (if (conditions.onFoot) startable.minByOrNull { map.nodes[it].distanceTo(from) } else map.nearestNode(from))?.let { n ->
            val d = map.nodes[n].distanceTo(from)
            if (d <= snapRadius) seeds += walked(n, d / connectorSpeed)
        }
        // Partway along the nearest edge: finish that edge first. A lift overhead isn't one while a slope is in reach:
        // at a restaurant under a gondola's cable you're next to the slope, not in the gondola ([routeFromLift] is for riders).
        var best: Triple<Int, Double, Double>? = null
        var bestIsLift = false
        map.edges.forEachIndexed { i, e ->
            val a = map.nodes[e.from]
            val b = map.nodes[e.to]
            val d = Geo.distanceToSegment(from, a, b)
            val lift = map.ways[e.wayId]?.isLift == true
            if (d <= 40 && !(lift && conditions.onFoot) && (best == null || (bestIsLift && !lift) || (bestIsLift == lift && d < best!!.second))) {
                bestIsLift = lift
                val total = a.distanceTo(b)
                best = Triple(i, d, if (total > 0) minOf(1.0, from.distanceTo(b) / total) else 0.0)
            }
        }
        best?.let { (i, _, frac) ->
            val e = map.edges[i]
            // Standing at a lift's bottom station is not riding it: board normally.
            val atBottom = e.boardsLift && map.nodes[e.from].distanceTo(from) < 50
            if (!atBottom) {
                val rest = e.copy(boardsLift = false)
                edgeCost(rest, profile, conditions, 0.0, weighted = false)?.let { t ->
                    val metres = if (onFootEdge[i]) e.length * frac else 0.0
                    seeds += Seed(e.to, t * frac, edgeCost(rest, profile, conditions, 0.0)!! * frac + walkWeight(metres), i, metres = metres, low = low.takeIf { map.ways[e.wayId]?.type == WayType.CONNECTOR })
                }
            }
        }
        // At a base area (a lift station close by): the other lifts in the village are a walk away, not a ski tour.
        // Without this, standing at one gondola sends you up it and around the mountain to reach the next one.
        if (atBase(from)) {
            val here = map.nearestNode(from)
            for (n in liftBoardingNodes) villageWalk(from, here, n)?.let { t -> seeds += walked(n, t, CARRY_FACTOR) }
        }
        if (seeds.isEmpty()) {
            // In the village, off the slopes: walk to the nearest bits of the network (lift bases usually).
            startable.asSequence()
                .map { it to map.nodes[it].distanceTo(from) }
                .filter { it.second <= WALK_RADIUS }
                .sortedBy { it.second }
                .take(12)
                .forEach { (n, d) -> seeds += walked(n, d / connectorSpeed) }
        }
        return dijkstra(seeds, profile, conditions)
    }

    /**
     * Where a way from [at], a spot picked on the map, would start: on the slope, path or lift station within
     * [PICK_SNAP], else at [at] itself with a walk to the slopes. Null further than [WALK_RADIUS] from them.
     */
    fun pickedStart(at: Coordinate): PickedStart? {
        var best: Coordinate? = null
        var far = PICK_SNAP
        fun look(c: Coordinate) { val d = c.distanceTo(at); if (d <= far) { far = d; best = c } }
        for (e in map.edges) {
            val way = map.ways[e.wayId] ?: continue
            if (way.isLift) { if (e.boardsLift) look(map.nodes[e.from]) }
            else if (way.type == WayType.PISTE || way.provenance != app.pistio.core.map.Provenance.INFERRED)
                look(Geo.nearestOnSegment(at, map.nodes[e.from], map.nodes[e.to]))
        }
        best?.let { return PickedStart(it, 0.0, far) }
        val walk = startable.minOfOrNull { map.nodes[it].distanceTo(at) } ?: return null
        return if (walk <= WALK_RADIUS) PickedStart(at, walk, 0.0) else null
    }

    private fun atBase(at: Coordinate): Boolean = liftBoardingNodes.any { map.nodes[it].distanceTo(at) <= STATION_RADIUS }

    /**
     * Seconds to walk through the village from [from] (nearest node [here]) to node [to]; null when that's too far, up
     * the mountain: a lift's other end is boarded there too, to ride down.
     */
    private fun villageWalk(from: Coordinate, here: Int?, to: Int): Double? {
        val d = map.nodes[to].distanceTo(from)
        if (d > VILLAGE_WALK) return null
        val rise = if (here != null) elevation.relativeHeight(to) - elevation.relativeHeight(here) else 0.0
        if (rise > maxOf(STATION_CLIMB, d * STATION_GRADE)) return null
        val climb = if (elevation.measured) maxOf(0.0, rise) else 0.0
        return d * STREET_DETOUR / VILLAGE_WALK_SPEED * Elevation.uphillTimeFactor(climb, d)
    }

    /** The terrain's height (m) at [at], next to a slope or walk of the map; null off the map, or when heights are only estimated. */
    private fun heightAt(at: Coordinate): Double? {
        if (!elevation.measured) return null
        val e = map.edges.asSequence().filter { map.ways[it.wayId]?.isLift == false }.minByOrNull { Geo.distanceToSegment(at, map.nodes[it.from], map.nodes[it.to]) } ?: return null
        val a = map.nodes[e.from]
        val b = map.nodes[e.to]
        if (Geo.distanceToSegment(at, a, b) > NEARBY) return null
        val t = at.distanceTo(a).let { d -> if (d > 0) d / (d + at.distanceTo(b)) else 0.0 }
        return elevation.relativeHeight(e.from) * (1 - t) + elevation.relativeHeight(e.to) * t
    }

    /** What the way up on foot from [from] to node [to] weighs (s). */
    private fun climbing(from: Coordinate, to: Int): Double = heightAt(from)?.let { Elevation.climbOnFoot(elevation.relativeHeight(to) - it) } ?: 0.0

    /** Whether it's flat from [here] to [to], or up a little ([climbing] weighs that): known to be, not just not known otherwise. */
    private fun isFlat(here: Int?, to: Int, metres: Double): Boolean = here != null && elevation.measured &&
        abs(elevation.relativeHeight(to) - elevation.relativeHeight(here)) <= maxOf(FLAT, metres * FLAT_GRADE)

    /** Where a search starts: [time] seconds to get to [node], and what they [weigh]; partway along [edge] when set. [low]: the height the walk there began at, [metres]: how long it is. */
    private class Seed(val node: Int, val time: Double, val weight: Double = time, val edge: Int? = null, val low: Double? = null, val metres: Double = 0.0)

    fun tree(fromNode: Int, profile: SkierProfile, conditions: RoutingConditions): ShortestPathTree =
        dijkstra(listOf(Seed(fromNode, 0.0)), profile, conditions)

    /**
     * Picks the way by weight (minutes, made longer by what this skier would rather not do), and keeps the real time
     * next to it: a lift's queue and closing time are for when the skier really gets there.
     */
    private fun dijkstra(seeds: List<Seed>, profile: SkierProfile, conditions: RoutingConditions): ShortestPathTree {
        val weight = DoubleArray(map.nodes.size) { Double.POSITIVE_INFINITY }
        val time = DoubleArray(map.nodes.size) { Double.POSITIVE_INFINITY }
        val via = IntArray(map.nodes.size) { -1 }
        val startEdge = HashMap<Int, Int>()
        // The lowest point of the walk a node was reached by: a climb is a climb, also in ten pieces of two metres.
        val low = DoubleArray(if (elevation.measured) map.nodes.size else 0)
        // Metres of slope since then: a few of them between two walks are still the same way up.
        val skied = DoubleArray(map.nodes.size)
        // Metres on foot in the walk a node was reached by: 80 m is 80 m, also in four pieces of twenty.
        val walked = DoubleArray(map.nodes.size)
        val onFoot = DoubleArray(map.nodes.size)
        val heap = MinHeap()
        for (s in seeds) {
            if (s.weight < weight[s.node]) {
                weight[s.node] = s.weight
                time[s.node] = s.time
                if (elevation.measured) low[s.node] = elevation.relativeHeight(s.node).let { minOf(it, s.low ?: it) }
                skied[s.node] = 0.0
                walked[s.node] = s.metres
                onFoot[s.node] = 0.0
                if (s.edge != null) startEdge[s.node] = s.edge else startEdge.remove(s.node)
                heap.push(s.weight, s.node)
            }
        }
        while (true) {
            val (c, n) = heap.pop() ?: break
            if (c > weight[n]) continue
            for (ei in outgoing[n]) {
                val e = map.edges[ei]
                val t = edgeCost(e, profile, conditions, time[n], weighted = false) ?: continue
                // Only slopes and climbs weigh differently in edgeCost: a lift's wait needn't be worked out twice.
                val lift = map.ways[e.wayId]?.isLift == true
                val w = (if (lift) t else edgeCost(e, profile, conditions, time[n]) ?: continue) * reluctance(ei) *
                    (conditions.wayWeights[e.wayId] ?: 1.0)
                val connector = map.ways[e.wayId]?.type == WayType.CONNECTOR
                val climb = if (connector && elevation.measured) Elevation.climbOnFoot(elevation.relativeHeight(e.to) - low[n]) - Elevation.climbOnFoot(elevation.relativeHeight(n) - low[n]) else 0.0
                val metres = walked[n] + if (onFootEdge[ei]) e.length else 0.0
                val walk = walkWeight(metres) - walkWeight(walked[n])
                val nc = c + w + maxOf(0.0, climb) + walk
                if (nc < weight[e.to]) {
                    skied[e.to] = if (connector) 0.0 else skied[n] + e.length
                    val rested = lift || skied[e.to] >= REAL_RUN
                    walked[e.to] = if (lift) -STATION_EXIT else if (rested) 0.0 else metres
                    if (elevation.measured) low[e.to] = elevation.relativeHeight(e.to).let { if (rested) it else minOf(it, low[n]) }
                    onFoot[e.to] = onFoot[n] + walk
                    weight[e.to] = nc
                    time[e.to] = time[n] + t
                    via[e.to] = ei
                    startEdge.remove(e.to)
                    heap.push(nc, e.to)
                }
            }
        }
        return ShortestPathTree(time, via, startEdge, onFoot)
    }

    /** Route to [node], merging consecutive edges of the same slope/lift into one step. */
    fun route(to: Int, tree: ShortestPathTree, profile: SkierProfile, conditions: RoutingConditions): Route? =
        route(to, tree, profile, conditions, 0.0)

    /**
     * [startAt]: seconds before this route starts (the rest of a lift ride), so waits and closing times are timed right.
     * [from]: where the skier stands, for the walk to where the network starts; without it that walk is left out.
     */
    internal fun route(to: Int, tree: ShortestPathTree, profile: SkierProfile, conditions: RoutingConditions, startAt: Double,
                      from: Coordinate? = null): Route? {
        if (!tree.isReachable(to)) return null
        val edgeIds = mutableListOf<Int>()
        var n = to
        var guard = 0
        while (tree.viaEdge[n] >= 0 && guard++ < map.edges.size) {
            val ei = tree.viaEdge[n]
            edgeIds += ei
            n = map.edges[ei].from
        }
        val partial = tree.startEdge[n]
        if (partial != null) edgeIds += partial
        edgeIds.reverse()
        stayOnSlopes(edgeIds, profile, conditions)
        // The walk to where the network starts, as the search counted it: it comes before the first queue.
        val walk = if (from != null && partial == null) tree.time[n] else 0.0

        val steps = mutableListOf<RouteStep>()
        val geometry = mutableListOf<Coordinate>()
        var elapsed = startAt + walk
        var distance = 0.0
        edgeIds.forEachIndexed { k, ei ->
            val e = map.edges[ei]
            val way = map.ways.getValue(e.wayId)
            // Real minutes here: preferences only steer the search, they don't make the ETA longer.
            val dt = if (k == 0 && partial != null) tree.time[e.to] else edgeCost(e, profile, conditions, elapsed, weighted = false) ?: 0.0
            elapsed += dt
            distance += e.length
            if (geometry.isEmpty()) geometry += map.nodes[e.from]
            geometry += map.nodes[e.to]
            val last = steps.lastOrNull()
            if (last != null && (last.wayId == e.wayId || (last.type == WayType.CONNECTOR && way.type == WayType.CONNECTOR))) {
                steps[steps.size - 1] = last.copy(distance = last.distance + e.length, duration = last.duration + dt,
                    endCoordinate = map.nodes[e.to], endIndex = geometry.size - 1, endNode = e.to)
            } else {
                val board = e.boardsLift && way.liftType != null
                val lift = way.isLift
                val w = if (board) LiftWaits.estimate(way, way.liftType!!, profile, conditions, elapsed - dt) else null
                steps += RouteStep(e.wayId, speech.shortName(way), way.type, e.length, dt, map.nodes[e.to],
                    startIndex = geometry.size - 2, endIndex = geometry.size - 1, startNode = e.from, endNode = e.to,
                    wait = (w?.seconds ?: 0.0) + if (board) openingWait(way, conditions, elapsed - dt) ?: 0.0 else 0.0,
                    liveWait = w?.source == WaitSource.LIVE,
                    waitSource = w?.source?.key ?: "", waitAt = w?.at ?: 0.0,
                    stayOn = lift && !board && last?.type == WayType.LIFT, down = lift && ridesDown[ei])
            }
        }
        val r = Route(steps, elapsed - startAt - walk, distance, geometry, to)
        return if (from == null) r else startingAt(r, from, partial != null, walk)
    }

    /** The slope an edge is on: its number, else its name; null off the named slopes. */
    private fun slopeOf(edge: Int): String? =
        map.ways[map.edges[edge].wayId]?.takeIf { it.type == WayType.PISTE }?.let { it.ref ?: it.name }

    /**
     * Blue 62, red 62a, blue 62 again, to win ten seconds, is a turn to miss and nothing gained: a way that leaves a
     * slope and comes back to it stays on it when that costs less than [STAY_ON_SLOPE].
     */
    private fun stayOnSlopes(edges: MutableList<Int>, profile: SkierProfile, conditions: RoutingConditions) {
        fun time(ids: List<Int>): Double? = ids.fold(0.0 as Double?) { sum, i ->
            edgeCost(map.edges[i], profile, conditions, 0.0, weighted = false)?.let { sum?.plus(it) }
        }
        var i = 0
        while (i < edges.size) {
            val slope = slopeOf(edges[i])
            if (slope == null || i + 1 >= edges.size || slopeOf(edges[i + 1]) == slope) { i++; continue }
            val untilLift = (i + 1 until edges.size).firstOrNull { map.ways[map.edges[edges[it]].wayId]?.isLift == true } ?: edges.size
            val back = (i + 2 until untilLift).firstOrNull { slopeOf(edges[it]) == slope }
            val along = back?.let { alongSlope(slope, map.edges[edges[i]].to, map.edges[edges[it]].from) }
            if (back != null && along != null) {
                val left = edges.subList(i + 1, back)
                val now = time(left)
                val then = time(along)
                if (now != null && then != null && then - now < STAY_ON_SLOPE) { left.clear(); edges.addAll(i + 1, along) }
            }
            i++
        }
    }

    /** The shortest way from one node to another on [slope] alone; null when it doesn't lead there. */
    private fun alongSlope(slope: String, from: Int, to: Int): List<Int>? {
        val far = hashMapOf(from to 0.0)
        val via = HashMap<Int, Int>()
        val heap = MinHeap()
        heap.push(0.0, from)
        while (true) {
            val (d, n) = heap.pop() ?: return null
            if (n == to) break
            if (d > far.getValue(n)) continue
            for (ei in outgoing[n]) {
                if (slopeOf(ei) != slope) continue
                val e = map.edges[ei]
                val nd = d + e.length
                if (nd < (far[e.to] ?: Double.POSITIVE_INFINITY)) { far[e.to] = nd; via[e.to] = ei; heap.push(nd, e.to) }
            }
        }
        val path = mutableListOf<Int>()
        var n = to
        while (n != from) { val ei = via.getValue(n); path += ei; n = map.edges[ei].from }
        return path.asReversed()
    }

    /**
     * The route begins where the skier is, never at a node the router snapped to a walk away (a lift's bottom station
     * seen from its queue): partway along the first edge the line starts at them; otherwise a short "walk / skate to
     * the start" ([RouteStep.TO_START], [walkS] seconds) is put in front. A route that starts 100 m away looks "off route" at once.
     */
    private fun startingAt(r: Route, from: Coordinate, partial: Boolean, walkS: Double): Route {
        if (r.geometry.isEmpty() || r.steps.isEmpty()) {
            // Nothing to ride or ski: it's a walk away (or right here).
            val there = map.nodes.getOrNull(r.destinationNode) ?: return r
            val metres = there.distanceTo(from)
            if (metres <= START_SNAP) return r
            val only = RouteStep(RouteStep.TO_START, "Walk / skate", WayType.CONNECTOR, metres, walkS, there, startIndex = 0, endIndex = 1, startNode = -1, endNode = r.destinationNode)
            return r.copy(steps = listOf(only), duration = walkS, distance = metres, geometry = listOf(from, there))
        }
        val first = r.geometry.first()
        val d = first.distanceTo(from)
        if (d <= START_SNAP) return r
        if (partial) return r.copy(geometry = listOf(from) + r.geometry.drop(1))
        val walk = RouteStep(RouteStep.TO_START, "Walk / skate", WayType.CONNECTOR, d, walkS, first,
            startIndex = 0, endIndex = 1, startNode = -1, endNode = r.steps.first().startNode)
        val steps = listOf(walk) + r.steps.map { it.copy(startIndex = it.startIndex + 1, endIndex = it.endIndex + 1) }
        return r.copy(steps = steps, duration = r.duration + walkS, distance = r.distance + d, geometry = listOf(from) + r.geometry)
    }

    /**
     * For a skier who isn't in the ski area yet: the way to [toNode] from a lift base, the ones nearest the
     * middle of the area first (that's where people usually arrive).
     */
    fun routeFromBase(toNode: Int, profile: SkierProfile, conditions: RoutingConditions): Route? {
        val middle = map.boundingBox?.center ?: return null
        val bases = map.ways.values.asSequence()
            .filter { it.isLift && it.geometry.isNotEmpty() }
            .map { it.geometry.first() }
            .sortedBy { it.distanceTo(middle) }
            .take(12)
        for (b in bases) directions(b, toNode, profile, conditions)?.let { return it }
        return null
    }

    /** [r], marked with why its first lift that isn't running keeps the skier from taking it now. */
    private fun shut(r: Route, hours: LiftHours, conditions: RoutingConditions): Route {
        var at = conditions.departAt
        for (s in r.steps) {
            val lift = map.ways[s.wayId]?.takeIf { it.isLift && !s.riding }
            when (val b = lift?.let { hours.boarding(it, at) }) {
                is LiftHours.Boarding.NotYet -> return r.copy(liftsClosed = true, liftsOpenAt = app.pistio.core.map.DayHours.clock(b.opens.opens))
                is LiftHours.Boarding.Closed -> return r.copy(liftsClosed = true, liftsClosedAssumed = b.assumed)
                is LiftHours.Boarding.Yes -> at += b.wait
                null -> {}
            }
            at += s.duration
        }
        return r.copy(liftsClosed = true)
    }

    /**
     * "Take me there": like [route], but after the lifts close it still gives the way (for when they open),
     * marked [Route.liftsClosed], rather than nothing.
     */
    fun directions(from: Coordinate, toNode: Int, profile: SkierProfile, conditions: RoutingConditions): Route? =
        route(from, toNode, profile, conditions)
            ?: conditions.liftHours?.let { h -> route(from, toNode, profile, conditions.copy(liftHours = null))?.let { shut(it, h, conditions) } }

    fun route(from: Coordinate, toNode: Int, profile: SkierProfile, conditions: RoutingConditions): Route? {
        val best = route(toNode, tree(from, profile, conditions), profile, conditions, 0.0, from)
        // The other end of the village is a walk, not up one lift and around the mountain.
        val here = map.nearestNode(from)
        val walk = if (atBase(from)) villageWalk(from, here, toNode) else null
        if (walk != null && (best == null || isFlat(here, toNode, map.nodes[toNode].distanceTo(from))) && (best == null || walk * CARRY_FACTOR + maxOf(startWeight(map.nodes[toNode].distanceTo(from)), climbing(from, toNode)) < best.duration)) return startingAt(Route(emptyList(), 0.0, 0.0, emptyList(), toNode), from, false, walk)
        return best ?: relaxedRoute(profile) { p -> route(toNode, tree(from, p, conditions), p, conditions, 0.0, from) }
    }

    /** Within this (m) of a lift's line while the live state says LIFT: riding that lift. */
    val RIDING_LINE = 30.0

    /**
     * The lift the skier is riding, when the live state says LIFT ([activity]) and [at] is on a lift's line; else null.
     * A piste under the line doesn't count: on a chair you're on the chair.
     */
    fun liftBeingRidden(at: Coordinate, activity: app.pistio.core.activity.ActivityKind?): app.pistio.core.map.MapWay? {
        if (activity != app.pistio.core.activity.ActivityKind.LIFT) return null
        return map.ways.values.asSequence()
            .filter { it.isLift && it.geometry.size >= 2 }
            .map { it to Geo.distanceToPath(at, it.geometry) }
            .filter { it.second <= RIDING_LINE }
            .minByOrNull { it.second }?.first
    }

    /** Like [route], but on a lift ([riding]) the way starts at its top: ride on, then the rest. */
    fun route(from: Coordinate, riding: app.pistio.core.map.MapWay?, toNode: Int, profile: SkierProfile, conditions: RoutingConditions): Route? =
        if (riding != null) routeFromLift(riding, from, toNode, profile, conditions) else route(from, toNode, profile, conditions)

    /** Like [directions], but on a lift ([riding]) the way starts at its top. */
    fun directions(from: Coordinate, riding: app.pistio.core.map.MapWay?, toNode: Int, profile: SkierProfile, conditions: RoutingConditions): Route? =
        if (riding == null) directions(from, toNode, profile, conditions)
        else routeFromLift(riding, from, toNode, profile, conditions)
            ?: conditions.liftHours?.let { h -> routeFromLift(riding, from, toNode, profile, conditions.copy(liftHours = null))?.let { shut(it, h, conditions) } }

    /**
     * The ways to [toNode] worth choosing from, the one Pistio picks ([directions]) first: at most [MAX_OPTIONS], each
     * taking the skier somewhere else for a good part of it (not the lift next door), none much slower
     * ([OPTION_SLOWER], [OPTION_LATER]). Empty when there is no way.
     *
     * The slopes and lifts of the ways found count longer and longer in the next search, which so finds a way round them.
     */
    fun options(from: Coordinate, riding: app.pistio.core.map.MapWay?, toNode: Int, profile: SkierProfile, conditions: RoutingConditions): List<Route> {
        val best = directions(from, riding, toNode, profile, conditions) ?: return emptyList()
        val found = mutableListOf(best)
        val low = if (riding == null) heightAt(from) else null
        val limit = maxOf(best.duration * OPTION_SLOWER, best.duration + OPTION_LATER)
        val weights = HashMap(conditions.wayWeights)
        var last = best
        repeat(OPTION_SEARCHES) {
            if (found.size == MAX_OPTIONS) return@repeat
            last.steps.filter { it.type != WayType.CONNECTOR && !it.riding }.map { it.wayId }.distinct()
                .forEach { weights[it] = (weights[it] ?: 1.0) * 1.4 }
            last = directions(from, riding, toNode, profile, conditions.copy(wayWeights = weights)) ?: return@repeat
            if (last.duration <= limit && last.liftsClosed == best.liftsClosed && last.avoidedSlopes.all { it in best.avoidedSlopes } &&
                onFoot(last) <= onFoot(best) + OPTION_WALK && climbs(last, low) <= climbs(best, low) &&
                found.all { elsewhere(last, it) }) found += last
        }
        return listOf(best) + found.drop(1).sortedBy { it.duration }.take(MAX_OPTIONS - 1)
    }

    /** The part of [village] that takes the least time to get to: from [from], or from the top of the lift being ridden. */
    fun nearestPart(from: Coordinate, riding: app.pistio.core.map.MapWay?, village: Village, profile: SkierProfile, conditions: RoutingConditions): VillagePart {
        if (village.parts.size == 1) return village.parts.single()
        val tree = riding?.geometry?.lastOrNull()?.let { map.nearestNode(it) }?.let { tree(it, profile, conditions) } ?: tree(from, profile, conditions)
        val here = map.nearestNode(from).takeIf { riding == null && atBase(from) }
        return village.parts.minBy { p ->
            val node = map.nearestNode(p.at) ?: return@minBy Double.POSITIVE_INFINITY
            minOf(tree.costTo(node), here?.takeIf { isFlat(it, node, p.at.distanceTo(from)) }?.let { villageWalk(from, it, node) } ?: Double.POSITIVE_INFINITY)
        }
    }

    /** The walks up of [r] worth the name (s, as they weigh): a way that has more of them than the best one isn't worth offering. */
    private fun climbs(r: Route, start: Double?): Double {
        if (!elevation.measured) return 0.0
        var sum = 0.0
        var i = 0
        while (i < r.steps.size) {
            val walk = r.steps.drop(i).takeWhile { it.type == WayType.CONNECTOR }
            i += walk.size + 1
            val end = walk.lastOrNull()?.endNode?.takeIf { it >= 0 } ?: continue
            val begin = walk.first().startNode.let { if (it >= 0) elevation.relativeHeight(it) else start } ?: continue
            if (walk.sumOf { it.distance } > SHORT_CLIMB) sum += Elevation.climbOnFoot(elevation.relativeHeight(end) - begin)
        }
        return sum
    }

    /** The metres of [r]'s walks past the few that are fine in each. */
    private fun onFoot(r: Route): Double {
        var sum = 0.0
        var walk = 0.0
        for (s in r.steps) if (s.type == WayType.CONNECTOR) walk += s.distance else { sum += maxOf(0.0, walk - FEW_METRES - STATION_EXIT); walk = 0.0 }
        return sum + maxOf(0.0, walk - FEW_METRES - STATION_EXIT)
    }

    /** Whether [a] goes far enough from [b]'s line, for long enough, to be another way there. */
    private fun elsewhere(a: Route, b: Route): Boolean {
        var away = 0.0
        for (i in 1 until a.geometry.size) {
            val p = a.geometry[i].let { Coordinate((a.geometry[i - 1].latitude + it.latitude) / 2, (a.geometry[i - 1].longitude + it.longitude) / 2) }
            if (Geo.distanceToPath(p, b.geometry) > OTHER_WAY) away += a.geometry[i - 1].distanceTo(a.geometry[i])
        }
        return away >= a.distance * OTHER_SHARE
    }

    /**
     * On [lift] at [at]: the rest of the ride to its top (time from where you are along the line and the lift's ride
     * time), then the way from the top station. Never from a piste or node under the line.
     */
    fun routeFromLift(lift: app.pistio.core.map.MapWay, at: Coordinate, toNode: Int, profile: SkierProfile, conditions: RoutingConditions): Route? {
        val line = lift.geometry
        val type = lift.liftType ?: return route(at, toNode, profile, conditions)
        // Going up, as far as anyone knows. The lift's own last node: at a middle station the cabin rides on.
        val top = map.edges.firstOrNull { it.wayId == lift.id && map.nodes[it.to] == line.last() }?.to ?: map.nearestNode(line.last()) ?: return null
        // Where along the line the skier is.
        var seg = 1
        var best = Double.POSITIVE_INFINITY
        for (i in 1 until line.size) {
            val d = Geo.distanceToSegment(at, line[i - 1], line[i])
            if (d < best) { best = d; seg = i }
        }
        val total = Geo.pathLength(line)
        val toTop = at.distanceTo(line[seg]) + Geo.pathLength(line.subList(seg, line.size))
        val left = if (total > 0) (toTop / total).coerceIn(0.0, 1.0) else 0.0
        val whole = rideTime(lift, type, MapEdge(top, top, lift.id, total, false), profile, conditions)
        val ride = whole * left + LiftWaits.UNLOAD
        val rideGeometry = listOf(at) + line.subList(seg, line.size).dropLast(1) + map.nodes[top]
        val rideStep = RouteStep(lift.id, speech.shortName(lift), WayType.LIFT, toTop, ride, map.nodes[top],
            startIndex = 0, endIndex = rideGeometry.lastIndex, startNode = -1, endNode = top, riding = true)
        fun plan(p: SkierProfile) = if (top == toNode || map.nodes[top] == map.nodes[toNode]) Route(emptyList(), 0.0, 0.0, emptyList(), toNode)
            else route(toNode, dijkstra(listOf(Seed(top, ride)), p, conditions), p, conditions, ride)
        val rest = plan(profile)
            ?: relaxedRoute(profile) { p -> plan(p) }
            ?: return null
        val shift = rideGeometry.lastIndex
        val steps = listOf(rideStep) + rest.steps.map { it.copy(startIndex = it.startIndex + shift, endIndex = it.endIndex + shift) }
        return rest.copy(steps = steps, duration = ride + rest.duration, distance = toTop + rest.distance,
            geometry = rideGeometry + rest.geometry.drop(1))
    }

    /**
     * "Avoid black slopes" is firm, unless there is no other way at all: then the route is given anyway, naming
     * the slopes the skier wanted to avoid so the app can warn about them.
     */
    private fun relaxedRoute(profile: SkierProfile, plan: (SkierProfile) -> Route?): Route? {
        if (profile.avoid.isEmpty() && profile.maxDifficulty == PisteDifficulty.EXPERT) return null
        val r = plan(profile.relaxed()) ?: return null
        // By the colour of the piece itself: a black stretch of a slope that's signed red is what a "no" to blacks is about.
        val avoided = r.steps.filter { it.type == WayType.PISTE }.mapNotNull { map.ways[it.wayId] }
            .filter { it.difficulty != null && !profile.accepts(it.difficulty) }
        val names = avoided.sortedByDescending { it.difficulty }.map { speech.shortName(it.copy(slopeDifficulty = null)) }.distinct()
        val colours = avoided.mapNotNull { it.difficulty }
        return r.copy(avoidedSlopes = names, avoidedColours = colours.distinct().sorted())
    }
}

internal class MinHeap {
    private var keys = DoubleArray(64)
    private var vals = IntArray(64)
    private var size = 0

    fun push(k: Double, v: Int) {
        if (size == keys.size) { keys = keys.copyOf(size * 2); vals = vals.copyOf(size * 2) }
        var i = size++
        keys[i] = k; vals[i] = v
        while (i > 0) {
            val p = (i - 1) / 2
            if (keys[p] <= keys[i]) break
            swap(p, i); i = p
        }
    }

    fun pop(): Pair<Double, Int>? {
        if (size == 0) return null
        val top = keys[0] to vals[0]
        size--
        if (size > 0) {
            keys[0] = keys[size]; vals[0] = vals[size]
            var i = 0
            while (true) {
                val l = 2 * i + 1
                val r = l + 1
                var m = i
                if (l < size && keys[l] < keys[m]) m = l
                if (r < size && keys[r] < keys[m]) m = r
                if (m == i) break
                swap(i, m); i = m
            }
        }
        return top
    }

    private fun swap(a: Int, b: Int) {
        val k = keys[a]; keys[a] = keys[b]; keys[b] = k
        val v = vals[a]; vals[a] = vals[b]; vals[b] = v
    }
}

/** What a skier thinks of a slope colour: "avoid black slopes", "prefer red over black". */
enum class SlopeChoice {
    ALLOW, PREFER_AVOID, AVOID;

    fun label(s: app.pistio.core.i18n.Speech): String = when (this) {
        ALLOW -> s.texts.fine
        PREFER_AVOID -> s.texts.ratherNot
        AVOID -> s.texts.avoid
    }
}

/** What they ride. Asked with the level when getting started, then only in Settings. */
enum class Sport {
    SKI, SNOWBOARD;

    fun label(texts: app.pistio.core.i18n.Texts): String = if (this == SKI) texts.sportSkis else texts.sportSnowboard
}

/** Route preferences per colour, set at onboarding from the skier's level and [Sport], editable in Settings. */
data class RoutePreferences(
    /** Flat and slow, the worst on a snowboard: rather not until they say otherwise, except on skis and for beginners who haven't said what they ride ([on]). */
    val green: SlopeChoice = SlopeChoice.PREFER_AVOID,
    val blue: SlopeChoice = SlopeChoice.ALLOW,
    val red: SlopeChoice = SlopeChoice.ALLOW,
    val black: SlopeChoice = SlopeChoice.ALLOW,
) {
    /** [base] gives the speed; colours decide the rest (the skier's own choice beats the level's limit). */
    fun applyTo(base: SkierProfile): SkierProfile {
        fun colours(c: SlopeChoice) = buildSet {
            if (green == c) add(PisteDifficulty.NOVICE)
            if (blue == c) add(PisteDifficulty.EASY)
            if (red == c) add(PisteDifficulty.INTERMEDIATE)
            if (black == c) { add(PisteDifficulty.ADVANCED); add(PisteDifficulty.EXPERT) }
        }
        return base.copy(maxDifficulty = PisteDifficulty.EXPERT, avoid = colours(SlopeChoice.AVOID), preferAvoid = colours(SlopeChoice.PREFER_AVOID))
    }

    /** These preferences with a spoken change applied ("avoid black slopes"): keys "green", "blue", "red", "black". */
    fun with(changes: Map<String, SlopeChoice>) = RoutePreferences(
        green = changes["green"] ?: green, blue = changes["blue"] ?: blue, red = changes["red"] ?: red, black = changes["black"] ?: black)

    /**
     * A level's own colours, for what they ride. On skis greens are fine, on a snowboard rather not, "no matter their
     * skill level" (Bogdan, 2027-01-01). While we don't know, they stay as the level has them.
     */
    fun on(sport: Sport?): RoutePreferences = when (sport) {
        Sport.SKI -> copy(green = SlopeChoice.ALLOW)
        Sport.SNOWBOARD -> copy(green = SlopeChoice.PREFER_AVOID)
        null -> this
    }

    /** They said they ride [to], not [from]. [level]: their level's colours. Greens they set themselves stay as they are. */
    fun changed(level: RoutePreferences, from: Sport?, to: Sport?): RoutePreferences =
        if (green == level.on(from).green) copy(green = level.on(to).green) else this

    /** "Avoid black · Rather not green, red". Empty when everything is fine. */
    fun summary(s: app.pistio.core.i18n.Speech): String =
        listOf(green to s.texts.green, blue to s.texts.blue, red to s.texts.red, black to s.texts.black)
            .groupBy({ it.first }, { it.second })
            .mapNotNull { (choice, colours) -> line(choice, colours.joinToString(", "), s) }.joinToString(" · ")

    private fun line(c: SlopeChoice, colour: String, s: app.pistio.core.i18n.Speech) = when (c) {
        SlopeChoice.ALLOW -> null
        SlopeChoice.PREFER_AVOID -> s.texts.ratherNotWithColour(colour)
        SlopeChoice.AVOID -> s.texts.avoidWithColour(colour)
    }

    companion object {
        /** A beginner shouldn't be sent down a black when a blue exists. */
        val BEGINNER = RoutePreferences(green = SlopeChoice.ALLOW, red = SlopeChoice.PREFER_AVOID, black = SlopeChoice.AVOID)
        val INTERMEDIATE = RoutePreferences(black = SlopeChoice.PREFER_AVOID)
        val ADVANCED = RoutePreferences()
    }
}

