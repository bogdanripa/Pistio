package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.DayLeg
import app.pistio.core.activity.DayOnMap
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.TrackSource
import app.pistio.core.importing.SkizParser
import app.pistio.core.map.OsmImporter
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import java.io.File
import kotlin.test.Test

/**
 * Replays recorded days (GPX/SKIZ) against a real map: what was ridden and skied, lift waits, speeds per
 * difficulty, where the track left the map, and how the router's time estimates compare with reality.
 * Does nothing unless both are set (tracks are personal, so they stay outside the repository):
 *
 *     PISTIO_TRACKS=/dir/with/skiz PISTIO_OSM_JSON=resort.json PISTIO_RESORT_ID=madonna-di-campiglio \
 *       ./gradlew :shared:jvmTest --tests '*TrackReplayTest*' -i
 */
class TrackReplayTest {
    @Test
    fun replayRecordedDays() {
        val dir = System.getenv("PISTIO_TRACKS") ?: return
        val osm = System.getenv("PISTIO_OSM_JSON") ?: return
        val map = OsmImporter.build(System.getenv("PISTIO_RESORT_ID") ?: "real", "Real", File(osm).readText())
        val router = Router(map)
        val matcher = DayOnMap(map)
        val speeds = mutableMapOf<String, MutableList<Double>>()
        val estimates = mutableListOf<Triple<Double, Double, Double>>() // actual, intermediate, advanced
        val lifts = mutableListOf<Pair<DayLeg, Double>>() // leg, modelled ride time
        val files = File(dir).walk().filter { it.extension.lowercase() == "skiz" }.sortedBy { it.name }.toList()
        for (f in files) {
            val parsed = SkizParser.parse(f.readBytes())
            val day = SkiDay.create(parsed.name, TrackSource.SKIZ, f.name, parsed.points)
            val legs = matcher.legs(day.points, day.segments)
            val s = day.stats
            println("\n=== ${parsed.name}: ${day.points.size} points, ${s.liftRides} lift rides, ${s.runs} runs, " +
                "${s.verticalDescent.toInt()} m down")
            val skiing = legs.filter { it.kind == ActivityKind.SKIING }
            val offMap = skiing.filter { it.way == null }
            val skiTime = skiing.sumOf { it.duration }
            println("  on a mapped slope ${(100 * (1 - offMap.sumOf { it.duration } / skiTime)).toInt()}% of skiing time; " +
                "lifts matched ${legs.count { it.kind == ActivityKind.LIFT && it.way != null }}/${legs.count { it.kind == ActivityKind.LIFT }}")
            for (l in legs) {
                val name = l.way?.let { it.displayName } ?: "— not on the map —"
                val extra = if (l.kind == ActivityKind.LIFT) " wait ${l.waitBefore.toInt()} s" else " ${"%.1f".format(l.speed)} m/s"
                println("  ${clock(l.start)} ${if (l.kind == ActivityKind.LIFT) "LIFT" else "ski "} ${l.duration.toInt()} s " +
                    "${l.distance.toInt()} m ${l.vertical.toInt()} m↕$extra  $name" +
                    if (l.way == null) "  (${"%.5f".format(l.from.latitude)},${"%.5f".format(l.from.longitude)} → ${"%.5f".format(l.to.latitude)},${"%.5f".format(l.to.longitude)})" else "")
                val w = l.way
                if (l.kind == ActivityKind.SKIING && w != null && l.duration > 30) {
                    speeds.getOrPut(w.difficulty?.name ?: if (w.type.name == "CONNECTOR") "CONNECTOR" else "UNKNOWN") { mutableListOf() } += l.speed
                }
                if (l.kind == ActivityKind.LIFT && w != null) {
                    val t = w.liftType
                    if (t != null) lifts += l to w.length / t.lineSpeed
                }
            }
            // From each lift top to the next lift bottom: actual time vs router estimate.
            val liftLegs = legs.withIndex().filter { it.value.kind == ActivityKind.LIFT && it.value.way != null }
            for ((a, b) in liftLegs.zipWithNext()) {
                val top = a.value
                val next = b.value
                val between = legs.subList(a.index + 1, b.index)
                if (between.isEmpty() || between.any { it.kind == ActivityKind.LIFT }) continue
                if (top.way!!.id == next.way!!.id && between.sumOf { it.distance } < 200) continue
                val actual = next.start - next.waitBefore - top.end
                if (actual > 3600) continue
                val dest = map.nearestNode(next.way.geometry.first()) ?: continue
                val cond = RoutingConditions(top.end)
                val mid = router.route(top.to, dest, SkierProfile.INTERMEDIATE, cond)
                val adv = router.route(top.to, dest, SkierProfile.ADVANCED, cond)
                if (mid == null || adv == null) {
                    println("  ! no route from top of ${top.way.displayName} to ${next.way.displayName}")
                    continue
                }
                estimates += Triple(actual, mid.duration, adv.duration)
                val skied = between.mapNotNull { it.way?.displayName }.distinct().joinToString(" → ")
                println("  ${top.way.displayName} top → ${next.way.displayName}: took ${(actual / 60).toInt()} min, " +
                    "estimate ${(mid.duration / 60).toInt()} min (intermediate) / ${(adv.duration / 60).toInt()} min (advanced)\n" +
                    "      skied:  $skied\n      router: ${adv.summary}")
            }
        }
        println("\n=== Speeds on mapped slopes (m/s, legs > 30 s): median / p25–p75")
        for ((k, v) in speeds.toSortedMap()) {
            val s = v.sorted()
            println("  $k: ${"%.1f".format(s[s.size / 2])} / ${"%.1f".format(s[s.size / 4])}–${"%.1f".format(s[s.size * 3 / 4])} (${s.size})")
        }
        println("  model: INTERMEDIATE cruising ${SkierProfile.INTERMEDIATE.cruisingSpeed}, ADVANCED ${SkierProfile.ADVANCED.cruisingSpeed}" +
            " (×0.75 at limit, ×1.1 well below)")
        println("\n=== Lifts: ride time actual vs modelled (length / line speed), wait before boarding")
        for ((name, rides) in lifts.groupBy { it.first.way!!.displayName }.toSortedMap()) {
            val r = rides.map { it.first.duration }.sorted()
            println("  $name ×${rides.size}: ride ${r[r.size / 2].toInt()} s vs ${rides[0].second.toInt()} s, " +
                "waits ${rides.map { it.first.waitBefore.toInt() }}")
        }
        if (estimates.isNotEmpty()) {
            val ratioMid = estimates.map { it.first / it.second }.sorted()
            val ratioAdv = estimates.map { it.first / it.third }.sorted()
            println("\n=== Lift top → next lift bottom, actual ÷ estimate over ${estimates.size} descents: " +
                "intermediate median ${"%.2f".format(ratioMid[ratioMid.size / 2])}, advanced median ${"%.2f".format(ratioAdv[ratioAdv.size / 2])}")
        }
    }

    private fun clock(t: Double): String =
        java.time.Instant.ofEpochMilli((t * 1000).toLong()).atZone(java.time.ZoneId.of("Europe/Rome"))
            .let { "%02d:%02d".format(it.hour, it.minute) }
}
