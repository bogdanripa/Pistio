package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.AutoPause
import app.pistio.core.activity.LiveActivityDetector
import app.pistio.core.activity.LiveStatus
import app.pistio.core.activity.PauseChange
import app.pistio.core.activity.PauseReason
import app.pistio.core.activity.RecordingMode
import app.pistio.core.activity.DayEntryKind
import app.pistio.core.activity.DayInsights
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.TrackSource
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.ResortMap
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A whole real day at Madonna di Campiglio, as Bogdan skied it, rebuilt as a synthetic 1 Hz track:
 *  1. Spinale gondola up; blue 72 into red 73 (a short stop at the junction) down to the Boch chairlift; Boch up.
 *  2. Red 73 onto blue 80 Gendarme, all the way to the bottom; a long stop there (25 min).
 *  3. Spinale gondola up, a short walk and queue at the top, straight onto a chairlift: two lifts, no run.
 *  4. Drinks at the hut by the top of that chair (25 min).
 *  5. One more run down.
 * Three runs, four lift rides, two breaks, nothing else.
 */
class RealDayCampiglioTest {
    /**
     *   1 village ── Spinale gondola ──► 2 Spinale top
     *   2 ── blue 72 ──► 3;  2 ── red 73 (via 8) ──► 3 ── red 73 ──► 4 Boch bottom ── Boch ──► 2
     *   4 ── blue 80 Gendarme (via 11) ──► 1
     *   9 (a short walk from 2) ── Spinale II chair ──► 5, Rifugio Spinale (hut, 10) next to 5
     *   5 ── red 75 (via 7) ──► 1
     */
    private val json = """
    {"elements":[
      {"type":"node","id":1,"lat":45.000,"lon":25.000},
      {"type":"node","id":2,"lat":45.010,"lon":25.000},
      {"type":"node","id":3,"lat":45.006,"lon":25.004},
      {"type":"node","id":4,"lat":45.001,"lon":25.006},
      {"type":"node","id":5,"lat":45.016,"lon":25.003},
      {"type":"node","id":7,"lat":45.008,"lon":24.995},
      {"type":"node","id":8,"lat":45.0085,"lon":25.0045},
      {"type":"node","id":9,"lat":45.0106,"lon":25.0010},
      {"type":"node","id":10,"lat":45.0162,"lon":25.0034,"tags":{"amenity":"restaurant","name":"Rifugio Spinale"}},
      {"type":"node","id":11,"lat":45.0005,"lon":25.003},
      {"type":"way","id":100,"nodes":[1,2],"tags":{"aerialway":"gondola","ref":"37","name":"Spinale"}},
      {"type":"way","id":101,"nodes":[2,3],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"72"}},
      {"type":"way","id":102,"nodes":[2,8,3],"tags":{"piste:type":"downhill","piste:difficulty":"intermediate","ref":"73"}},
      {"type":"way","id":103,"nodes":[3,4],"tags":{"piste:type":"downhill","piste:difficulty":"intermediate","ref":"73"}},
      {"type":"way","id":104,"nodes":[4,2],"tags":{"aerialway":"chair_lift","ref":"41","name":"Boch"}},
      {"type":"way","id":105,"nodes":[4,11,1],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"80","name":"Gendarme"}},
      {"type":"way","id":106,"nodes":[9,5],"tags":{"aerialway":"chair_lift","ref":"38","name":"Spinale II"}},
      {"type":"way","id":107,"nodes":[5,7,1],"tags":{"piste:type":"downhill","piste:difficulty":"intermediate","ref":"75"}}
    ]}
    """
    private val map: ResortMap = OsmImporter.build("campiglio", "Campiglio", json)
    private val sp = Speech(Lang.EN, null)
    private val t0 = 1_797_580_000.0

    private val village = Coordinate(45.000, 25.000)
    private val top = Coordinate(45.010, 25.000)
    private val junction = Coordinate(45.006, 25.004)
    private val bochBottom = Coordinate(45.001, 25.006)
    private val chairTop = Coordinate(45.016, 25.003)
    private val chairBottom = Coordinate(45.0106, 25.0010)
    private val hut = Coordinate(45.0162, 25.0034)

    /** Standing still for [seconds] after [last], with a few metres of GPS wander. */
    private fun stand(last: TrackPoint, seconds: Int, at: Coordinate = last.coordinate): List<TrackPoint> = (1..seconds).map { s ->
        val wobble = 4e-5 * sin(s / 37.0)
        TrackPoint(last.time + s, Coordinate(at.latitude + wobble, at.longitude + 4e-5 * cos(s / 53.0)), last.altitude,
            speed = 0.1 + 0.1 * sin(s / 11.0).let { it * it })
    }

    private fun after(prev: List<TrackPoint>) = prev.last().time + 1

    /**
     * The day. [walk] seconds from the gondola's top station to the chair (flat, a few metres down), then [queue]
     * seconds standing at the chair; [bottomStop] and [hutStop] are the two long breaks.
     */
    private fun day(walk: Int = 120, queue: Int = 45, bottomStop: Int = 25 * 60, hutStop: Int = 25 * 60): List<TrackPoint> {
        val out = mutableListOf<TrackPoint>()
        fun add(pts: List<TrackPoint>) { out += pts }
        // 1. Spinale up, blue 72, a stop, red 73 to the Boch chair, Boch up.
        add(along(listOf(village, top), t0, 5.0) { f -> 1500 + 600 * f })
        add(along(listOf(top, junction), after(out), 10.0) { f -> 2100 - 150 * f })
        add(stand(out.last(), 75))
        add(along(listOf(junction, bochBottom), after(out), 9.0) { f -> 1950 - 150 * f })
        add(stand(out.last(), 60))
        add(along(listOf(bochBottom, top), after(out), 2.5) { f -> 1800 + 300 * f })
        // 2. Red 73 (the upper branch, via 8, then the lower part) onto blue 80 Gendarme to the village; a long stop.
        add(along(listOf(top, Coordinate(45.0085, 25.0045), junction, bochBottom), after(out), 11.0) { f -> 2100 - 300 * f })
        add(along(listOf(bochBottom, Coordinate(45.0005, 25.003), village), after(out), 8.0) { f -> 1800 - 300 * f })
        add(stand(out.last(), bottomStop))
        // 3. Spinale up, walk over to the chair and queue, chair up.
        add(along(listOf(village, top), after(out), 5.0) { f -> 1500 + 600 * f })
        val toChair = top.distanceTo(chairBottom)
        add(along(listOf(top, chairBottom), after(out), toChair / walk) { f -> 2100 - 8 * f })
        if (queue > 0) add(stand(out.last(), queue))
        add(along(listOf(chairBottom, chairTop), after(out), 2.2) { f -> 2092 + 160 * f })
        // 4. Over to the hut for drinks.
        add(along(listOf(chairTop, hut), after(out), 1.0) { f -> 2252 - 2 * f })
        add(stand(out.last(), hutStop))
        // 5. One more run down.
        add(along(listOf(hut, chairTop, Coordinate(45.008, 24.995), village), after(out), 10.0) { f -> 2250 - 750 * f })
        return out
    }

    @Test
    fun theWholeDayIsThreeRunsAndFourLifts() {
        for (walk in listOf(60, 120, 180)) for (queue in listOf(0, 45, 90)) {
            val tag = "walk $walk s, queue $queue s"
            val points = day(walk, queue)
            val day = SkiDay.create(null, TrackSource.RECORDED, null, points).withLiftQueues(map)
            val insights = DayInsights.of(day, map)
            val kinds = insights.entries.map { it.kind }
            val r = DayEntryKind.RUN
            val l = DayEntryKind.LIFT
            val b = DayEntryKind.BREAK
            // Nothing between the gondola and the chair: no run, no "Skiing" row, no break.
            assertEquals(listOf(l, r, l, r, b, l, l, b, r), kinds,
                "$tag: " + insights.entries.joinToString { DayInsights.label(it, sp) })

            assertEquals(3, day.stats.runs, tag)
            assertEquals(3, insights.runs.size, tag)
            assertEquals(listOf(1, 2, 3), insights.runs.map { it.number }, tag)

            // Each ride counted once, in order.
            assertEquals(4, day.stats.liftRides, tag)
            assertEquals(listOf("Spinale", "Boch", "Spinale", "Spinale II"), insights.lifts.map { it.way?.name }, tag)

            // Run 1 crosses two slopes; run 2 crosses from red 73 onto blue 80 (73 is two OSM ways, named once).
            val (run1, run2, run3) = insights.runs
            assertEquals("Blue 72 → Red 73", DayInsights.title(run1, sp), tag)
            assertEquals("Red 73 → Blue 80 Gendarme", DayInsights.title(run2, sp), tag)
            assertEquals("Red 75", DayInsights.title(run3, sp), tag)
            assertTrue(run1.pause in 60.0..90.0, "$tag: run 1 pause ${run1.pause}")
            // The chair's last climbing seconds (its line runs above blue 72) are the ride, not the start of run 2.
            assertEquals(listOf("73", "80"), run2.slopes.map { it.ref }, tag)
            assertTrue(run2.start >= insights.lifts[1].end, "$tag: run 2 starts on the chair")

            // The stop at the bottom and the drinks at the hut: breaks, outside every run, not moving time.
            val (bottom, drinks) = insights.entries.filter { it.isBreak }
            for (br in listOf(bottom, drinks)) {
                assertTrue(insights.runs.none { br.start < it.end && br.end > it.start }, "$tag: break inside a run")
                assertTrue(insights.entries.none { it.isRun && it.number == 0 }, "$tag: an uncounted run row")
            }
            assertTrue(bottom.start >= run2.end - 1 && bottom.pause >= 20 * 60, "$tag: bottom break ${bottom.pause}")
            assertTrue(drinks.start >= insights.lifts[3].end - 1 && drinks.pause >= 23 * 60, "$tag: hut break ${drinks.pause}")
            assertTrue(drinks.end <= run3.start + 1, tag)
            assertTrue(run3.pause < 60, "$tag: run 3 pause ${run3.pause}")

            // Moving time is the runs and the lifts; the two long stops are break time.
            val stops = 25 * 60 * 2.0
            assertTrue(day.stats.breakTime >= stops, "$tag: break time ${day.stats.breakTime}")
            val moving = day.stats.skiingTime + day.stats.liftTime
            val span = points.last().time - points.first().time
            assertTrue(moving <= span - stops, "$tag: moving $moving of $span")
            assertTrue(insights.runs.sumOf { it.movingTime } < 20 * 60, "$tag: run moving time")
            assertTrue(insights.timeSplit.breaks >= stops - 5 * 60, "$tag: split ${insights.timeSplit}")
            // The stop segments themselves.
            val longStops = day.segments.filter { it.kind == ActivityKind.STOPPED && it.duration > 20 * 60 }
            assertEquals(2, longStops.size, tag)
        }
    }

    /**
     * The recorder's auto-pause, fed fix by fix with the live state as the app does: the drinks at the hut by the
     * chair's top station pause it after the 5 min threshold and the run away from it resumes it. The short stops
     * (the junction, the queue at Boch, the walk and queue between gondola and chair) never pause it.
     */
    @Test
    fun theStopAtTheHutAutoPausesAndSkiingAwayResumes() {
        for ((walk, queue) in listOf(60 to 0, 120 to 45, 180 to 90)) {
            val tag = "walk $walk s, queue $queue s"
            val points = day(walk, queue)
            val insights = DayInsights.of(SkiDay.create(null, TrackSource.RECORDED, null, points).withLiftQueues(map), map)
            val (bottom, drinks) = insights.entries.filter { it.isBreak }

            val pause = AutoPause().apply { useMap(map) }
            var live: ActivityKind? = null
            val changes = mutableListOf<Pair<Double, PauseChange>>()
            for (i in points.indices) {
                live = LiveActivityDetector.classify(points.subList(0, i + 1), emptyList(), map, live)
                pause.onFix(points[i], live)?.let { changes += points[i].time to it }
            }
            // Leave the long stop at the bottom station out: it's in the gondola queue's radius, where auto-pause
            // waits 25 min (the stop's length), so it may pause just as he boards and resume right away.
            val elsewhere = changes.filter { (t, _) -> t !in bottom.start..bottom.end + 60 }
            assertEquals(2, elsewhere.size, "$tag: ${changes.map { (t, c) -> "${t - t0} ${c.mode} ${c.trigger}" }}")
            val (pausedAt, paused) = elsewhere[0]
            val (resumedAt, resumed) = elsewhere[1]
            assertEquals(RecordingMode.PAUSED, paused.mode, tag)
            assertEquals(PauseReason.AUTO, paused.reason, tag)
            // 5 min after he stopped moving: that's at the chair's top station, a minute's shuffle before the hut.
            assertTrue(pausedAt - drinks.start in 3 * 60.0..5 * 60.0 + 60, "$tag: paused ${pausedAt - drinks.start} s into the stop")
            assertEquals(RecordingMode.RECORDING, resumed.mode, tag)
            assertEquals(PauseReason.AUTO, resumed.reason, tag)
            assertTrue(resumedAt - drinks.end in -5.0..30.0, "$tag: resumed ${resumedAt - drinks.end} s after the stop")
            assertTrue(resumed.pausedFor in 19 * 60.0..21 * 60.0, "$tag: paused for ${resumed.pausedFor}")
            assertTrue(!pause.isPaused, tag)
        }
    }

    /**
     * The recorder as the phones run it, not the logbook: fixes only every few metres (the distance filter, so few
     * while standing), auto-pause dropping the paused stretch, the app killed and relaunched once (its checkpoint
     * restored, no live state), the drawer's numbers from [PistioCore.analyseLive] every 10 s and a clock tick every
     * 15 s while nothing comes in. The drawer counts the same three runs as the logbook, never more on the way, and
     * never says "Skiing" or "On a lift" at the hut.
     */
    @Test
    fun theLiveDrawerCountsThreeRunsAndKnowsHeIsAtTheHut() {
        for ((walk, queue) in listOf(60 to 0, 120 to 45, 180 to 90)) {
            val tag = "walk $walk s, queue $queue s"
            val all = day(walk, queue)
            val insights = DayInsights.of(SkiDay.create(null, TrackSource.RECORDED, null, all).withLiftQueues(map), map)
            val (bottom, drinks) = insights.entries.filter { it.isBreak }
            // Killed during the stop at the bottom: two minutes of nothing, then relaunched from the checkpoint.
            val killedFrom = bottom.start + 5 * 60
            val killedTo = killedFrom + 120

            val pause = AutoPause().apply { useMap(map) }
            val recorded = mutableListOf<TrackPoint>()
            var state: ActivityKind? = null
            var runs = 0
            var lastAnalysis = Double.NEGATIVE_INFINITY
            var lastFix: TrackPoint? = null
            val atHut = mutableListOf<Pair<Double, String>>()
            var t = all.first().time
            var i = 0
            val end = all.last().time
            while (t <= end) {
                // The fixes the phone delivers this second (none while killed, few while standing).
                while (i < all.size && all[i].time <= t) {
                    val p = all[i++]
                    if (p.time in killedFrom..killedTo) continue
                    val last = lastFix
                    if (last != null && last.coordinate.distanceTo(p.coordinate) < 3.0) continue
                    if (last != null && last.time < killedFrom && p.time > killedTo) state = null // relaunched: unknown
                    lastFix = p
                    pause.onFix(p, state)?.let { if (it.mode == RecordingMode.PAUSED) state = ActivityKind.STOPPED }
                    if (!pause.isPaused) recorded += p
                }
                if (t in killedFrom..killedTo) { t += 1; continue }
                // The clock: auto-pause and the live state move on without fixes too.
                if ((t - all.first().time).toLong() % 15 == 0L && recorded.isNotEmpty()) {
                    pause.tick(t, state)?.let { if (it.mode == RecordingMode.PAUSED) state = ActivityKind.STOPPED }
                    if (!pause.isPaused) state = PistioCore.liveState(recorded, map, state, t)
                }
                if (!pause.isPaused && recorded.size > 10 && t - lastAnalysis >= 10) {
                    lastAnalysis = t
                    val a = PistioCore.analyseLive(recorded, map, state, t)
                    state = a.state
                    assertEquals(a.stats.runs, a.runs.size, "$tag: drawer runs vs its list at ${t - t0}")
                    assertTrue(a.stats.runs >= runs, "$tag: the run count went down at ${t - t0}: $runs → ${a.stats.runs}")
                    runs = a.stats.runs
                    assertTrue(runs <= 3, "$tag: $runs runs at ${t - t0}")
                }
                if (t >= drinks.start + 90 && t <= drinks.end - 5) {
                    atHut += t to LiveStatus.label(state, pause.reason, sp)
                }
                t += 1
            }
            val final = PistioCore.analyseLive(recorded, map, state, end)
            assertEquals(3, final.stats.runs, tag)
            assertEquals(3, final.runs.size, tag)
            // At the hut: stopped, then paused; never skiing or on the lift.
            assertTrue(atHut.isNotEmpty())
            assertTrue(atHut.all { it.second == "Stopped" || it.second == "Paused" },
                "$tag: " + atHut.filter { it.second != "Stopped" && it.second != "Paused" }.take(5).map { "${it.first - drinks.start} ${it.second}" })
            assertTrue(atHut.any { it.second == "Paused" }, tag)
        }
    }
}
