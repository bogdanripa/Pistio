package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.importing.SkizParser
import app.pistio.core.map.OsmImporter
import java.io.File
import kotlin.test.Test

/**
 * Replays recorded days through the live state (what the drawer, Lock Screen and watch say: lift / skiing / stopped)
 * every 10 s, as the apps do while recording, and compares it with Ski Tracks' own lift/run segments. Prints how often
 * the state is wrong and how often it flips (each flip can be a Lock Screen update or a voice line). For reviews with
 * real days; does nothing unless PISTIO_TRACKS points at a folder of .skiz files (tracks stay outside the repository):
 *
 *     PISTIO_TRACKS=~/.pistio/skiz ./gradlew :shared:jvmTest --tests '*LiveStateReplayTest*' -i
 */
class LiveStateReplayTest {
    @Test
    fun printLiveStates() {
        val dir = System.getenv("PISTIO_TRACKS") ?: return
        val map = OsmImporter.build("madonna-di-campiglio", "Campiglio",
            LiveStateReplayTest::class.java.getResource("/campiglio-osm.json")!!.readText())
        val files = File(dir).walk().filter { it.extension.lowercase() == "skiz" }.sortedBy { it.name }.toList()
        for (f in files) {
            val bytes = f.readBytes()
            val points = SkizParser.parse(bytes).points
            val lifts = stSegments(bytes)
            var previous: ActivityKind? = null
            var flips = 0
            var short = 0
            var lastFlip = points.first().time
            var onLift = 0; var liftAsLift = 0; var liftAsSkiing = 0
            // What the apps show: the same verdicts through the hold (a new state holds ~50 s unless decisive).
            val hold = app.pistio.core.activity.LiveStateHold()
            var shownFlips = 0; var shownShort = 0; var lastShownFlip = points.first().time; var shownLift = 0; var shownSkiing = 0
            var t = points.first().time + 60
            val wrong = mutableListOf<String>()
            var i = 0
            while (t <= points.last().time) {
                while (i < points.size && points[i].time <= t) i++
                val verdict = PistioCore.analyseLive(points.subList(0, i), map, previous, t).verdict
                val state = verdict.state
                val shownBefore = hold.shown
                val shown = hold.offer(verdict, t)
                if (shownBefore != null && shown != shownBefore) {
                    shownFlips++
                    if (t - lastShownFlip < 60) shownShort++
                    lastShownFlip = t
                }
                if (previous != null && state != previous) {
                    flips++
                    if (t - lastFlip < 60) short++
                    lastFlip = t
                }
                // Mid-lift (a minute in from either end): Ski Tracks says lift.
                if (lifts.any { (a, b) -> t > a + 60 && t < b - 60 }) {
                    onLift++
                    if (state == ActivityKind.LIFT) liftAsLift++
                    if (shown == ActivityKind.LIFT) shownLift++
                    if (shown == ActivityKind.SKIING) shownSkiing++
                    if (state == ActivityKind.SKIING) { liftAsSkiing++; if (wrong.size < 12) wrong += clock(t) }
                }
                previous = state
                t += 10
            }
            val hours = (points.last().time - points.first().time) / 3600
            println("\n=== ${f.name}: ${"%.1f".format(hours)} h, ${flips} state changes (${"%.0f".format(flips / hours)}/h), " +
                "$short within a minute of the last")
            println("  mid-lift samples: $onLift; said lift ${pct(liftAsLift, onLift)}, said skiing ${pct(liftAsSkiing, onLift)}")
            println("  shown (held): ${shownFlips} changes (${"%.0f".format(shownFlips / hours)}/h), $shownShort within a minute; " +
                "mid-lift said lift ${pct(shownLift, onLift)}, said skiing ${pct(shownSkiing, onLift)}")
            if (wrong.isNotEmpty()) println("  'skiing' on a lift at: ${wrong.joinToString()}")
        }
    }

    private fun pct(a: Int, b: Int) = if (b == 0) "-" else "${a * 100 / b}%"

    /** Ski Tracks' lift segments (start, end) from the archive's Segment.csv. */
    private fun stSegments(skiz: ByteArray): List<Pair<Double, Double>> {
        val zip = app.pistio.core.importing.ZipArchive(skiz)
        val e = zip.entry("Segment.csv") ?: return emptyList()
        return zip.extract(e).decodeToString().lineSequence().map { it.split(',') }
            .filter { it.size > 7 && it[7] == "ski_lift" }
            .map { it[0].toDouble() to it[1].toDouble() }
            .filter { (a, b) -> b - a < 20 * 60 } // the longer ones include a stop at the top
            .toList()
    }

    private fun clock(t: Double): String =
        java.time.Instant.ofEpochSecond(t.toLong()).atZone(java.time.ZoneId.of("Europe/Rome")).toLocalTime().toString()
}
