package app.pistio.core.activity

import app.pistio.core.TrackPoint
import app.pistio.core.importing.SkizParser

/**
 * Developer replay (debug builds only, see tools/replay): a recorded day played back as if it were the phone's GPS,
 * for UI reviews in the simulator and the emulator.
 *
 * The fixture's moment [from] is the wall clock's [wallStart]; from then on the day moves at [speed] × real time
 * (1 keeps speeds true, more skips ahead but makes every move faster). The fixes before [from] keep their spacing,
 * so pressing START mid-replay can load "the morning so far" ([soFar]) and the drawer has a whole day behind it.
 */
class LiveReplay(
    private val points: List<TrackPoint>,
    val from: Double,
    val wallStart: Double,
    val speed: Double = 1.0,
    now: Double = wallStart,
) {
    private var next = 0

    init {
        // The feed starts at the latest fix (one, not the whole morning).
        val t = fixtureTime(now)
        next = (points.indexOfLast { it.time <= t }).coerceAtLeast(0)
    }

    val isEmpty: Boolean get() = points.isEmpty()
    val isOver: Boolean get() = next >= points.size

    /** The fixture's time at wall-clock [now]. */
    fun fixtureTime(now: Double): Double = from + (now - wallStart) * speed

    /** The wall-clock time of the fixture's [t]: before [from] the day keeps its spacing, after it moves at [speed]. */
    fun wallTime(t: Double): Double = if (t <= from) t - from + wallStart else wallStart + (t - from) / speed

    /** The fixes due since the last call (each re-timed to the wall clock), oldest first. */
    fun due(now: Double): List<TrackPoint> {
        val t = fixtureTime(now)
        val out = mutableListOf<TrackPoint>()
        while (next < points.size && points[next].time <= t) {
            val p = points[next++]
            out += p.copy(time = wallTime(p.time))
        }
        return out
    }

    /** The day so far at [now], re-timed to the wall clock: what START loads when a replay is on. */
    fun soFar(now: Double): List<TrackPoint> {
        val t = fixtureTime(now)
        return points.filter { it.time <= t }.map { it.copy(time = wallTime(it.time)) }
    }

    companion object {
        /** A fixture: a Ski Tracks .skiz, or its Nodes.csv (time, lat, lon, alt, course, speed, hAcc, vAcc). */
        fun parse(name: String, data: ByteArray): List<TrackPoint> =
            if (name.endsWith(".skiz", ignoreCase = true)) SkizParser.parse(data).points
            else SkizParser.parseNodesCsv(data.decodeToString())
    }
}
