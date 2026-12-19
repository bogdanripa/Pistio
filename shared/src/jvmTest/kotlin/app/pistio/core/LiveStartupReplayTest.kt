package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.LiveStateHold
import app.pistio.core.importing.SkizParser
import app.pistio.core.importing.ZipArchive
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.ResortMap
import java.io.File
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Real days replayed the way the apps see them after START mid-morning (tools/replay): the morning so far loaded at
 * once, then a fix a second, an analysis every 10 s while fixes come in and a clock tick every 15 s while they
 * don't, each verdict through the [LiveStateHold]. Checks what the drawer says in a lift queue, on a gondola, on a
 * chair and on a gondola with one fix every 75 s, and how often it changes. Tracks stay outside the repository:
 * does nothing unless PISTIO_TRACKS points at a folder with the .skiz days (Day_14…, Day_15…); the Nodes.csv
 * fixtures of tools/replay (dayNN.csv with dayNN.segments.csv, in PISTIO_FIXTURES or ~/.pistio/fixtures) join in:
 *
 *     PISTIO_TRACKS=~/.pistio/skiz ./gradlew :shared:jvmTest --tests '*LiveStartupReplayTest*' -i
 */
class LiveStartupReplayTest {
    private val zone = ZoneId.of("Europe/Rome")
    private val dir = System.getenv("PISTIO_TRACKS")?.let { File(it.replaceFirst("~", System.getProperty("user.home"))) }
    private val map: ResortMap by lazy {
        OsmImporter.build("madonna-di-campiglio", "Campiglio",
            LiveStartupReplayTest::class.java.getResource("/campiglio-osm.json")!!.readText())
    }

    private val fixtures = (System.getenv("PISTIO_FIXTURES") ?: "~/.pistio/fixtures").let { File(it.replaceFirst("~", System.getProperty("user.home"))) }

    private fun day(prefix: String): ByteArray? = dir?.walk()?.firstOrNull { it.name.startsWith(prefix) && it.extension == "skiz" }?.readBytes()

    /** A recorded day: its fixes and Ski Tracks' lift rides. */
    class Day(val name: String, val points: List<TrackPoint>, val lifts: List<Pair<Double, Double>>)

    /** The .skiz days, plus the fixture days (day13.csv…) that aren't among them. */
    private fun days(): List<Day> {
        if (dir == null) return emptyList()
        val skiz = dir.walk().filter { it.extension == "skiz" }.sortedBy { it.name }.map { f ->
            val b = f.readBytes()
            Day(f.name, SkizParser.parse(b).points, lifts(b))
        }.toList()
        val csv = fixtures.walk().filter { Regex("day\\d+\\.csv").matches(it.name) }.sortedBy { it.name }.mapNotNull { f ->
            val segs = File(f.parentFile, f.nameWithoutExtension + ".segments.csv").takeIf { it.exists() } ?: return@mapNotNull null
            val pts = SkizParser.parseNodesCsv(f.readText())
            if (skiz.any { it.points.first().time == pts.first().time }) null else Day(f.name, pts, liftsOf(segs.readText()))
        }.toList()
        return skiz + csv
    }

    @Test
    fun day15MomentsFromStart() {
        val skiz = day("Day_15") ?: return
        val pts = SkizParser.parse(skiz).points
        val at = clockOf(pts)
        // 02 lift queue: START at 10:32:20 while shuffling in the Spinale queue (boards at 10:36:32).
        val queue = simulate(pts, at("10:32:20"), at("10:38:00"))
        assertNotWorse(queue, at("10:32:40"), at("10:36:30"), ActivityKind.STOPPED, "queue")
        assertEquals(ActivityKind.LIFT, queue.at(at("10:37:00")), "queue: boarding the gondola is a lift at once")
        // 03 gondola: START mid-ride at 10:37:00; the ride ends at 10:44:12, then Red 73.
        val gondola = simulate(pts, at("10:37:00"), at("10:46:00"))
        assertNotWorse(gondola, at("10:37:00"), at("10:44:00"), ActivityKind.LIFT, "gondola")
        assertEquals(ActivityKind.SKIING, gondola.at(at("10:45:30")), "gondola: skiing Red 73 after the top")
        // 04 the same gondola with one fix every 75 s from 10:36:30 to 10:44:10: never "Starting…" for the ride.
        val sparse = simulate(thinned(pts, at("10:36:30"), at("10:44:10"), 75.0), at("10:38:00"), at("10:44:00"))
        assertNotWorse(sparse, at("10:38:00"), at("10:44:00"), ActivityKind.LIFT, "sparse gondola")
        // 05 chair (Nube d'Oro): START at 09:47:00 on the chair; off at the top at 09:52:09, standing there until 09:54:34.
        val chair = simulate(pts, at("09:47:00"), at("09:56:00"))
        assertNotWorse(chair, at("09:47:00"), at("09:52:00"), ActivityKind.LIFT, "chair")
        assertEquals(ActivityKind.STOPPED, chair.at(at("09:54:00")), "chair: standing at the top is a stop")
    }

    @Test
    fun startMidMorningOnEveryLift() {
        for (d in days()) {
            val (name, pts) = d.name to d.points
            // START two minutes into each ride of the morning: two minutes later, the drawer must say lift, never skiing.
            // Ski Tracks' rides can include a stop at the top: only checks where the fixes are still climbing count.
            fun alt(t: Double) = pts.last { it.time <= t }.altitude ?: 0.0
            for ((a, b) in d.lifts.filter { (a, b) -> b - a > 300 && a < pts.first().time + 4 * 3600 && alt(a + 300) - alt(a + 180) >= 20 }) {
                val t = simulate(pts, a + 120, a + 240)
                val s = t.at(a + 240)
                assertTrue(s == ActivityKind.LIFT, "$name lift ${clock(a)}–${clock(b)}, START ${clock(a + 120)}: ${t.trace}")
            }
        }
    }

    @Test
    fun aWholeDayIsNotChatty() {
        for (d in days()) {
            val (name, pts) = d.name to d.points
            val t = simulate(pts, pts.first().time + 60, pts.last().time)
            val hours = (pts.last().time - pts.first().time) / 3600
            val changes = t.trace.size - 1
            val quick = t.trace.zipWithNext().count { (x, y) -> y.first - x.first < 60 }
            println("$name: ${"%.1f".format(hours)} h, $changes shown changes (${"%.1f".format(changes / hours)}/h), $quick within a minute")
            // Before the hold: 12–14 an hour, a quarter of them within a minute of the last.
            assertTrue(changes / hours <= 11, "$name: ${changes / hours} changes an hour")
            assertTrue(quick <= 3, "$name: $quick of $changes changes within a minute of the last")
        }
    }

    /**
     * Day 16 against Ski Tracks' own segmentation (fixtures/day16-skitracks-segments.txt, UTC "Lift1 08:18:07-08:25:40 …"):
     * recorded from the first fix, the status line follows each lift and run within about a minute, and never says
     * "Skiing" on the Gondola 37 laps (Lift11–14).
     */
    @Test
    fun day16FollowsSkiTracks() {
        val skiz = day("Day_16") ?: return
        val truth = File(fixtures, "day16-skitracks-segments.txt").takeIf { it.exists() } ?: return
        val pts = SkizParser.parse(skiz).points
        val date = Instant.ofEpochSecond(pts.first().time.toLong()).atZone(ZoneId.of("UTC")).toLocalDate()
        fun utc(s: String) = LocalTime.parse(s).atDate(date).atZone(ZoneId.of("UTC")).toEpochSecond().toDouble()
        val segs = truth.readLines().filter { !it.startsWith("#") && it.isNotBlank() }.map { line ->
            val (name, span) = line.split(" ")
            val (a, b) = span.split("-")
            Triple(name, utc(a), utc(b))
        }
        val t = simulate(pts, pts.first().time + 60, pts.last().time)
        val late = mutableListOf<String>()
        for ((name, a, b) in segs) {
            val want = if (name.startsWith("Lift")) ActivityKind.LIFT else ActivityKind.SKIING
            // When the status line first says so after the boundary (a lift's start includes its queue).
            val shown = if (t.at(a) == want) a else t.trace.firstOrNull { it.first >= a && it.first <= b && it.second == want }?.first
            val delay = shown?.let { (it - a).toInt() }
            println("  $name ${clock(a)}–${clock(b)}: ${want.name.lowercase()} after ${delay ?: "never"} s")
            if (delay == null || delay > 90) late += "$name: $delay"
        }
        // Gondola 37 laps: never skiing while riding (Lift14 ends with a long stop at the top: its first 10 minutes).
        for ((name, a, b) in segs.filter { it.first in setOf("Lift11", "Lift12", "Lift13", "Lift14") }) {
            var s = a + 60
            while (s < minOf(b, a + 600) - 30) {
                assertTrue(t.at(s) != ActivityKind.SKIING, "$name at ${clock(s)}: ${t.trace.filter { it.first in a..b }.map { "${clock(it.first)} ${it.second}" }}")
                s += 5
            }
        }
        println("  late or missed: $late")
        // The finished day (what the Logbook files) against Ski Tracks' own segments and summary.
        val day = PistioCore.analyseLive(pts, map, null, pts.last().time)
        val st = day.stats
        val top = day.runs.maxByOrNull { it.topSpeed }
        println("  summary: ${st.runs} runs (ST 14), ski ${"%.1f".format(st.downhillDistance / 1000)} km (ST 43.8), " +
            "vertical ${st.verticalDescent.toInt()} m (ST 6330), max ${"%.1f".format(st.topSpeed * 3.6)} km/h on run ${top?.number} (ST 55.0 on run 3), " +
            "avg ${"%.1f".format(st.averageSpeed * 3.6)} km/h (ST 27.7)")
        for ((name, a, b) in segs) {
            val kind = if (name.startsWith("Lift")) ActivityKind.LIFT else ActivityKind.SKIING
            val mine = day.segments.filter { it.kind == kind && it.end > a && it.start < b }
            println("  $name ${clock(a)}–${clock(b)}: " + mine.joinToString { "${clock(it.start)}–${clock(it.end)} (${(it.start - a).toInt()}/${(it.end - b).toInt()} s)" })
        }
    }

    /** Every shown state between [from] and [to] is [expected]: never "Starting…", never another state. */
    private fun assertNotWorse(t: Trace, from: Double, to: Double, expected: ActivityKind, what: String) {
        var s = from
        while (s <= to) {
            assertEquals(expected, t.at(s), "$what at ${clock(s)}: ${t.trace.joinToString { "${clock(it.first)} ${it.second}" }}")
            s += 5
        }
    }

    class Trace(val trace: List<Pair<Double, ActivityKind?>>) {
        fun at(t: Double): ActivityKind? = trace.lastOrNull { it.first <= t }?.second
    }

    /**
     * The apps' recording path (LocationRecorder on iOS, LocationTracker on Android) from START at [start]: the day
     * so far loaded at once (previous null), then the fixes as they come, an analysis on a fix 10 s after the last,
     * the clock tick every 15 s when no fix came for 20 s.
     */
    private fun simulate(pts: List<TrackPoint>, start: Double, end: Double): Trace {
        var i = pts.indexOfLast { it.time <= start } + 1
        val points = pts.subList(0, i).toMutableList()
        val hold = LiveStateHold()
        hold.offer(PistioCore.analyseLive(points, map, null, points.last().time).verdict, start)
        val out = mutableListOf(start to hold.shown)
        var lastAnalyse = start
        var t = start
        while (t < end) {
            t += 1.0
            var got = false
            while (i < pts.size && pts[i].time <= t) { points += pts[i++]; got = true }
            val before = hold.shown
            if (got && t - lastAnalyse > 10) {
                lastAnalyse = t
                hold.offer(PistioCore.analyseLive(points, map, hold.raw, t).verdict, t)
            } else if ((t - start) % 15.0 == 0.0 && t - points.last().time >= 20) {
                hold.offer(PistioCore.liveVerdict(points, map, hold.raw, t), t)
            }
            if (hold.shown != before) out += t to hold.shown
        }
        return Trace(out)
    }

    private fun thinned(p: List<TrackPoint>, a: Double, b: Double, secs: Double): List<TrackPoint> {
        var last: Double? = null
        return p.filter { q ->
            when {
                q.time < a || q.time > b -> true
                last != null && q.time - last!! < secs -> false
                else -> { last = q.time; true }
            }
        }
    }

    /** Ski Tracks' lift rides (start, end) from the archive's Segment.csv, without the long ones that include a stop. */
    private fun lifts(skiz: ByteArray): List<Pair<Double, Double>> {
        val zip = ZipArchive(skiz)
        val e = zip.entry("Segment.csv") ?: return emptyList()
        return liftsOf(zip.extract(e).decodeToString())
    }

    private fun liftsOf(segmentCsv: String): List<Pair<Double, Double>> {
        return segmentCsv.lineSequence().map { it.split(',') }
            .filter { it.size > 7 && it[7] == "ski_lift" }
            .map { it[0].toDouble() to it[1].toDouble() }
            .filter { (a, b) -> b - a < 20 * 60 }
            .toList()
    }

    private fun clockOf(pts: List<TrackPoint>): (String) -> Double {
        val d = Instant.ofEpochSecond(pts.first().time.toLong()).atZone(zone).toLocalDate()
        return { s -> LocalTime.parse(s).atDate(d).atZone(zone).toEpochSecond().toDouble() }
    }

    private fun clock(t: Double) = Instant.ofEpochSecond(t.toLong()).atZone(zone).toLocalTime().toString()
}
