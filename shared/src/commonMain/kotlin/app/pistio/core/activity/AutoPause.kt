package app.pistio.core.activity

import app.pistio.core.Coordinate
import app.pistio.core.TrackPoint
import app.pistio.core.map.ResortMap
import kotlin.math.abs
import kotlin.math.max

enum class RecordingMode { RECORDING, PAUSED }

enum class PauseReason { MANUAL, AUTO }

/** A pause or a resume: what the apps log, show and act on (GPS to low power and back). */
data class PauseChange(
    val mode: RecordingMode,
    val reason: PauseReason,
    /** For a resume: how long the recording was paused (s); 0 for a pause. */
    val pausedFor: Double = 0.0,
    /** For a resume: what woke it ("manual", "distance", "speed", "altitude"). */
    val trigger: String = "",
)

/** A lift's bottom station (where the queue is) or top station. */
data class LiftStation(val coordinate: Coordinate, val bottom: Boolean)

/**
 * Pauses a recording to save battery: by hand, or on its own when the skier hasn't moved for a while, and wakes it
 * again when they move off. Pure: the apps feed it every fix (good or poor) and the live activity state, and act on
 * the [PauseChange] it returns (low-power location while paused, full GPS when recording).
 *
 * Auto-pause: no fix moved more than [Config.stillRadius] from where the skier stopped, nor
 * [Config.stillAltitude] up or down, for [Config.stillTime]. Not in a lift queue or on a lift:
 * - within [Config.stationRadius] of a lift's bottom station (a queue), or on a lift (state LIFT) away from any top
 *   station (a chair stopped mid-ride), the wait must last [Config.liftHold] instead: longer than any queue or stop;
 * - next to a top station, after getting off, is an ordinary stop (a hut at the top of the gondola), even though the
 *   live state may still say LIFT there (it holds LIFT through a standstill on the lift line).
 *   A bottom station of one lift next to the top of another counts as a queue: the cautious choice.
 *
 * Auto-resume (auto pauses only): a fix more than [Config.resumeDistance] from where it paused (poor fixes must be
 * that much further away beyond [Config.trustedAccuracy]), or [Config.fastFixes] fixes in a row faster than
 * [Config.resumeSpeed], or [Config.altitudeFixes] fixes in a row [Config.resumeAltitude] above or below.
 *
 * A manual pause stays paused until resumed by hand: the skier chose it (a bus or a car between ski areas, a walk
 * in the village), and movement then says nothing about skiing. Times are epoch seconds.
 */
class AutoPause(private val config: Config = Config()) {
    /** For Swift, which doesn't see Kotlin's default arguments. */
    constructor() : this(Config())

    data class Config(
        val stillTime: Double = 5 * 60.0,
        val stillRadius: Double = 35.0,
        val stillAltitude: Double = 15.0,
        /** Fixes less accurate than this (m) never move the still point, unless clearly far away. */
        val goodAccuracy: Double = 65.0,
        val stationRadius: Double = 100.0,
        val liftHold: Double = 25 * 60.0,
        val resumeDistance: Double = 75.0,
        val trustedAccuracy: Double = 30.0,
        val resumeSpeed: Double = 2.0,
        val fastFixes: Int = 2,
        val resumeAltitude: Double = 25.0,
        val altitudeFixes: Int = 2,
        /** Fixes worse than this (m) are ignored while paused. */
        val maxAccuracy: Double = 100.0,
    )

    var mode: RecordingMode = RecordingMode.RECORDING
        private set
    var reason: PauseReason? = null
        private set
    /** When the current pause started. */
    var pausedAt: Double? = null
        private set

    val isPaused: Boolean get() = mode == RecordingMode.PAUSED

    /** Off while Battery Saver keeps the GPS off with the screen: no fixes then says nothing about standing still, and there's no GPS to save. */
    var byItself = true

    /** Lift stations of the ski area (see [stationsOf]); empty without a map. */
    var stations: List<LiftStation> = emptyList()

    // Recording: where and since when the skier has been standing still.
    private var still: TrackPoint? = null
    private var stillSince = 0.0
    // Paused: where it paused, and the run of fast / climbing fixes since.
    private var anchor: Coordinate? = null
    private var anchorAltitude: Double? = null
    private var previous: TrackPoint? = null
    private var fast = 0
    private var vertical = 0

    fun useMap(map: ResortMap?) { stations = stationsOf(map) }

    /** A new fix with the live activity state (null while unknown); a change when the recording pauses or resumes. */
    fun onFix(p: TrackPoint, activity: ActivityKind?): PauseChange? =
        if (isPaused) whilePaused(p) else whileRecording(p, activity)

    /** Time passing without fixes (indoors, GPS asleep): may still auto-pause. */
    fun tick(now: Double, activity: ActivityKind?): PauseChange? {
        if (isPaused || !byItself) return null
        val s = still ?: return null
        return if (now - stillSince >= holdFor(s.coordinate, activity)) pauseAt(now, PauseReason.AUTO) else null
    }

    fun pause(now: Double): PauseChange? {
        if (isPaused) {
            // Auto-paused, then paused by hand: it now waits for the skier.
            if (reason == PauseReason.AUTO) reason = PauseReason.MANUAL
            return null
        }
        return pauseAt(now, PauseReason.MANUAL)
    }

    fun resume(now: Double): PauseChange? = resumeAt(now, "manual")

    /** A new recording (or a finished one): recording, nothing remembered. */
    fun reset() {
        mode = RecordingMode.RECORDING
        reason = null
        pausedAt = null
        still = null
        anchor = null
        anchorAltitude = null
        previous = null
        fast = 0
        vertical = 0
    }

    private fun whileRecording(p: TrackPoint, activity: ActivityKind?): PauseChange? {
        val acc = p.horizontalAccuracy ?: 10.0
        val s = still
        if (s == null) {
            if (acc <= config.goodAccuracy) startStill(p)
            return null
        }
        // Measured from the middle of the fixes so far: GPS scatters around where the skier stands.
        val d = s.coordinate.distanceTo(p.coordinate)
        val moved = if (acc <= config.goodAccuracy) {
            d > max(config.stillRadius, acc) ||
                (p.altitude != null && s.altitude != null && abs(p.altitude - s.altitude) > config.stillAltitude)
        } else d > config.stillRadius + acc
        if (moved) {
            if (acc <= config.goodAccuracy) startStill(p) else still = null
            return null
        }
        if (acc <= config.goodAccuracy) addStill(p)
        return if (byItself && p.time - stillSince >= holdFor(s.coordinate, activity)) pauseAt(p.time, PauseReason.AUTO) else null
    }

    private var stillCount = 0
    private var altitudes = 0

    private fun startStill(p: TrackPoint) {
        still = p
        stillSince = p.time
        stillCount = 1
        altitudes = if (p.altitude != null) 1 else 0
    }

    /** Folds [p] into the running mean position (and altitude) of the still stretch. */
    private fun addStill(p: TrackPoint) {
        val s = still ?: return
        stillCount++
        val n = stillCount.toDouble()
        val c = Coordinate(s.coordinate.latitude + (p.coordinate.latitude - s.coordinate.latitude) / n,
            s.coordinate.longitude + (p.coordinate.longitude - s.coordinate.longitude) / n)
        val alt = p.altitude?.let { a ->
            altitudes++
            s.altitude?.let { it + (a - it) / altitudes } ?: a
        } ?: s.altitude
        still = s.copy(coordinate = c, altitude = alt)
    }

    private fun holdFor(at: Coordinate, activity: ActivityKind?): Double {
        val near = stations.filter { it.coordinate.distanceTo(at) <= config.stationRadius }
        return when {
            near.any { it.bottom } -> config.liftHold
            activity == ActivityKind.LIFT && near.none { !it.bottom } -> config.liftHold
            else -> config.stillTime
        }
    }

    private fun pauseAt(now: Double, why: PauseReason): PauseChange {
        mode = RecordingMode.PAUSED
        reason = why
        pausedAt = now
        anchor = still?.coordinate
        anchorAltitude = still?.altitude
        previous = null
        fast = 0
        vertical = 0
        return PauseChange(RecordingMode.PAUSED, why)
    }

    private fun whilePaused(p: TrackPoint): PauseChange? {
        val acc = p.horizontalAccuracy ?: 10.0
        if (acc > config.maxAccuracy) return null
        val prev = previous
        previous = p
        if (anchor == null) { anchor = p.coordinate; anchorAltitude = p.altitude }
        if (reason != PauseReason.AUTO) return null
        val home = anchor!!

        val trusted = home.distanceTo(p.coordinate) - max(0.0, acc - config.trustedAccuracy)
        if (trusted > config.resumeDistance) return resumeAt(p.time, "distance")

        val speed = p.speed?.takeIf { it >= 0 } ?: prev?.let { q ->
            val dt = p.time - q.time
            val moved = q.coordinate.distanceTo(p.coordinate)
            if (dt > 0 && moved > acc + config.stillRadius) moved / dt else 0.0
        } ?: 0.0
        fast = if (speed > config.resumeSpeed) fast + 1 else 0
        if (fast >= config.fastFixes) return resumeAt(p.time, "speed")

        val climbed = anchorAltitude?.let { a -> p.altitude?.let { abs(it - a) } }
        vertical = if (climbed != null && climbed > config.resumeAltitude && acc <= config.goodAccuracy) vertical + 1 else 0
        if (vertical >= config.altitudeFixes) return resumeAt(p.time, "altitude")
        return null
    }

    private fun resumeAt(now: Double, trigger: String): PauseChange? {
        if (!isPaused) return null
        val why = reason ?: PauseReason.MANUAL
        val since = pausedAt ?: now
        mode = RecordingMode.RECORDING
        reason = null
        pausedAt = null
        still = null
        anchor = null
        anchorAltitude = null
        previous = null
        fast = 0
        vertical = 0
        return PauseChange(RecordingMode.RECORDING, why, max(0.0, now - since), trigger)
    }

    companion object {
        /** Bottom and top stations of every lift on [map] (lifts are drawn bottom to top). */
        fun stationsOf(map: ResortMap?): List<LiftStation> =
            map?.ways?.values?.filter { it.isLift && it.geometry.size >= 2 }
                ?.flatMap { listOf(LiftStation(it.geometry.first(), true), LiftStation(it.geometry.last(), false)) }
                ?: emptyList()
    }
}
