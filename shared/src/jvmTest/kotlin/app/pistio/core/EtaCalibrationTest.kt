package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.DayLeg
import app.pistio.core.activity.DayOnMap
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.TrackSource
import app.pistio.core.importing.SkizParser
import app.pistio.core.map.LiftType
import app.pistio.core.map.MapEdge
import app.pistio.core.map.MapWay
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import app.pistio.core.routing.LiftWaits
import app.pistio.core.routing.PaceBook
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.ShortestPathTree
import app.pistio.core.routing.SkierProfile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test

/**
 * Calibrates the router's time estimates against real recorded days: for many A→B trips between map nodes
 * (1–6 consecutive lift rides, runs and walks), what the router says versus how long it really took, broken
 * down into skiing per colour, lift rides, the dead time at the bottom of lifts, and walking.
 *
 * Every day is fitted on the others and validated on itself (leave one day out), then all days together give
 * the suggested constants (blended halfway toward the current ones: it's one skier). Tracks are personal, so
 * they stay outside the repository and nothing here prints positions or clock times. Does nothing unless set:
 *
 *     PISTIO_ETA_TRACKS="/path/day1.skiz:/path/day2.skiz" [PISTIO_OSM_JSON=resort.json] \
 *       ./gradlew :shared:jvmTest --tests '*EtaCalibrationTest*' -i
 *
 * (a directory in the list means every .skiz inside it; the map defaults to the bundled Campiglio extract).
 */
class EtaCalibrationTest {
    private val profile = SkierProfile.ADVANCED

    /** Every estimate the harness compares: the router's rules with the numbers pulled out. */
    data class Model(
        val name: String,
        /** Speed along the slope (m/s) per [PaceBook.key] colour, for this skier. */
        val slope: Map<String, Double>,
        val ride: Map<LiftType, Double>,
        val dead: Map<LiftType, Double>,
        /** Walking (stairs, footpaths: [MapWay.walkOnly] connectors). */
        val walk: Double,
        val unload: Double,
        /** Full-ride seconds per lift way id (OSM `aerialway:duration`, measured rides); else length / line speed. */
        val perLift: Map<String, Double> = emptyMap(),
        /** Skiing, skating or gliding along a skiable connector (station exits, gaps, cat tracks). */
        val skate: Double = walk,
    ) {
        fun rideTime(o: Obs): Double = perLift[o.way.id]?.let { it * o.along / o.way.length } ?: (o.along / ride.getValue(o.lift!!))

        fun predict(o: Obs): Double = when (o.cls) {
            Cls.SKI -> o.along / slope.getValue(o.key)
            Cls.WALK -> o.along / (if (o.way.walkOnly) walk else skate)
            Cls.LIFT -> rideTime(o) + if (o.boards) dead.getValue(o.lift!!) + unload else 0.0
        }

        /** This model with each lift's median measured full ride from [obs] (the personal ride book). */
        fun withPersonalRides(obs: List<Obs>, name: String): Model = copy(name = name, perLift = perLift +
            obs.filter { it.cls == Cls.LIFT && it.along >= 0.8 * it.way.length }.groupBy { it.way.id }
                .mapValues { (_, rs) -> median(rs.map { it.ride * it.way.length / it.along }) })
    }

    enum class Cls { SKI, WALK, LIFT }

    /** One leg of a day: what the model sees ([along] metres of [way]) and what really happened. */
    class Obs(
        val leg: DayLeg,
        val way: MapWay,
        val cls: Cls,
        val key: String,
        val lift: LiftType?,
        val along: Double,
        val boards: Boolean,
        /**
         * Lifts: from arriving at the bottom station (the track first within [STATION_RADIUS] of it) to moving up:
         * the queue and getting on, what [LiftType.boardingTime] stands for.
         */
        var deadGap: Double,
        /** Lifts: from the top until the track leaves the station (capped at [TOP_CAP]). */
        var unloadGap: Double,
        /** The model's edge cost from the real [Router.edgeCost] (current code constants). */
        val codeCost: Double,
        /** Ski/walk: moving time, without the queue shuffle before a lift or getting off one. */
        var moving: Double,
        val from: Coordinate,
        val to: Coordinate,
    ) {
        val ride: Double get() = leg.duration
        /** What this leg really took, the way the router counts it. */
        val actual: Double get() = if (cls == Cls.LIFT) (if (boards) deadGap + unloadGap else 0.0) + ride else moving
        val deadMeasured: Double get() = deadGap
    }

    /** [lap]: A and B are about the same place (a lap, a loop): "fastest from A to B" means nothing there. */
    class Window(val day: String, val legs: List<Obs>, val a: Int, val b: Int, val lap: Boolean, val feasible: Boolean) {
        val actual: Double get() = legs.sumOf { it.actual }
        val codeTaken: Double get() = legs.sumOf { it.codeCost }
        var best: Double = Double.NaN
        var bestSummary: String = ""
    }

    class Day(val label: String, val obs: List<Obs>, val windows: List<Window>) {
        var extra = false
    }

    @Test
    fun calibrateEtas() {
        val spec = System.getenv("PISTIO_ETA_TRACKS") ?: return
        val osmText = System.getenv("PISTIO_OSM_JSON")?.let { File(it).readText() }
            ?: EtaCalibrationTest::class.java.getResource("/campiglio-osm.json")!!.readText()
        val map = OsmImporter.build(System.getenv("PISTIO_RESORT_ID") ?: "madonna-di-campiglio", "Resort", osmText)
        val router = Router(map)
        fun list(v: String?) = v.orEmpty().split(':').filter { it.isNotBlank() }.map(::File).flatMap { f ->
            if (f.isDirectory) f.walk().filter { it.extension.lowercase() == "skiz" }.sortedBy { it.name }.toList() else listOf(f)
        }
        val bbox = map.boundingBox!!.expanded(1000.0)
        val days = mutableListOf<Day>()
        for ((f, extra) in list(spec).map { it to false } + list(System.getenv("PISTIO_ETA_EXTRA")).map { it to true }) {
            val parsed = SkizParser.parse(f.readBytes())
            val inArea = parsed.points.count { bbox.contains(it.coordinate) }.toDouble() / parsed.points.size
            val date = java.time.Instant.ofEpochMilli((parsed.points.first().time * 1000).toLong())
                .atZone(java.time.ZoneId.of("Europe/Rome")).toLocalDate()
            println("=== ${f.name}: $date, ${parsed.points.size} points, ${(inArea * 100).toInt()}% inside this map" +
                if (extra) " (validation only)" else " (fit)")
            if (inArea < 0.5) { println("    not this resort, skipped"); continue }
            days += placeDay("$date", parsed.points, map, router).also { it.extra = extra }
        }
        val fitDays = days.filter { !it.extra }
        if (fitDays.isEmpty()) return

        val before = BEFORE
        val build6 = BUILD6.copy(perLift = map.ways.values.mapNotNull { w -> w.rideTime?.let { w.id to it } }.toMap())
        val code = codeModel(map, router)
        // The harness's model must be the router's rules: same numbers as Router.edgeCost leg by leg.
        val drift = days.flatMap { it.obs }.maxOf { abs(code.predict(it) - it.codeCost) }
        println("\nModel vs Router.edgeCost, largest difference on any leg: ${"%.2f".format(drift)} s")

        for (d in days) reportDay(d)

        // Best routes from the router as it is now (current code constants).
        val trees = HashMap<Int, ShortestPathTree>()
        val cond = RoutingConditions(0.0)
        for (w in days.flatMap { it.windows }) {
            val t = trees.getOrPut(w.a) { router.tree(w.a, profile, cond) }
            val r = router.route(w.b, t, profile, cond) ?: continue
            w.best = r.duration
            w.bestSummary = r.summary
        }

        val groups = listOf("fit days" to fitDays, "validation-only days" to days.filter { it.extra }).filter { it.second.isNotEmpty() }
        for ((g, ds) in groups) {
            println("\n=== Components, $g (median |error| / P90 / median signed error; + means the model says longer than it took)")
            components(ds.flatMap { it.obs }, listOf(before, build6, code))
            val ws = ds.flatMap { it.windows }
            println("\n=== A→B trips, $g, path actually taken (a) — ${ws.size} windows of 1–6 legs")
            for (m in listOf(before, build6, code)) println("  ${m.name.padEnd(30)} ${stats(ws) { w -> w.legs.sumOf { m.predict(it) } }}")
            val trips = ws.filter { !it.lap && it.feasible }
            println("  excluding ${ws.count { !it.lap && !it.feasible }} windows whose path isn't on the graph as travelled " +
                "(a slope crossed sideways or skied against its mapped direction: matching, not routing)")
            println("  excluding ${ws.count { it.lap }} laps (A and B within ${LAP_RADIUS.toInt()} m):")
            for (m in listOf(before, build6, code)) println("  ${m.name.padEnd(30)} ${stats(trips) { w -> w.legs.sumOf { m.predict(it) } }}")
            val routed = trips.filter { !it.best.isNaN() }
            println("=== A→B trips, $g, router's own best route (b) with the code as it is, laps excluded — ${routed.size} windows " +
                "(${ws.count { it.best.isNaN() }} unroutable)")
            println("  all                            ${stats(routed) { it.best }}")
            val near = routed.filter { it.codeTaken <= it.best * 1.25 }
            println("  taken path within 25% of best  ${stats(near) { it.best }}  (${near.size})")
            // Much shorter than the way taken is fine when the skier toured, but a new shortcut (walking up a slope,
            // a connector where there's none) shows up here first: watch the count and the routes.
            val shorter = routed.filter { it.best < it.codeTaken * 0.6 - 60 }
            println("  router's best much shorter than the path taken (<60% and 1 min): ${shorter.size}")
            for (w in shorter.sortedBy { it.best / it.codeTaken }.distinctBy { it.a to it.b }.take(6)) {
                println("    ${mmss(w.codeTaken)} taken [${w.legs.joinToString(" → ") { it.way.displayName }}]  vs  ${mmss(w.best)} best [${w.bestSummary}]")
            }
            // The router's best should never be much longer than the way the skier actually went: when it is,
            // the map or the router is missing something (a gap, a one-way assumption, a missing connection).
            val worse = routed.filter { it.best > it.codeTaken * 1.3 + 60 }.sortedByDescending { it.best - it.codeTaken }
            println("  router's best longer than the path taken (+30% and 1 min): ${worse.size}")
            for (w in worse.distinctBy { it.a to it.b }.take(12)) {
                println("    ${mmss(w.codeTaken)} taken [${w.legs.joinToString(" → ") { it.way.displayName }}]  vs  " +
                    "${mmss(w.best)} best [${w.bestSummary}]")
                if (System.getenv("PISTIO_ETA_DEBUG") != null) diagnose(map, router, w)
            }
        }

        // Leave one day out: fit on the other fit day(s), check on it.
        if (fitDays.size > 1) {
            println("\n=== Cross-day: fit on the other day(s), validate on this one (path taken, all windows)")
            for (test in fitDays) {
                val train = fitDays.filter { it !== test }.flatMap { it.obs }
                val raw = fit(train, code, 1.0, "raw fit on the other day(s)")
                val half = fit(train, code, 0.5, "halfway fit")
                val personal = half.withPersonalRides(train, "halfway fit + per-lift rides")
                println("  validate on ${test.label}:")
                for (m in listOf(before, code, raw, half, personal)) {
                    println("    ${m.name.padEnd(34)} ${stats(test.windows) { w -> w.legs.sumOf { m.predict(it) } }}")
                }
                println("    components on ${test.label}:")
                components(test.obs, listOf(before, code, half), indent = "      ")
            }
        }

        val all = fitDays.flatMap { it.obs }
        val rawAll = fit(all, code, 1.0, "raw fit, fit days")
        val halfAll = fit(all, code, 0.5, "suggested (halfway), fit days")
        println("\n=== Fitted constants (ADVANCED speeds per colour, lifts, walking)")
        printModel(before); printModel(build6); printModel(code); printModel(rawAll); printModel(halfAll)
        for ((g, ds) in groups) {
            println("  $g windows: ${stats(ds.flatMap { it.windows }) { w -> w.legs.sumOf { halfAll.predict(it) } }} with ${halfAll.name}")
        }

        println("\n=== Every lift ridden (fit days): ride = boarding to the top; speed along the mapped line")
        println("  | lift | OSM way | type | length | rides | median ride | measured m/s | default m/s | OSM duration |")
        val osmDur = aerialwayDurations(osmText)
        all.filter { it.cls == Cls.LIFT }.groupBy { it.way.id }.values
            .sortedBy { it.first().way.displayName }.forEach { rides ->
                val w = rides.first().way
                val full = rides.filter { it.along >= 0.8 * w.length }
                val ride = if (full.isNotEmpty()) median(full.map { it.ride * w.length / it.along }) else Double.NaN
                println("  | ${w.displayName} | ${w.id.removePrefix("osm-way-")} | ${w.liftType!!.osmValue} | ${w.length.toInt()} m | " +
                    "${rides.size}${if (full.size < rides.size) " (${full.size} full)" else ""} | " +
                    "${if (ride.isNaN()) "—" else mmss(ride)} | ${if (ride.isNaN()) "—" else "%.1f".format(w.length / ride)} | " +
                    "${"%.1f".format(w.liftType.lineSpeed)} | ${osmDur[w.id]?.let { mmss(it) } ?: "—"} |")
            }

        println("\n=== Connector legs (all days): what they are and how they were travelled")
        val liftEnds = map.ways.values.filter { it.isLift }.flatMap { listOf(it.geometry.first(), it.geometry.last()) }
        fun connKind(w: MapWay): String = when {
            w.provenance != app.pistio.core.map.Provenance.INFERRED -> "osm"
            w.geometry.any { c -> liftEnds.any { it.distanceTo(c) < 5 } } -> "station"
            else -> "gap"
        }
        val conns = days.flatMap { it.obs }.filter { it.cls == Cls.WALK }
        println("  | kind | way m | along m | gps m | descent m | time s | m/s along | m/s gps |")
        for (o in conns.sortedBy { connKind(it.way) }) {
            println("  | ${connKind(o.way)} | ${o.way.length.toInt()} | ${o.along.toInt()} | ${o.leg.distance.toInt()} | ${o.leg.vertical.toInt()} | " +
                "${o.moving.toInt()} | ${"%.1f".format(o.along / o.moving)} | ${"%.1f".format(o.leg.distance / o.leg.duration)} |")
        }

        println("\n=== Example trips (path taken / router best; predicted before → now vs actual)")
        examples(fitDays.flatMap { it.windows }, before, code)
    }

    /**
     * A slope leg that went against the slope's mapped direction (one-way, more than 20 m back along it) can't be
     * routed as travelled whatever the router does: a slope crossed sideways near its end, GPS, or a slope drawn
     * the wrong way in OSM. Those windows test the matching or the map data, not the router. Connectors don't count:
     * which way they run is the importer's call, and part of what's measured.
     */
    private fun feasible(o: Obs): Boolean =
        o.cls != Cls.SKI || o.way.bidirectional || along(o.way.geometry, o.to) - along(o.way.geometry, o.from) > -20

    /** Where the router loses the skier's way: each leg's start and end against the graph. */
    private fun diagnose(map: ResortMap, router: Router, w: Window) {
        val cond = RoutingConditions(0.0)
        fun waysAt(n: Int) = map.edges.filter { it.from == n || it.to == n }.map { map.ways.getValue(it.wayId).displayName }.distinct()
        println("      A on ${waysAt(w.a)}; B on ${waysAt(w.b)}")
        var at = w.a
        for (o in w.legs) {
            val nodes = map.edges.filter { it.wayId == o.way.id }.flatMap { listOf(it.from, it.to) }.distinct()
            val s = nodes.minByOrNull { map.nodes[it].distanceTo(o.from) }!!
            val e = nodes.minByOrNull { map.nodes[it].distanceTo(o.to) }!!
            val t = router.tree(at, profile, cond)
            val t2 = router.tree(s, profile, cond)
            val ends = if (o.way.type == WayType.CONNECTOR) o.way.geometry.joinToString("–") { c ->
                map.ways.values.filter { it.isLift }.firstNotNullOfOrNull { l ->
                    when {
                        l.geometry.first().distanceTo(c) < 5 -> "bottom of ${l.displayName}"
                        l.geometry.last().distanceTo(c) < 5 -> "top of ${l.displayName}"
                        else -> null
                    }
                } ?: "slope"
            } + ", ${o.way.length.toInt()} m, " else ""
            val against = o.cls != Cls.LIFT && along(o.way.geometry, o.to) < along(o.way.geometry, o.from)
            println("      ${o.way.displayName} (${o.way.id}, $ends${if (o.way.bidirectional) "two-way" else "one-way"}${if (against) ", AGAINST its direction" else ""}): " +
                "reach its start ${mmss(t.costTo(s))} (start ${map.nodes[s].distanceTo(o.from).toInt()} m off), " +
                "start→end ${mmss(t2.costTo(e))} vs taken ${mmss(o.codeCost)}; start on ${waysAt(s)}")
            at = e
        }
    }

    // ---- placing a day -------------------------------------------------------------------------------------

    private fun placeDay(label: String, points: List<TrackPoint>, map: ResortMap, router: Router): Day {
        val day = SkiDay.create(label, TrackSource.SKIZ, null, points)
        val pts = day.points
        val legs = DayOnMap(map).legs(pts, day.segments)
        val cond = RoutingConditions(0.0)
        fun idx(t: Double): Int {
            var lo = 0; var hi = pts.size - 1
            while (lo < hi) { val m = (lo + hi) / 2; if (pts[m].time < t) lo = m + 1 else hi = m }
            return lo
        }
        fun at(t: Double) = pts[idx(t)].coordinate
        // The queue shuffle and getting on/off happen near the stations, at walking pace, and the segmenter counts
        // them as skiing: give that time to the lift, as the router does (dead time at the bottom, unload at the top).
        val trimEnd = HashMap<Int, Double>()
        val trimStart = HashMap<Int, Double>()
        val arrive = HashMap<Int, Double>()
        val leave = HashMap<Int, Double>()
        for ((i, l) in legs.withIndex()) {
            val way = l.way ?: continue
            if (l.kind != ActivityKind.LIFT || way.liftType == null) continue
            val bottom = way.geometry.first()
            val floor = if (i > 0) legs[i - 1].start else l.start
            var k = idx(l.start)
            while (k > 0 && pts[k - 1].time >= floor && pts[k - 1].coordinate.distanceTo(bottom) <= STATION_RADIUS) k--
            arrive[i] = min(pts[k].time, l.start)
            if (i > 0 && legs[i - 1].kind == ActivityKind.SKIING) trimEnd[i - 1] = arrive.getValue(i)
            val top = way.geometry.last()
            val ceil = if (i + 1 < legs.size) legs[i + 1].end else l.end
            var j = idx(l.end)
            while (j < pts.size - 1 && pts[j + 1].time <= ceil && pts[j + 1].coordinate.distanceTo(top) <= STATION_RADIUS) j++
            leave[i] = max(pts[j].time, l.end)
            if (i + 1 < legs.size && legs[i + 1].kind == ActivityKind.SKIING) trimStart[i + 1] = leave.getValue(i)
        }
        // Gaps between legs are stopped time (stopped segments); between two ski legs they're pauses.
        var pauses = 0; var pauseTime = 0.0; var topExcess = 0.0; var breaks = 0
        val obs = arrayOfNulls<Obs>(legs.size)
        for ((i, l) in legs.withIndex()) {
            val way = l.way ?: continue
            val prevGap = if (i > 0) l.start - legs[i - 1].end else Double.POSITIVE_INFINITY
            if (l.kind == ActivityKind.SKIING && i > 0 && legs[i - 1].kind == ActivityKind.SKIING && prevGap > 0) {
                pauses++; pauseTime += prevGap
            }
            if (l.kind == ActivityKind.LIFT) {
                val t = way.liftType ?: continue
                val s0 = along(way.geometry, l.from)
                val s1 = along(way.geometry, l.to)
                if (s1 <= s0) continue // ridden backwards
                val boards = l.from.distanceTo(way.geometry.first()) <= 150 || s0 <= 150
                val dead = l.start - arrive.getValue(i)
                if (boards && (prevGap > BREAK || dead > BREAK)) { breaks++; continue } // lunch / arrived from the car park
                val from = if (boards) 0.0 else s0
                val off = leave.getValue(i) - l.end
                if (off > TOP_CAP) topExcess += off - TOP_CAP
                val e = MapEdge(0, 0, way.id, s1 - from, boardsLift = boards)
                val c = router.edgeCost(e, profile, cond, 0.0, weighted = false) ?: continue
                obs[i] = Obs(l, way, Cls.LIFT, "lift", t, s1 - from, boards, dead, min(off, TOP_CAP), c, l.duration, l.from, l.to)
            } else {
                val t0 = max(l.start, trimStart[i] ?: l.start)
                val t1 = min(l.end, trimEnd[i] ?: l.end)
                if (t1 - t0 < 5) continue
                val from = if (t0 > l.start) at(t0) else l.from
                val to = if (t1 < l.end) at(t1) else l.to
                val along = abs(along(way.geometry, to) - along(way.geometry, from))
                if (along < 20) continue
                val cls = if (way.type == WayType.CONNECTOR) Cls.WALK else Cls.SKI
                val e = MapEdge(0, 0, way.id, along, boardsLift = false)
                val c = router.edgeCost(e, profile, cond, 0.0, weighted = false) ?: continue
                obs[i] = Obs(l, way, cls, if (cls == Cls.WALK) "walk" else PaceBook.key(way.difficulty), null, along, false,
                    0.0, 0.0, c, t1 - t0, from, to)
            }
        }
        // Connectors run through station areas, where people stand about (skis on, regrouping, the map) for less than
        // the segmenter's minute: stretches of 15 s or more slower than STANDING are pauses, not walking. Next to a
        // lift they are its dead time (bottom) or getting off (top); elsewhere they're left out like other pauses.
        var standing = 0.0; var toLifts = 0.0
        for (i in obs.indices) {
            val o = obs[i] ?: continue
            if (o.cls != Cls.WALK) continue
            val t1 = min(o.leg.end, trimEnd[i] ?: o.leg.end)
            val t0 = t1 - o.moving
            var slow = 0.0; var run = 0.0
            for (k in idx(t0) + 1..idx(t1)) {
                val dt = pts[k].time - pts[k - 1].time
                if (dt <= 0) continue
                if (pts[k].coordinate.distanceTo(pts[k - 1].coordinate) / dt < STANDING) run += dt
                else { if (run >= 15) slow += run; run = 0.0 }
            }
            if (run >= 15) slow += run
            slow = min(slow, o.moving - 1)
            if (slow <= 0) continue
            o.moving -= slow
            val next = obs.getOrNull(i + 1)?.takeIf { it.cls == Cls.LIFT && it.boards }
            val prev = obs.getOrNull(i - 1)?.takeIf { it.cls == Cls.LIFT }
            when {
                next != null -> { next.deadGap += slow; toLifts += slow }
                prev != null -> {
                    val u = prev.unloadGap + slow
                    if (u > TOP_CAP) topExcess += u - TOP_CAP
                    prev.unloadGap = min(u, TOP_CAP); toLifts += slow
                }
                else -> standing += slow
            }
        }
        // Windows of 1–6 consecutive placed legs, no long break inside, between real map nodes.
        val windows = mutableListOf<Window>()
        for (i in legs.indices) {
            val first = obs[i] ?: continue
            val a = startNode(map, first) ?: continue
            for (j in i until min(legs.size, i + 6)) {
                val o = obs[j] ?: break
                if (j > i && (legs[j].start - legs[j - 1].end > BREAK || (o.cls == Cls.LIFT && !o.boards))) break
                val b = endNode(map, o) ?: continue
                val ls = (i..j).map { obs[it]!! }
                val w = Window(label, ls, a, b, map.nodes[a].distanceTo(map.nodes[b]) < LAP_RADIUS, ls.all { feasible(it) })
                if (a != b && w.actual >= 60) windows += w
            }
        }
        val placed = obs.filterNotNull()
        println("    ${legs.size} legs (${legs.count { it.kind == ActivityKind.LIFT }} lift), ${placed.size} placed on the map; " +
            "$pauses pauses inside runs (stopped ≥ 60 s) totalling ${(pauseTime / 60).toInt()} min, " +
            "${(topExcess / 60).toInt()} min lingering at lift tops beyond ${TOP_CAP.toInt()} s, $breaks long breaks before a lift — " +
            "all left out of skiing speeds and trip times; ${(standing / 60).toInt()} min standing on connectors (pauses), ${(toLifts / 60).toInt()} min given to lifts; " +
            "${windows.size} A→B windows (${windows.count { it.lap }} laps)")
        return Day(label, placed, windows)
    }

    private fun startNode(map: ResortMap, o: Obs): Int? =
        if (o.cls == Cls.LIFT && o.boards) map.nearestNode(o.way.geometry.first())
        else snap(map, o.way, o.from)

    private fun endNode(map: ResortMap, o: Obs): Int? =
        if (o.cls == Cls.LIFT && o.along >= 0.9 * o.way.length) map.nearestNode(o.way.geometry.last())
        else snap(map, o.way, o.to)

    private val wayNodes = HashMap<String, List<Int>>()

    /** The node of [way] nearest [c] (not of whatever slope runs alongside), within 60 m. */
    private fun snap(map: ResortMap, way: MapWay, c: Coordinate): Int? =
        wayNodes.getOrPut(way.id) { map.edges.filter { it.wayId == way.id }.flatMap { listOf(it.from, it.to) }.distinct() }
            .minByOrNull { map.nodes[it].distanceTo(c) }?.takeIf { map.nodes[it].distanceTo(c) <= 60 }

    /** Metres along [g] to the point nearest [p]. */
    private fun along(g: List<Coordinate>, p: Coordinate): Double {
        var best = Double.POSITIVE_INFINITY
        var bestS = 0.0
        var cum = 0.0
        val k = cos(p.latitude * Math.PI / 180) * 111_320.0
        for (i in 1 until g.size) {
            val a = g[i - 1]; val b = g[i]
            val len = a.distanceTo(b)
            val ax = (a.longitude - p.longitude) * k; val ay = (a.latitude - p.latitude) * 110_540
            val dx = (b.longitude - a.longitude) * k; val dy = (b.latitude - a.latitude) * 110_540
            val l2 = dx * dx + dy * dy
            val t = if (l2 > 0) min(1.0, max(0.0, -(ax * dx + ay * dy) / l2)) else 0.0
            val d = Geo.distanceToSegment(p, a, b)
            if (d < best) { best = d; bestS = cum + t * len }
            cum += len
        }
        return bestS
    }

    // ---- fitting ---------------------------------------------------------------------------------------------

    /** Ratio-of-sums speeds and median dead times from [obs], moved [blend] of the way from [base]. */
    private fun fit(obs: List<Obs>, base: Model, blend: Double, name: String): Model {
        fun mix(old: Double, new: Double?) = if (new == null) old else old + (new - old) * blend
        val ski = obs.filter { it.cls == Cls.SKI && counts(it) }.groupBy { it.key }
        val slope = base.slope.mapValues { (k, v) ->
            mix(v, ski[k]?.takeIf { it.size >= MIN_SAMPLES }?.let { ls -> ls.sumOf { it.along } / ls.sumOf { it.moving } })
        }
        val lifts = obs.filter { it.cls == Cls.LIFT }.groupBy { family(it.lift!!) }
        val ride = base.ride.mapValues { (t, v) ->
            mix(v, lifts[family(t)]?.takeIf { it.size >= 3 }?.let { ls -> ls.sumOf { it.along } / ls.sumOf { it.ride } })
        }
        val dead = base.dead.mapValues { (t, v) ->
            mix(v, lifts[family(t)]?.filter { it.boards }?.takeIf { it.size >= 3 }?.let { ls -> median(ls.map { it.deadMeasured }) })
        }
        val walks = obs.filter { it.cls == Cls.WALK && counts(it) }
        val onFoot = walks.filter { it.way.walkOnly }
        val walk = mix(base.walk, onFoot.takeIf { it.size >= MIN_SAMPLES }?.let { ws -> ws.sumOf { it.along } / ws.sumOf { it.moving } })
        val skied = walks.filter { !it.way.walkOnly }
        val skate = mix(base.skate, skied.takeIf { it.size >= MIN_SAMPLES }?.let { ws -> ws.sumOf { it.along } / ws.sumOf { it.moving } })
        val tops = obs.filter { it.cls == Cls.LIFT && it.boards }.map { it.unloadGap }
        val unload = mix(base.unload, tops.takeIf { it.size >= 5 }?.let { median(it) })
        return Model(name, slope, ride, dead, walk, unload, base.perLift, skate)
    }

    /** Lift types that share their numbers in the data (drag lifts, enclosed cabins). */
    private fun family(t: LiftType): String = when (t) {
        LiftType.DRAG_LIFT, LiftType.T_BAR, LiftType.J_BAR, LiftType.PLATTER -> "drag"
        LiftType.GONDOLA, LiftType.MIXED_LIFT -> "gondola"
        else -> t.osmValue
    }

    private fun counts(o: Obs) = o.moving >= 15 && o.along >= 60

    // ---- reporting -------------------------------------------------------------------------------------------

    private fun reportDay(d: Day) {
        println("\n--- ${d.label}: per leg (actual / model now; m/s along the mapped line)")
        val byKey = d.obs.groupBy { if (it.cls == Cls.LIFT) "lift " + family(it.lift!!) else it.key }
        for ((k, ls) in byKey.toSortedMap()) {
            val good = ls.filter { it.cls == Cls.LIFT || counts(it) }
            if (good.isEmpty()) continue
            val sp = good.sumOf { it.along } / good.sumOf { if (it.cls == Cls.LIFT) it.ride else it.moving }
            val extra = if (ls.first().cls == Cls.LIFT) {
                val b = good.filter { it.boards }
                ", dead time median ${median(b.map { it.leg.waitBefore + LiftWaits.LOADING }).toInt()} s (stopped wait + loading), " +
                    "arrival→moving ${median(b.map { it.deadGap }).toInt()} s, top ${median(b.map { it.unloadGap }).toInt()} s"
            } else ""
            println("  ${k.padEnd(14)} ×${good.size.toString().padEnd(3)} ${"%.1f".format(sp)} m/s, " +
                "${(good.sumOf { if (it.cls == Cls.LIFT) it.ride else it.moving } / 60).toInt()} min$extra")
        }
    }

    private fun components(obs: List<Obs>, models: List<Model>, indent: String = "  ") {
        val groups = linkedMapOf<String, Pair<List<Obs>, (Model, Obs) -> Pair<Double, Double>>>()
        for (k in PaceBook.KEYS) {
            val ls = obs.filter { it.cls == Cls.SKI && it.key == k && counts(it) }
            if (ls.isNotEmpty()) groups["ski $k"] = ls to { m, o -> m.predict(o) to o.moving }
        }
        val walks = obs.filter { it.cls == Cls.WALK && counts(it) }
        if (walks.isNotEmpty()) groups["walk/connector"] = walks to { m, o -> m.predict(o) to o.moving }
        for ((f, ls) in obs.filter { it.cls == Cls.LIFT }.groupBy { family(it.lift!!) }.toSortedMap()) {
            groups["ride $f"] = ls to { m, o -> m.rideTime(o) to o.ride }
            val b = ls.filter { it.boards }
            if (b.isNotEmpty()) groups["dead $f"] = b to { m, o -> m.dead.getValue(o.lift!!) to o.deadMeasured }
        }
        val tops = obs.filter { it.cls == Cls.LIFT && it.boards }
        if (tops.isNotEmpty()) groups["unload (top)"] = tops to { m, o -> m.unload to o.unloadGap }
        for ((name, g) in groups) {
            val (ls, f) = g
            // Waits are often near zero: seconds, not percent.
            val seconds = name.startsWith("dead") || name.startsWith("unload")
            val cols = models.joinToString("   ") { m -> if (seconds) errSeconds(ls.map { f(m, it) }) else errs(ls.map { f(m, it) }) }
            println("$indent${name.padEnd(20)} n=${ls.size.toString().padEnd(4)} " + cols)
        }
        println("$indent(columns: ${models.joinToString(" | ") { it.name }})")
    }

    /** Median |error|, P90 |error|, median signed error, in seconds. */
    private fun errSeconds(pairs: List<Pair<Double, Double>>): String {
        val e = pairs.map { (p, a) -> p - a }
        val ab = e.map { abs(it) }.sorted()
        return "%4.0fs  / %4.0fs  / %+4.0fs ".format(median(ab), ab[min(ab.size - 1, (ab.size * 0.9).toInt())], median(e))
    }

    private fun stats(ws: List<Window>, pred: (Window) -> Double): String = errs(ws.map { pred(it) to it.actual })

    /** Median |error| %, P90 |error| %, median signed error % (positive: the model says longer than it took). */
    private fun errs(pairs: List<Pair<Double, Double>>): String {
        if (pairs.isEmpty()) return "—"
        val e = pairs.filter { it.second > 0 }.map { (p, a) -> (p - a) / a * 100 }
        val ab = e.map { abs(it) }.sorted()
        return "%4.0f%% / %4.0f%% / %+4.0f%%".format(median(ab), ab[min(ab.size - 1, (ab.size * 0.9).toInt())], median(e))
    }

    private fun printModel(m: Model) {
        println("  ${m.name}")
        println("    ski m/s: " + PaceBook.KEYS.joinToString(" ") { "$it ${"%.1f".format(m.slope.getValue(it))}" } +
            "; walk ${"%.2f".format(m.walk)}; skiable connectors ${"%.2f".format(m.skate)}; unload ${m.unload.toInt()} s")
        println("    lifts (line m/s, dead s): " + listOf(LiftType.CHAIR_LIFT, LiftType.GONDOLA, LiftType.CABLE_CAR, LiftType.DRAG_LIFT,
            LiftType.ROPE_TOW, LiftType.FUNICULAR).joinToString(" ") { "${it.osmValue} ${"%.1f".format(m.ride.getValue(it))}/${m.dead.getValue(it).toInt()}" })
    }

    private fun examples(ws: List<Window>, before: Model, now: Model) {
        val pool = ws.filter { it.legs.size in 2..4 && !it.best.isNaN() }.sortedBy { it.actual }
        if (pool.isEmpty()) return
        val picks = (0 until 8).map { pool[it * (pool.size - 1) / 7] }.distinct()
        println("  | from → to | legs taken | taken: before / now | router best: now | actual |")
        for (w in picks) {
            val from = w.legs.first().let { if (it.cls == Cls.LIFT) "bottom of ${it.way.displayName}" else it.way.displayName }
            val to = w.legs.last().let { if (it.cls == Cls.LIFT) "top of ${it.way.displayName}" else "end of ${it.way.displayName}" }
            val taken = w.legs.joinToString(" → ") { it.way.displayName }
            println("  | $from → $to | $taken | ${mmss(w.legs.sumOf { before.predict(it) })} / ${mmss(w.legs.sumOf { now.predict(it) })} | " +
                "${mmss(w.best)} (${w.bestSummary}) | ${mmss(w.actual)} |")
        }
    }

    private fun mmss(s: Double) = "%d:%02d".format((s / 60).toInt(), (s % 60).toInt())

    private fun aerialwayDurations(text: String): Map<String, Double> {
        val out = HashMap<String, Double>()
        val els = Json.parseToJsonElement(text).jsonObject["elements"]?.jsonArray ?: return out
        for (el in els) {
            val o = el.jsonObject
            if (o["type"]?.jsonPrimitive?.content != "way") continue
            val v = o["tags"]?.jsonObject?.get("aerialway:duration")?.jsonPrimitive?.content ?: continue
            val id = o["id"]?.jsonPrimitive?.longOrNull ?: continue
            parseDuration(v)?.let { out["osm-way-$id"] = it }
        }
        return out
    }

    /** OSM `aerialway:duration`: minutes, "mm:ss", "6:30 min". */
    private fun parseDuration(v: String): Double? {
        val s = v.replace("min", "").trim()
        if (':' in s) {
            val p = s.split(':').mapNotNull { it.trim().toDoubleOrNull() }
            return if (p.size == 2) p[0] * 60 + p[1] else if (p.size == 3) p[0] * 3600 + p[1] * 60 + p[2] else null
        }
        return s.toDoubleOrNull()?.let { it * 60 }
    }


    private fun codeModel(map: ResortMap, router: Router): Model = Model(
        "now (code)",
        PaceBook.KEYS.associateWith { k -> profile.levelSpeedOn(PisteDifficulty.entries.firstOrNull { it.osmValue == k }) },
        LiftType.entries.associateWith { it.lineSpeed },
        LiftType.entries.associateWith { it.boardingTime },
        router.connectorSpeed,
        LiftWaits.UNLOAD,
        map.ways.values.mapNotNull { w -> w.rideTime?.let { w.id to it } }.toMap(),
        // Skiable connectors at whatever speed the router gives them.
        map.ways.values.firstOrNull { it.type == WayType.CONNECTOR && !it.walkOnly }
            ?.let { w -> router.edgeCost(MapEdge(0, 0, w.id, 100.0, false), profile, RoutingConditions(0.0), 0.0, weighted = false)?.let { 100.0 / it } }
            ?: router.connectorSpeed,
    )

    companion object {
        /** A stop longer than this between legs is a break (lunch, the car), not part of a trip (s). */
        const val BREAK = 15 * 60.0
        /** Time at a lift top beyond this is lingering, not getting off (s). */
        const val TOP_CAP = 180.0
        /** Around a lift station the track is queueing or getting off, not skiing (m). */
        const val STATION_RADIUS = 60.0
        const val MIN_SAMPLES = 5
        /** Slower than this on a connector is standing about, not walking (m/s). */
        const val STANDING = 0.5
        /** A and B closer than this: a lap (m). */
        const val LAP_RADIUS = 200.0

        /** Build 6 as shipped (first calibration): ADVANCED 7.8, gondolas 4.5 m/s, connectors 1.7 m/s, OSM ride times. */
        val BUILD6 = Model(
            "build 6",
            mapOf("novice" to 8.58, "easy" to 8.58, "intermediate" to 8.58, "advanced" to 7.8, "expert" to 5.85, "unknown" to 6.63),
            LiftType.entries.associateWith {
                when (it) {
                    LiftType.CHAIR_LIFT -> 4.0
                    LiftType.GONDOLA, LiftType.MIXED_LIFT -> 4.5
                    LiftType.CABLE_CAR -> 5.0
                    LiftType.DRAG_LIFT, LiftType.T_BAR, LiftType.J_BAR, LiftType.PLATTER -> 3.0
                    LiftType.ROPE_TOW, LiftType.MAGIC_CARPET -> 1.0
                    LiftType.FUNICULAR -> 6.0
                }
            },
            LiftType.entries.associateWith { it.boardingTime },
            1.7,
            30.0,
        )

        /** The constants before any calibration (Build 5), for before/after comparisons. ADVANCED, cruising 9 m/s. */
        val BEFORE = Model(
            "before (Build 5)",
            mapOf("novice" to 9.9, "easy" to 9.9, "intermediate" to 9.9, "advanced" to 9.0, "expert" to 6.75, "unknown" to 7.65),
            LiftType.entries.associateWith {
                when (it) {
                    LiftType.CHAIR_LIFT -> 4.0
                    LiftType.GONDOLA, LiftType.CABLE_CAR, LiftType.MIXED_LIFT -> 5.0
                    LiftType.DRAG_LIFT, LiftType.T_BAR, LiftType.J_BAR, LiftType.PLATTER -> 3.0
                    LiftType.ROPE_TOW, LiftType.MAGIC_CARPET -> 1.0
                    LiftType.FUNICULAR -> 6.0
                }
            },
            LiftType.entries.associateWith {
                when (it) {
                    LiftType.CHAIR_LIFT -> 180.0
                    LiftType.GONDOLA, LiftType.MIXED_LIFT -> 240.0
                    LiftType.CABLE_CAR, LiftType.FUNICULAR -> 420.0
                    LiftType.DRAG_LIFT, LiftType.T_BAR, LiftType.J_BAR, LiftType.PLATTER -> 120.0
                    LiftType.ROPE_TOW, LiftType.MAGIC_CARPET -> 60.0
                }
            },
            1.5,
            30.0,
        )
    }
}

private fun median(v: List<Double>): Double {
    if (v.isEmpty()) return Double.NaN
    val s = v.sorted()
    return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
}
