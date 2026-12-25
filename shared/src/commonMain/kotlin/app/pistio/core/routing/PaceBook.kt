package app.pistio.core.routing

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.DayLeg
import app.pistio.core.activity.DayOnMap
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.SkiDayStats
import app.pistio.core.i18n.Speech
import app.pistio.core.map.LiftType
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.min
import kotlin.math.roundToInt

/** One of your own measured queues at a lift: the local half hour you joined it (0–47) and the wait (s). */
@Serializable
data class OwnWait(val slot: Int, val wait: Double)

/** What we've learned about one kind of slope (or walking): how much faster or slower than the default. */
@Serializable
data class PaceStat(
    /** Your speed over the level's default, smoothed over recent days. */
    val factor: Double = 1.0,
    val runs: Int = 0,
    /** How much of it we've seen (s). */
    val seconds: Double = 0.0,
)

/**
 * Your own pace, Waze-style: learned from every recorded day and stored with your settings.
 * - per slope colour: how fast you ski blues, reds, blacks compared with your level's default;
 * - walking and skating on the flat bits between lifts;
 * - the dead time you usually have at each lift type (your median measured wait plus getting on).
 *
 * A day's evidence on each colour is your typical (median, time-weighted) speed over its stretches, so one run
 * with a fall or a stop to wait for friends doesn't count as "slow". Each day then moves the numbers like an
 * exponential moving average, so they follow you as you get faster, and the router leans on them only as far
 * as there's data behind them (a single run barely moves anything).
 */
@Serializable
data class PaceBook(
    val slopes: Map<String, PaceStat> = emptyMap(),
    val walk: PaceStat = PaceStat(),
    /** Your recent measured dead times (s) per [LiftType.osmValue], newest last. */
    val liftWaits: Map<String, List<Double>> = emptyMap(),
    /** Days already learned from, so a day is never counted twice. */
    val learnedDays: List<String> = emptyList(),
    /** Your recent rides bottom to top (s) per lift way id, newest last: each lift's own speed. */
    val liftRides: Map<String, List<Double>> = emptyMap(),
    /**
     * Your own measured queue waits (s, before getting on) per lift way id, each with the local half hour it was
     * in, newest last: so the router knows *this* lift at *this* time of day even where nobody else measured it.
     */
    val liftQueueLog: Map<String, List<OwnWait>> = emptyMap(),
    /** Days whose lift queues are in [liftQueueLog] (days learned before it existed are backfilled once). */
    val queueDays: List<String> = emptyList(),
) {
    /** For the apps (Swift sees no default arguments): a book without lift rides. */
    constructor(slopes: Map<String, PaceStat>, walk: PaceStat, liftWaits: Map<String, List<Double>>, learnedDays: List<String>) :
        this(slopes, walk, liftWaits, learnedDays, emptyMap())

    val isEmpty: Boolean get() = slopes.isEmpty() && walk.runs == 0 && liftWaits.isEmpty() && liftRides.isEmpty() && liftQueueLog.isEmpty()

    /** [dayId] still has something to teach: its pace, or (for days learned before) its lift queues. */
    fun needsLearning(dayId: String): Boolean = dayId !in learnedDays || dayId !in queueDays

    /** [base] with this skier's own pace on every colour, on the flat and at the lifts. */
    fun apply(base: SkierProfile): SkierProfile = base.copy(
        pace = slopes.mapValues { (_, s) -> effective(s, SLOPE_HALF_WEIGHT) },
        walkPace = effective(walk, WALK_HALF_WEIGHT),
        liftDeadTime = liftWaits.mapNotNull { (osm, waits) ->
            val t = LiftType.fromOsm(osm) ?: return@mapNotNull null
            if (waits.isEmpty()) return@mapNotNull null
            val w = waits.size / (waits.size + LIFT_HALF_WEIGHT)
            osm to t.boardingTime * (1 - w) + median(waits) * w
        }.toMap(),
        liftRide = liftRides.filterValues { it.isNotEmpty() }.mapValues { (_, r) -> median(r) },
        liftWaitLog = liftQueueLog.filterValues { it.isNotEmpty() },
    )

    /** Learns from one recorded day placed on [map]. A day learned before is ignored. */
    fun learn(day: SkiDay, map: ResortMap, base: SkierProfile): PaceBook =
        learn(day, map, base, kotlinx.datetime.TimeZone.currentSystemDefault())

    /** [learn] with the resort's time zone for the half hours of [liftQueueLog]. */
    fun learn(day: SkiDay, map: ResortMap, base: SkierProfile, zone: kotlinx.datetime.TimeZone): PaceBook {
        if (!needsLearning(day.id)) return this
        val withQueues = learnQueues(day.liftQueues.filter { it.liftId in map.ways }, zone).copy(queueDays = (queueDays + day.id).takeLast(MAX_DAYS_KEPT))
        if (day.id in learnedDays) return withQueues
        val legs = DayOnMap(map).legs(day.points, day.segments)
        val waits = day.liftQueues.mapNotNull { q -> map.ways[q.liftId]?.liftType?.let { it to q.wait } }
        return withQueues.learn(legs, waits, base).copy(learnedDays = (learnedDays + day.id).takeLast(MAX_DAYS_KEPT))
    }

    /** Adds a day's measured queues to [liftQueueLog], each lift keeping its last [MAX_QUEUES_PER_LIFT]. */
    fun learnQueues(queues: List<app.pistio.core.activity.LiftQueue>, zone: kotlinx.datetime.TimeZone): PaceBook {
        if (queues.isEmpty()) return this
        val log = liftQueueLog.toMutableMap()
        for (q in queues.sortedBy { it.boardedAt }) {
            val slot = LiftWaits.slot(q.joinedAt, zone).second
            log[q.liftId] = ((log[q.liftId] ?: emptyList()) + OwnWait(slot, q.wait)).takeLast(MAX_QUEUES_PER_LIFT)
        }
        return copy(liftQueueLog = log)
    }

    /** Learns from a day's [legs] and the lift queues measured that day ([waits]: lift type and seconds). */
    fun learn(legs: List<DayLeg>, waits: List<Pair<LiftType, Double>>, base: SkierProfile): PaceBook {
        val newSlopes = slopes.toMutableMap()
        legs.filter { it.kind == ActivityKind.SKIING && it.way?.type == WayType.PISTE && counts(it) }
            .groupBy { key(it.way?.difficulty) }
            .forEach { (k, ls) ->
                val d = ls.first().way?.difficulty
                val dur = ls.sumOf { it.duration }
                val speed = typical(ls.map { it.distance / it.duration to it.duration }, ls.sumOf { it.distance } / dur)
                val ratio = (speed * PersonalPace.MOVING_TO_CRUISING) / base.levelSpeedOn(d)
                newSlopes[k] = step(newSlopes[k] ?: PaceStat(), ratio, dur, ls.size)
            }
        var newWalk = walk
        val flat = legs.filter { it.kind == ActivityKind.SKIING && it.way?.type == WayType.CONNECTOR && counts(it) }
        if (flat.isNotEmpty()) {
            val dur = flat.sumOf { it.duration }
            // Against what the router expects on each: walking on footpaths, skating/skiing on the rest.
            fun expected(l: DayLeg) = l.distance / (if (l.way?.walkOnly == true) DEFAULT_WALK_SPEED else base.skateSpeed)
            val ratio = typical(flat.map { expected(it) / it.duration to it.duration }, flat.sumOf { expected(it) } / dur)
            newWalk = step(walk, ratio, dur, flat.size)
        }
        val newWaits = liftWaits.toMutableMap()
        waits.groupBy({ it.first.osmValue }, { it.second + LiftWaits.LOADING }).forEach { (osm, samples) ->
            newWaits[osm] = ((newWaits[osm] ?: emptyList()) + samples).takeLast(MAX_WAITS_KEPT)
        }
        val newRides = liftRides.toMutableMap()
        for (l in legs) {
            val way = l.way ?: continue
            val t = way.liftType ?: continue
            if (l.kind != ActivityKind.LIFT || way.geometry.size < 2) continue
            // Whole rides only: boarded at the bottom, off at the top, at a plausible speed for the lift type.
            if (l.from.distanceTo(way.geometry.first()) > RIDE_END_RADIUS || l.to.distanceTo(way.geometry.last()) > RIDE_END_RADIUS) continue
            val nominal = way.length / t.lineSpeed
            if (l.duration !in nominal / 3..nominal * 3) continue
            newRides[way.id] = ((newRides[way.id] ?: emptyList()) + l.duration).takeLast(MAX_RIDES_KEPT)
        }
        return copy(slopes = newSlopes, walk = newWalk, liftWaits = newWaits, liftRides = newRides)
    }

    /**
     * How fast this skier is on each colour ([KEYS]) and on [FLAT] (m/s, as the router counts it for [base]),
     * where at least [MIN_RUNS_SHOWN] runs say so.
     */
    fun speeds(base: SkierProfile): Map<String, Double> {
        val out = slopes.filterValues { it.runs >= MIN_RUNS_SHOWN }.mapValues { (k, s) -> s.factor * base.levelSpeedOn(PisteDifficulty.fromOsm(k)) }
        return if (walk.runs >= MIN_RUNS_SHOWN) out + (FLAT to walk.factor * base.skateSpeed) else out
    }

    /**
     * "1.15× on reds (from 12 runs)": this skier against the median one ([ref]), one line per colour with enough
     * runs, then the flat and the lifts. Only what's shown: the router keeps using [apply].
     */
    fun summary(sp: Speech, base: SkierProfile, ref: PaceReference): List<String> {
        val out = mutableListOf<String>()
        val mine = speeds(base)
        for (k in KEYS) {
            val speed = mine[k] ?: continue
            val runs = slopes.getValue(k).runs
            val median = ref.speeds[k]
            out += if (median == null) sp.texts.paceNothingToCompare(plural(k, sp))
                else sp.texts.onFromRuns(times = times(speed / median, sp), plural = plural(k, sp), runs = runs)
        }
        val flat = mine[FLAT]
        val flatMedian = ref.speeds[FLAT]
        if (flat != null && flatMedian != null) out += sp.texts.onTheFlat(times(flat / flatMedian, sp))
        val lifts = liftWaits.values.sumOf { it.size }
        if (lifts >= MIN_RUNS_SHOWN) {
            val m = median(liftWaits.values.flatten())
            out += sp.texts.aboutMinAtALift(m = (m / 60).roundToInt(), lifts = lifts)
        }
        return out
    }

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        /** Colours in the order Settings lists them. */
        val KEYS = listOf("novice", "easy", "intermediate", "advanced", "expert", "unknown")
        /** Skating and walking between lifts, next to [KEYS]. */
        const val FLAT = "flat"
        const val SLOPE_HALF_WEIGHT = 20 * 60.0
        const val WALK_HALF_WEIGHT = 10 * 60.0
        const val LIFT_HALF_WEIGHT = 3.0
        /** Old days count as at most this much, so recent days keep moving the average (s). */
        const val MEMORY = 3600.0
        const val DEFAULT_WALK_SPEED = Router.CONNECTOR_SPEED
        const val MIN_RUNS_SHOWN = 3
        const val MAX_WAITS_KEPT = 15
        const val MAX_RIDES_KEPT = 10
        /** Own measured queues kept per lift for [liftQueueLog]. */
        const val MAX_QUEUES_PER_LIFT = 30
        /** A ride counts as whole when it starts and ends this close to the lift's ends (m). */
        const val RIDE_END_RADIUS = 150.0
        const val MAX_DAYS_KEPT = 60
        private val json = Json { ignoreUnknownKeys = true }

        fun key(d: PisteDifficulty?): String = d?.osmValue ?: "unknown"

        fun decode(s: String?): PaceBook = s?.takeIf { it.isNotBlank() }
            ?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() } ?: PaceBook()

        /** A made-up skier for screenshots and UI tests (the screen tour), one colour without a median included. */
        fun sample(): PaceBook = PaceBook(
            slopes = mapOf("novice" to PaceStat(0.6, 8, 900.0), "easy" to PaceStat(0.62, 96, 9000.0),
                "intermediate" to PaceStat(0.75, 101, 9000.0), "advanced" to PaceStat(0.86, 22, 2500.0)),
            walk = PaceStat(0.6, 12, 1500.0),
            liftWaits = mapOf("chair_lift" to List(15) { 120.0 }, "gondola" to List(15) { 150.0 }),
            learnedDays = listOf("sample"),
        )

        /**
         * The profile the router uses: [base] with your pace from [book]; while the book has no slopes yet,
         * your overall average speed from [days] stands in ([PersonalPace]).
         */
        fun profile(base: SkierProfile, book: PaceBook, days: List<SkiDayStats>): SkierProfile =
            book.apply(if (book.slopes.isEmpty()) PersonalPace.apply(base, days) else base)

        private fun counts(l: DayLeg) = l.duration >= 15 && l.distance >= 60

        /** A day's median needs this many stretches on a colour (or on the flat); below, the day's mean stands in. */
        const val MIN_LEGS_FOR_MEDIAN = 3

        /** The time-weighted median of (value, seconds) [legs], or [mean] while there are too few of them. */
        private fun typical(legs: List<Pair<Double, Double>>, mean: Double): Double =
            (if (legs.size >= MIN_LEGS_FOR_MEDIAN) app.pistio.core.Median.weighted(legs) else null) ?: mean

        /** One day's evidence: an exponential moving average, the day weighed by how long it lasted. */
        private fun step(s: PaceStat, ratio: Double, seconds: Double, runs: Int): PaceStat {
            val r = ratio.coerceIn(0.4, 2.5)
            val a = seconds / (seconds + min(s.seconds, MEMORY))
            return PaceStat(s.factor * (1 - a) + r * a, s.runs + runs, s.seconds + seconds)
        }

        /** How far the router trusts it: halfway at [half] seconds of data. */
        fun effective(s: PaceStat, half: Double): Double {
            val w = s.seconds / (s.seconds + half)
            return 1 + (s.factor - 1) * w
        }

        private fun median(v: List<Double>): Double = app.pistio.core.Median.of(v) ?: 0.0

        private fun times(f: Double, sp: Speech): String {
            val r = (f * 100).roundToInt()
            return "${r / 100}${sp.texts.decimalSeparator}${(r % 100).toString().padStart(2, '0')}×"
        }

        private fun plural(k: String, sp: Speech): String = when (k) {
            "novice" -> sp.texts.greens
            "easy" -> sp.texts.blues
            "intermediate" -> sp.texts.reds
            "advanced" -> sp.texts.blacks
            "expert" -> sp.texts.doubleBlacks
            else -> sp.texts.unmarkedSlopes
        }
    }
}
