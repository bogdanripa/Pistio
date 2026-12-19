package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.LiveStateHold
import app.pistio.core.importing.SkizParser
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.ResortMap
import java.io.File
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The app killed mid-day and relaunched (an update, a crash, iOS ending it): the day comes back from the checkpoint
 * with a fresh [LiveStateHold], the recorders analyse it at once (LocationRecorder.resume / LocationTracker), then
 * fixes come in again: an analysis on a fix 10 s after the last, the clock tick every 15 s when no fix came for 20 s.
 * The drawer must never say "Starting…" for a day that already has fixes, and must show what the skier does within
 * a minute of the relaunch. Uses Day 16 from the tools/replay fixtures (~/.pistio/fixtures/day16.csv, outside the
 * repository): does nothing without it.
 */
class LiveRestoreReplayTest {
    private val fixtures = (System.getenv("PISTIO_FIXTURES") ?: "~/.pistio/fixtures").let { File(it.replaceFirst("~", System.getProperty("user.home"))) }
    private val map: ResortMap by lazy {
        OsmImporter.build("madonna-di-campiglio", "Campiglio",
            LiveRestoreReplayTest::class.java.getResource("/campiglio-osm.json")!!.readText())
    }

    private fun day16(): List<TrackPoint>? =
        File(fixtures, "day16.csv").takeIf { it.exists() }?.let { SkizParser.parseNodesCsv(it.readText()) }

    private fun utc(pts: List<TrackPoint>, s: String): Double {
        val date = Instant.ofEpochSecond(pts.first().time.toLong()).atZone(ZoneId.of("UTC")).toLocalDate()
        return LocalTime.parse(s).atDate(date).atZone(ZoneId.of("UTC")).toEpochSecond().toDouble()
    }

    @Test
    fun restoredDayShowsAStateWithinAMinute() {
        val pts = day16() ?: return
        val kill = utc(pts, "14:12:40")
        // Bogdan's relaunch on build 21 (33 s), a slow one, and one long enough that the checkpoint is stale.
        for (gap in listOf(33.0, 90.0, 180.0, 600.0)) {
            val t = restore(pts, kill, gap, kill + gap + 300)
            val relaunch = kill + gap
            assertNotNull(t.at(relaunch), "gap $gap: \"Starting…\" right after the restore: ${t.trace}")
            for (s in t.trace) assertNotNull(s.second, "gap $gap: back to \"Starting…\" at ${s.first - relaunch} s: ${t.trace}")
            // What the replay of the whole day (never killed) says a minute after the relaunch.
            val truth = whole(pts, relaunch + 60)
            val shown = t.trace.firstOrNull { it.first >= relaunch && it.second == truth }
            println("gap $gap: ${t.trace.map { "${(it.first - relaunch).toInt()} s ${it.second}" }}, uninterrupted: $truth")
            assertTrue(shown != null && shown.first - relaunch <= 60 || t.at(relaunch) == truth,
                "gap $gap: $truth not shown within 60 s of the relaunch: ${t.trace}")
        }
    }

    @Test
    fun restoredDayWithNoNewFixesIsAStop() {
        val pts = day16() ?: return
        val kill = utc(pts, "14:12:40")
        val saved = pts.filter { it.time <= kill }
        // Standing still (or a simulator with a fixed location): no fix at all after the relaunch.
        for (gap in listOf(33.0, 600.0)) {
            val hold = LiveStateHold()
            val now = kill + gap
            hold.offer(PistioCore.analyseLive(saved, map, null, now).verdict, now)
            assertEquals(ActivityKind.STOPPED, hold.shown, "gap $gap: at the relaunch")
            var t = now
            while (t < now + 300) {
                t += 15
                hold.offer(PistioCore.liveVerdict(saved, map, hold.raw, t), t)
                assertEquals(ActivityKind.STOPPED, hold.shown, "gap $gap at ${t - now} s")
            }
        }
    }

    class Trace(val trace: List<Pair<Double, ActivityKind?>>) {
        fun at(t: Double): ActivityKind? = trace.lastOrNull { it.first <= t }?.second
    }

    /** The day recorded up to [kill], restored [gap] seconds later, then the fixes after the relaunch until [end]. */
    private fun restore(pts: List<TrackPoint>, kill: Double, gap: Double, end: Double): Trace {
        val points = pts.filter { it.time <= kill }.toMutableList()
        var i = pts.indexOfFirst { it.time > kill + gap }
        val start = kill + gap
        val hold = LiveStateHold()
        hold.offer(PistioCore.analyseLive(points, map, null, start).verdict, start)
        return run(pts, points, i, hold, start, end)
    }

    /** The shown state at [at] of the same day recorded without a break. */
    private fun whole(pts: List<TrackPoint>, at: Double): ActivityKind? {
        val start = pts.first().time + 60
        val points = pts.filter { it.time <= start }.toMutableList()
        val hold = LiveStateHold()
        hold.offer(PistioCore.analyseLive(points, map, null, start).verdict, start)
        return run(pts, points, points.size, hold, start, at).at(at)
    }

    private fun run(pts: List<TrackPoint>, points: MutableList<TrackPoint>, from: Int, hold: LiveStateHold, start: Double, end: Double): Trace {
        var i = from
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
}
