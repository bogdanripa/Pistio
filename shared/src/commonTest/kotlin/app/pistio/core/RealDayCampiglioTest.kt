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
import app.pistio.core.activity.DayTimeline
import app.pistio.core.activity.TimelineKind
import app.pistio.core.community.LiveReportStyle
import app.pistio.core.map.LiftKind
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.ResortMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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

    /**
     * Standing still for [seconds] after [last], with a few metres of GPS wander; with [rng], a rougher random walk
     * (1-5 m a fix, up to 15 m from the spot) and the odd poor fix, like a phone in a pocket at a hut table.
     */
    private fun stand(last: TrackPoint, seconds: Int, at: Coordinate = last.coordinate, rng: Random? = null): List<TrackPoint> {
        var east = 0.0
        var north = 0.0
        return (1..seconds).map { s ->
            if (rng == null) {
                val wobble = 4e-5 * sin(s / 37.0)
                TrackPoint(last.time + s, Coordinate(at.latitude + wobble, at.longitude + 4e-5 * cos(s / 53.0)), last.altitude,
                    speed = 0.1 + 0.1 * sin(s / 11.0).let { it * it })
            } else {
                val step = 1.0 + 4.0 * rng.nextDouble()
                val dir = rng.nextDouble() * 2 * PI
                east += step * cos(dir)
                north += step * sin(dir)
                val r = sqrt(east * east + north * north)
                if (r > 15.0) { east *= 15.0 / r; north *= 15.0 / r }
                val poor = rng.nextInt(60) == 0
                val e = if (poor) east + 35.0 else east
                TrackPoint(last.time + s, offset(at, north, e), (last.altitude ?: 0.0) + rng.nextDouble() * 6 - 3,
                    horizontalAccuracy = if (poor) 45.0 else 5.0 + 10 * rng.nextDouble(), speed = 0.4 * rng.nextDouble())
            }
        }
    }

    private fun offset(c: Coordinate, north: Double, east: Double) =
        Coordinate(c.latitude + north / 111_320.0, c.longitude + east / (111_320.0 * cos(c.latitude * PI / 180)))

    /** [pts] as a phone reports them: 5 m fixes, and every 45th one a 30 m stray at 40 m accuracy. */
    private fun noisy(pts: List<TrackPoint>, rng: Random?): List<TrackPoint> = if (rng == null) pts else pts.mapIndexed { i, p ->
        if (p.horizontalAccuracy != null) p
        else if (i % 45 == 22) p.copy(coordinate = offset(p.coordinate, 30.0 * (rng.nextDouble() - 0.5), 30.0), horizontalAccuracy = 40.0)
        else p.copy(horizontalAccuracy = 5.0)
    }

    private fun after(prev: List<TrackPoint>) = prev.last().time + 1

    /**
     * The day. [walk] seconds from the gondola's top station to the chair (flat, a few metres down), then [queue]
     * seconds standing at the chair; [bottomStop] and [hutStop] are the two long breaks.
     */
    private fun day(walk: Int = 120, queue: Int = 45, bottomStop: Int = 25 * 60, hutStop: Int = 25 * 60, rng: Random? = null): List<TrackPoint> {
        val out = mutableListOf<TrackPoint>()
        fun add(pts: List<TrackPoint>) { out += noisy(pts, rng) }
        fun stand(last: TrackPoint, seconds: Int) = this.stand(last, seconds, rng = rng)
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
     * The live drawer's "Today" list: runs and lift rides interleaved in the order skied, each lift with its kind
     * (gondola, chair), its climb, and the queue measured before it.
     */
    @Test
    fun todaysListInterleavesRunsAndLifts() {
        for (walk in listOf(60, 120, 180)) for (queue in listOf(0, 45, 90)) {
            val tag = "walk $walk s, queue $queue s"
            val points = day(walk, queue)
            val live = PistioCore.analyseLive(points, map, null, points.last().time)
            val items = live.timeline
            val r = TimelineKind.RUN
            val l = TimelineKind.LIFT
            assertEquals(listOf(l, r, l, r, l, l, r), items.map { it.kind },
                "$tag: " + items.joinToString { if (it.isRun) "run ${it.run!!.number}" else DayTimeline.title(it.lift!!, sp) })
            // Ordered, and the runs are the stats' runs, untouched.
            assertEquals(items.sortedBy { it.start }, items, tag)
            assertEquals(live.runs, items.mapNotNull { it.run }, tag)
            assertEquals(live.stats.liftRides, items.count { it.isLift }, tag)
            assertEquals(items.size, items.map { it.id }.toSet().size, "$tag: ids are unique")

            val lifts = items.mapNotNull { it.lift }
            assertEquals(listOf("Spinale", "Boch", "Spinale", "Spinale II"), lifts.map { it.way?.name }, tag)
            assertEquals(listOf(LiftKind.GONDOLA, LiftKind.CHAIR, LiftKind.GONDOLA, LiftKind.CHAIR), lifts.map { it.kind }, tag)
            assertEquals("Gondola 37 Spinale", DayTimeline.title(lifts[0], sp), tag)
            // Climbs as built: 600, 300, 600 and 160 m (smoothing shaves a little off each end).
            for ((ride, climb) in lifts.zip(listOf(600.0, 300.0, 600.0, 160.0))) {
                assertTrue(ride.vertical in climb * 0.85..climb * 1.02, "$tag: ${ride.way?.name} climbed ${ride.vertical}")
                assertTrue(ride.duration > 60, "$tag: ${ride.way?.name} ride ${ride.duration}")
            }
            // A run starts after the lift before it ends.
            for ((a, b) in items.zipWithNext()) {
                val aEnd = a.run?.end ?: a.lift!!.end
                assertTrue(b.start >= aEnd - 31, "$tag: ${a.id} ends ${aEnd - t0}, ${b.id} starts ${b.start - t0}")
            }
            // The queue at the chair, as measured: at least the time he stood there; a slow walk over (under the
            // detector's shuffle speed, within its radius) may count too.
            val chair = lifts[3]
            if (queue >= 45) {
                val w = assertNotNull(chair.wait, "$tag: chair queue not measured")
                assertTrue(w in queue - 20.0..queue + walk + 40.0, "$tag: chair queue $w")
                val words = LiveReportStyle.wait(w, sp)
                assertEquals(if (w < 60) words else "queue $words", DayTimeline.waitLabel(chair, sp), tag)
            }
            // The Boch queue: a minute at its bottom station.
            val boch = assertNotNull(lifts[1].wait, "$tag: Boch queue not measured")
            assertTrue(boch in 30.0..100.0, "$tag: Boch queue $boch")
        }
        // Without a map: the same order, lifts unnamed.
        val points = day()
        val bare = PistioCore.analyseLive(points, null, null, points.last().time).timeline
        assertEquals(listOf(TimelineKind.LIFT, TimelineKind.RUN, TimelineKind.LIFT, TimelineKind.RUN, TimelineKind.LIFT, TimelineKind.LIFT, TimelineKind.RUN),
            bare.map { it.kind })
        assertTrue(bare.mapNotNull { it.lift }.all { it.way == null && it.kind == LiftKind.GENERIC && it.wait == null })
        assertEquals("Lift", DayTimeline.title(bare.first().lift!!, sp))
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
     * Mid-lift, the newest stretch up to the blue dot is drawn as the lift it is (dashed, joined to the rest of the
     * ride), not as a pink run, at every redraw of every ride: fed as the phone records it, the analysis and live
     * state every ~10 s, the track every ~2 s.
     */
    @Test
    fun midLiftTheNewestStretchIsDrawnAsALift() {
        val all = day(rng = Random(7))
        val fixes = mutableListOf<TrackPoint>()
        for (p in all) if (fixes.isEmpty() || fixes.last().coordinate.distanceTo(p.coordinate) >= 3.0) fixes += p
        val rides = SkiDay.create(null, TrackSource.RECORDED, null, fixes).segments.filter { it.kind == ActivityKind.LIFT }
        assertEquals(4, rides.size)
        val live = app.pistio.core.activity.LiveSpeedTrack()
        var segments = emptyList<app.pistio.core.activity.ActivitySegment>()
        var state: ActivityKind? = null
        var analysedAt = -1e9
        var bad = 0; var checked = 0
        for (n in 2..fixes.size) {
            val sub = fixes.subList(0, n)
            val now = sub.last().time
            if (now - analysedAt >= 10) {
                val a = PistioCore.analyseLive(sub, map, state, now)
                segments = a.segments; state = a.state; analysedAt = now
            }
            if (n % 2 != 0) continue
            val lines = live.update(sub, segments, state)
            // Well into a ride (the live state has had its 30 s) and short of its top station.
            val ride = rides.firstOrNull { now - it.start >= 45 && it.end - now >= 10 } ?: continue
            if (state != ActivityKind.LIFT) continue
            checked++
            val dot = sub.last().coordinate
            val onLift = lines.lifts.any { it.last() == dot }
            val onRun = lines.bands.flatten().any { it.last() == dot }
            if (!onLift || onRun) bad++
            // One dashed line for the whole ride so far: no run piece inside it.
            val from = ride.startIndex + 15
            if (app.pistio.core.activity.LiveTrack.ranges(sub, segments, state).any { (lift, r) -> !lift && r.last > from }) bad++
        }
        assertTrue(checked > 100, "checked $checked")
        assertEquals(0, bad, "redraws mid-lift with the newest stretch drawn as a run (of $checked)")
    }

    /**
     * The live map's track of the whole day, fed as the phone records it (fixes every few metres, the analysis
     * every few seconds): one connected line through every stop and lift, and the speed colours spread over the
     * bands, not nearly all in the fastest one.
     */
    @Test
    fun theLiveTrackIsOneLineAndUsesTheWholeSpeedScale() {
        val all = day(rng = Random(7))
        val fixes = mutableListOf<TrackPoint>()
        for (p in all) if (fixes.isEmpty() || fixes.last().coordinate.distanceTo(p.coordinate) >= 3.0) fixes += p
        val live = app.pistio.core.activity.LiveSpeedTrack()
        var segments = emptyList<app.pistio.core.activity.ActivitySegment>()
        var lines: app.pistio.core.activity.LiveTrackLines? = null
        for (n in 2..fixes.size) {
            val sub = fixes.subList(0, n)
            if (n % 20 == 0 || n == fixes.size) segments = PistioCore.analyse(sub).segments
            if (n % 4 == 0 || n == fixes.size) lines = live.update(sub, segments)
        }
        val l = lines!!
        val pieces = l.bands.flatten() + l.lifts
        // Every piece starts where another ends (but the first) and ends where another starts (but the newest).
        val starts = (pieces.map { it.first() } + fixes.last().coordinate).groupingBy { it }.eachCount()
        val ends = (pieces.map { it.last() } + fixes.first().coordinate).groupingBy { it }.eachCount()
        assertEquals(starts, ends, "loose ends in the track")
        assertEquals(4, l.lifts.size)
        // The four runs and the walk are spread over the scale: the top band holds well under half of the line.
        val length = DoubleArray(l.bands.size)
        l.bands.forEachIndexed { b, ls -> ls.forEach { c -> for (i in 1 until c.size) length[b] += c[i - 1].distanceTo(c[i]) } }
        val share = length.map { it / length.sum() }
        assertTrue(share.count { it > 0.05 } >= 4, "bands used: $share")
        assertTrue(share.last() < 0.4, "top band: $share")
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

    /** The descents of [day] as drawn: path length with the drop (3D), runs only. */
    private fun descentPaths(): Double {
        fun len(path: List<Coordinate>, drop: Double): Double {
            val h = path.zipWithNext().sumOf { (a, b) -> a.distanceTo(b) }
            return sqrt(h * h + drop * drop)
        }
        return len(listOf(top, junction), 150.0) + len(listOf(junction, bochBottom), 150.0) +
            len(listOf(top, Coordinate(45.0085, 25.0045), junction, bochBottom), 300.0) +
            len(listOf(bochBottom, Coordinate(45.0005, 25.003), village), 300.0) +
            len(listOf(hut, chairTop, Coordinate(45.008, 24.995), village), 750.0)
    }

    /**
     * Ski distance, as Ski Tracks counts it: the three descents and nothing else. Not the four lift rides (~3.9 km),
     * the walk to the chair, the wander through the 25 min stops (a 15 m random walk, the odd 45 m-accuracy fix) or
     * the 40 m-accuracy strays along the way. Before (build 7): 6.0 km in the drawer, 11.4 km on the Lock Screen.
     */
    @Test
    fun distanceIsTheDescentsOnly() {
        val descents = descentPaths()
        for ((tag, rng) in listOf("clean" to null, "jitter" to Random(7), "jitter 2" to Random(2026))) {
            val points = day(rng = rng)
            val logged = SkiDay.create(null, TrackSource.RECORDED, null, points).withLiftQueues(map)
            val live = PistioCore.analyseLive(points, map, null, points.last().time).stats
            for (st in listOf(logged.stats, live)) {
                assertTrue(kotlin.math.abs(st.downhillDistance - descents) <= descents * 0.05,
                    "$tag: ski distance ${st.downhillDistance} vs descents $descents")
                assertTrue(st.totalDistance > st.downhillDistance + 3000, "$tag: total ${st.totalDistance} keeps the lifts")
            }
            // One value: the runs add up to the headline, in the logbook and in the drawer's run list.
            val insights = DayInsights.of(logged, map)
            assertEquals(logged.stats.downhillDistance, insights.runs.sumOf { it.distance }, 1.0, tag)
            assertEquals(live.downhillDistance, PistioCore.analyseLive(points, map, null, points.last().time).runs.sumOf { it.distance }, 1.0, tag)
        }
        // The stops' wander and the poor fixes add (almost) nothing.
        val clean = SkiDay.create(null, TrackSource.RECORDED, null, day()).stats.downhillDistance
        val noisy = SkiDay.create(null, TrackSource.RECORDED, null, day(rng = Random(7))).stats.downhillDistance
        assertTrue(kotlin.math.abs(noisy - clean) < 25, "jitter added ${noisy - clean} m")
        // ...and twice as long at the hut changes nothing either.
        val longer = SkiDay.create(null, TrackSource.RECORDED, null, day(hutStop = 50 * 60, rng = Random(7))).stats.downhillDistance
        assertTrue(kotlin.math.abs(longer - noisy) < 25, "a longer hut stop added ${longer - noisy} m")
    }
}
