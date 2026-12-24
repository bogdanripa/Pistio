package app.pistio.core.activity

import app.pistio.core.Coordinate
import app.pistio.core.Geo
import app.pistio.core.TrackPoint
import app.pistio.core.map.MapWay
import app.pistio.core.map.ResortMap
import app.pistio.core.community.LiveReportStyle
import app.pistio.core.i18n.Speech
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max

/**
 * One wait in a lift queue, measured from the track: from when the skier slowed to a shuffle near the
 * lift's bottom station until the ride started. Times are epoch seconds.
 */
@Serializable
data class LiftQueue(
    val liftId: String,
    /** The lift's name when it was ridden ("Spinale gondola"), so the logbook doesn't need the map. */
    val liftName: String,
    val joinedAt: Double,
    val boardedAt: Double,
    /** When the ride ended (top station). */
    val rideEnd: Double,
    val bottom: Coordinate,
    /** The lift's length (m), so the server can tell a whole ride from a cut-off one. Null in days saved before. */
    val liftLength: Double? = null,
    /** No other lift runs close enough to be the one ridden: only such a ride opens a lift skiers said is closed. */
    val alone: Boolean? = null,
) {
    val wait: Double get() = max(0.0, boardedAt - joinedAt)
    val level: QueueLevel get() = QueueLevel.of(wait)

    /**
     * The live drawer's line, in the past tense so nobody reads it as "you're queueing now":
     * "Last queue: Chairlift 40 Nube d'Oro, walk-on, 11:02". Null once the ride ended more than [FRESH] ago:
     * sitting in a hut an hour later, an old queue is just noise.
     */
    fun drawerLine(now: Double, sp: Speech): String? = drawerLine(now, sp, TimeZone.currentSystemDefault())

    /** The same, with [lift] (the way on the open map) named in the skier's language; the saved name is English. */
    fun drawerLine(now: Double, sp: Speech, lift: MapWay?): String? =
        drawerLine(now, sp, TimeZone.currentSystemDefault(), lift)

    fun drawerLine(now: Double, sp: Speech, zone: TimeZone, lift: MapWay? = null): String? {
        if (now - rideEnd > FRESH) return null
        val t = Instant.fromEpochMilliseconds((boardedAt * 1000).toLong()).toLocalDateTime(zone)
        val clock = "${t.hour.toString().padStart(2, '0')}:${t.minute.toString().padStart(2, '0')}"
        val w = LiveReportStyle.wait(wait, sp)
        return sp.texts.lastQueue(liftName = lift?.let { sp.shortName(it) } ?: liftName, w = w, clock = clock)
    }

    companion object {
        /** How long after the ride the drawer still shows its queue (s). */
        const val FRESH = 10 * 60.0
    }
}

/** How bad a wait was; both apps colour queues by this so they agree. */
enum class QueueLevel {
    /** Under a minute: walked on. */
    NONE,
    /** Up to 5 minutes. */
    SHORT,
    /** Up to 12 minutes. */
    MEDIUM,
    LONG;

    companion object {
        fun of(seconds: Double): QueueLevel = when {
            seconds < 60 -> NONE
            seconds <= 5 * 60 -> SHORT
            seconds <= 12 * 60 -> MEDIUM
            else -> LONG
        }
    }
}

/**
 * Finds lift queue waits in a track. For every lift ride placed on the map ([DayOnMap]), it walks back from
 * the boarding moment while the skier stayed within [Config.radius] of the bottom station and moved no faster
 * than a queue shuffle ([Config.shuffleSpeed], net displacement over [Config.window] seconds). Skiing in breaks
 * the walk, so the wait starts where the skier arrived at the back of the line.
 *
 * A wait is only a wait when it ends in a real ride up that lift: the ride must last [Config.minRideTime] and go
 * [Config.minRideProgress] metres (or [Config.minRideShare] of the lift) up its line from the bottom station, so GPS
 * wander at a hut by the station, or a few metres along the line, never makes a sample.
 *
 * Guards keep breaks out: standing still in one spot (within [Config.stillRadius]) for more than [Config.maxStill]
 * is a rest, not a queue (queues creep forward), and only [Config.maxStillAtHut] next to a hut or restaurant; a gap
 * in the track over [Config.maxGap] (the recording paused, or the app not running) ends the walk back, so paused
 * time never counts; and a "wait" over [Config.maxQueue] is dropped as a break at the bottom station.
 */
class LiftQueueDetector(private val map: ResortMap, private val config: Config = Config()) {
    data class Config(
        val radius: Double = 150.0,
        val shuffleSpeed: Double = 1.0,
        val window: Double = 20.0,
        val maxGap: Double = 180.0,
        val stillRadius: Double = 20.0,
        val maxStill: Double = 12 * 60.0,
        /** Next to a hut or restaurant ([hutRadius] m), standing still this long is sitting there, not queueing. */
        val maxStillAtHut: Double = 4 * 60.0,
        val hutRadius: Double = 25.0,
        val maxQueue: Double = 30 * 60.0,
        /** The ride after the wait: at least this long (s)... */
        val minRideTime: Double = 45.0,
        /** ...and this far up the lift from its bottom station (m), or this share of a shorter lift. */
        val minRideProgress: Double = 250.0,
        val minRideShare: Double = 0.4,
        /** The segmenter may mark a ride as starting a little late; look this far back for the loading area. */
        val boardingSlack: Double = 60.0,
        /** Lifts running along each other this close (m) can be taken for one another. */
        val mixUp: Double = 80.0,
    )

    private val onMap = DayOnMap(map)
    val mapId: String get() = map.id
    private val aloneById = mutableMapOf<String, Boolean>()
    private val huts = map.pointsOfInterest.filter { it.servesDrinks }.map { it.coordinate }

    fun detect(points: List<TrackPoint>, segments: List<ActivitySegment> = ActivitySegmenter().segment(points)): List<LiftQueue> =
        if (points.size < 2) emptyList() else detectOnLegs(points, onMap.legs(points, segments))

    /** [detect] on legs already placed on this map ([DayOnMap.legs]), so a caller that has them doesn't match the day twice. */
    fun detectOnLegs(points: List<TrackPoint>, legs: List<DayLeg>): List<LiftQueue> {
        if (points.size < 2) return emptyList()
        val out = mutableListOf<LiftQueue>()
        var previousRideEnd = Double.NEGATIVE_INFINITY
        for (leg in legs) {
            if (leg.kind != ActivityKind.LIFT) continue
            val lift = leg.way
            val afterRide = previousRideEnd // a queue can't start before the last ride ended
            previousRideEnd = leg.end
            if (lift == null) continue
            val bottom = lift.geometry.first()
            val board = indexAt(points, leg.start)
            if (points[board].coordinate.distanceTo(bottom) > config.radius) continue // joined mid-line, or GPS caught up late
            if (!rodeUp(leg, lift)) continue // no real ride up this lift: whatever came before wasn't its queue
            val joined = backOfLine(points, board, bottom, afterRide)
            val wait = leg.start - points[joined].time
            if (wait > config.maxQueue) continue
            out += LiftQueue(lift.id, lift.displayName, minOf(points[joined].time, leg.start), leg.start, leg.end, bottom, lift.length, alone(lift))
        }
        return out
    }

    /** Index of the earliest point that still belongs to the queue for a ride boarded at [board]. */
    private fun backOfLine(p: List<TrackPoint>, board: Int, bottom: Coordinate, notBefore: Double): Int {
        fun near(i: Int) = p[i].coordinate.distanceTo(bottom) <= config.radius
        // Step over the first seconds of the ride if the segmenter started it late.
        var k = board
        while (k > 0 && !slow(p, k) && p[board].time - p[k - 1].time <= config.boardingSlack && near(k - 1) && p[k - 1].time > notBefore) k--
        if (!slow(p, k)) return board
        var joined = k
        var anchor = k
        var i = k - 1
        while (i >= 0) {
            val q = p[i]
            if (q.time <= notBefore) break
            if (p[i + 1].time - q.time > config.maxGap) break
            if (!near(i) || !slow(p, i)) break
            if (q.coordinate.distanceTo(p[anchor].coordinate) > config.stillRadius) {
                anchor = i
            } else if (p[anchor].time - q.time > stillLimit(p[anchor].coordinate)) {
                // Sitting in one spot this long is a rest; the queue started when they left it.
                return anchor
            }
            joined = i
            i--
        }
        return joined
    }

    private fun stillLimit(at: Coordinate): Double =
        if (huts.any { it.distanceTo(at) <= config.hutRadius }) config.maxStillAtHut else config.maxStill

    /** No other lift goes along [lift] within [Config.mixUp]: lines that only cross it, or meet it at a station, are fine. */
    private fun alone(lift: MapWay): Boolean = aloneById.getOrPut(lift.id) {
        val along = (1..9).map { Geo.along(lift.geometry, lift.length * it / 10) }
        map.ways.values.none { other ->
            other.isLift && other.id != lift.id && other.geometry.size >= 2 &&
                along.count { Geo.distanceToPath(it, other.geometry) <= config.mixUp } >= 2
        }
    }

    /** The ride really went up [lift]: long enough, and from near its bottom station well up its line, towards the top. */
    private fun rodeUp(leg: DayLeg, lift: MapWay): Boolean {
        if (leg.duration < config.minRideTime) return false
        val bottom = lift.geometry.first()
        val top = lift.geometry.last()
        val need = minOf(config.minRideProgress, config.minRideShare * lift.length)
        return leg.to.distanceTo(bottom) - leg.from.distanceTo(bottom) >= need && leg.to.distanceTo(top) < leg.from.distanceTo(top)
    }

    /** Net displacement speed around point [i]; standing in a line barely moves even when GPS jitters. */
    private fun slow(p: List<TrackPoint>, i: Int): Boolean {
        var a = i
        var b = i
        val half = config.window / 2
        while (a > 0 && p[i].time - p[a - 1].time <= half) a--
        while (b < p.size - 1 && p[b + 1].time - p[i].time <= half) b++
        if (a == b) { a = max(0, i - 1); b = minOf(p.size - 1, i + 1) }
        val dt = p[b].time - p[a].time
        if (dt <= 0) return true
        return p[a].coordinate.distanceTo(p[b].coordinate) / dt <= config.shuffleSpeed
    }

    private fun indexAt(p: List<TrackPoint>, time: Double): Int {
        var lo = 0
        var hi = p.size - 1
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (p[mid].time < time) lo = mid + 1 else hi = mid
        }
        return lo
    }
}

/**
 * Detects queues while recording. Call [update] with the points so far (every few seconds is plenty);
 * it returns each finished wait exactly once, as soon as the ride after it has ended (the skier got off at the
 * top, or has been off the lift for [longSettle]), so the sample carries the whole ride, not the part ridden so far.
 *
 * What was already returned survives app launches: the apps keep [saved] on disk and [restore] it at launch.
 * Without that, a relaunch mid-day re-detected the last 75 minutes and shared every wait in them again.
 */
class LiveQueueWatcher(
    private val lookback: Double = 75 * 60.0,
    /** Off the lift this long (s) at its top station, and the ride is over. */
    private val settle: Double = 60.0,
    /** Off the lift this long (s) anywhere, and the ride is over (got off at a mid-station, lost GPS at the top). */
    private val longSettle: Double = 5 * 60.0,
) {
    private var detector: LiftQueueDetector? = null
    private val sent = mutableListOf<Sent>()

    private data class Sent(val liftId: String, val boardedAt: Double)

    fun update(points: List<TrackPoint>, map: ResortMap): List<LiftQueue> {
        if (points.size < 10) return emptyList()
        val d = detector?.takeIf { it.mapId == map.id } ?: LiftQueueDetector(map).also { detector = it }
        val now = points.last().time
        val from = now - lookback
        val start = points.indexOfFirst { it.time >= from }.coerceAtLeast(0)
        val tail = points.subList(start, points.size)
        val fresh = d.detect(tail).filter { q ->
            // A wait cut off by the start of the window isn't a measurement.
            q.joinedAt > tail.first().time && rideOver(q, tail, now, map) && !wasSent(q)
        }
        sent += fresh.map { Sent(it.liftId, it.boardedAt) }
        sent.removeAll { now - it.boardedAt > KEEP }
        if (sent.size > MAX_KEPT) sent.subList(0, sent.size - MAX_KEPT).clear()
        return fresh
    }

    /** The same boarding, found again (re-detection can shift it by a few seconds). */
    private fun wasSent(q: LiftQueue) = sent.any { abs(it.boardedAt - q.boardedAt) < SAME_BOARDING }

    private fun rideOver(q: LiftQueue, p: List<TrackPoint>, now: Double, map: ResortMap): Boolean {
        val off = now - q.rideEnd
        if (off >= longSettle) return true
        if (off < settle) return false
        val top = map.ways[q.liftId]?.geometry?.lastOrNull() ?: return false
        val end = p.lastOrNull { it.time <= q.rideEnd } ?: return false
        return end.coordinate.distanceTo(top) <= TOP_RADIUS
    }

    /** What was already shared, one "liftId<TAB>boardedAt" per line: keep it on disk, [restore] it at launch. */
    fun saved(): String = sent.joinToString("\n") { "${it.liftId}\t${it.boardedAt.toLong()}" }

    /** Picks up [saved] from before a relaunch (anything unreadable is ignored). */
    fun restore(saved: String?) {
        val list = saved.orEmpty().lines().mapNotNull { line ->
            val parts = line.split('\t')
            val at = parts.getOrNull(1)?.toDoubleOrNull() ?: return@mapNotNull null
            Sent(parts[0], at)
        }
        sent.clear()
        sent += list.takeLast(MAX_KEPT)
    }

    companion object {
        private const val SAME_BOARDING = 180.0
        private const val TOP_RADIUS = 150.0
        /** Sent boardings are remembered this long (s): longer than any recording. */
        private const val KEEP = 24 * 3600.0
        private const val MAX_KEPT = 300
    }
}
