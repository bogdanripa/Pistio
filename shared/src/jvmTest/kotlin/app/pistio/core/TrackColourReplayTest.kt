package app.pistio.core

import app.pistio.core.activity.ActivitySegmenter
import app.pistio.core.activity.LiveSpeedTrack
import app.pistio.core.activity.SpeedBands
import java.io.File
import kotlin.test.Test

/**
 * Prints how a recorded day's live track is coloured (scale and the share of the descents' length in each speed band),
 * drawn the way the apps draw it after START or after a relaunch (the whole day at once) and fix by fix. For reviewing
 * the track colours against real days. Does nothing unless PISTIO_FIXTURE points at a Nodes.csv (tracks are
 * personal, so they stay outside the repository); PISTIO_UNTIL (epoch) cuts the day there:
 *
 *     PISTIO_FIXTURE=~/.pistio/fixtures/day15.csv ./gradlew :shared:jvmTest --tests '*TrackColourReplayTest*' -i
 */
class TrackColourReplayTest {
    @Test
    fun printTrackColours() {
        val path = System.getenv("PISTIO_FIXTURE") ?: return
        val until = System.getenv("PISTIO_UNTIL")?.toDoubleOrNull() ?: Double.MAX_VALUE
        val points = File(path).readLines().mapNotNull { l ->
            val c = l.split(',')
            val t = c.getOrNull(0)?.toDoubleOrNull() ?: return@mapNotNull null
            if (t > until) return@mapNotNull null
            TrackPoint(t, Coordinate(c[1].toDouble(), c[2].toDouble()), c[3].toDoubleOrNull(), c.getOrNull(6)?.toDoubleOrNull(), c.getOrNull(5)?.toDoubleOrNull())
        }
        val segments = ActivitySegmenter().segment(points)
        val t = LiveSpeedTrack().update(points, segments)
        fun len(l: List<Coordinate>) = l.zipWithNext().sumOf { (a, b) -> a.distanceTo(b) }
        val share = t.bands.map { ls -> ls.sumOf(::len) }
        val total = share.sum()
        println("${points.size} fixes, ${segments.size} segments; scale ${"%.1f".format(t.scale.slow * 3.6)}–${"%.1f".format(t.scale.fast * 3.6)} km/h, " +
            "edges ${t.scale.edges.map { "%.1f".format(it * 3.6) }}")
        println("band share of descent length: ${share.map { "%.0f%%".format(100 * it / total) }}  (${"%.1f".format(total / 1000)} km)")
        println("descents: ${t.casings.size}, band lines: ${t.bands.sumOf { it.size }}, lifts: ${t.lifts.size}")
    }
}
