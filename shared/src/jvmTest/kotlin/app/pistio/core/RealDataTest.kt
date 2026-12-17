package app.pistio.core

import app.pistio.core.map.OsmImporter
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Smoke test against a real Overpass extract. Does nothing unless PISTIO_OSM_JSON points at one:
 * `PISTIO_OSM_JSON=/path/resort.json [PISTIO_RESORT_ID=madonna-di-campiglio] ./gradlew :shared:jvmTest --tests '*RealDataTest*' -i`
 */
class RealDataTest {
    @Test
    fun realResortExtract() {
        val path = System.getenv("PISTIO_OSM_JSON") ?: return
        val map = OsmImporter.build(System.getenv("PISTIO_RESORT_ID") ?: "real", "Real", File(path).readText())
        val router = Router(map)
        val cond = RoutingConditions(Time.now())
        val lifts = map.catalog.filter { it.isLift }
        println("nodes ${map.nodes.size} edges ${map.edges.size} lifts ${lifts.size} pistes ${map.catalog.size - lifts.size} " +
            "named ${(map.namedCoverage * 100).toInt()}% POIs ${map.pointsOfInterest.size}")
        // Local names and facilities, if the resort has them.
        for (q in listOf("let's go to marileva", "take me to 32", "slope 32", "folgarida", "go to spinale", "groste",
                "let's go to 5 lague", "fortini", "take me to 53", "red 53", "pradalago", "hai la cinci lacuri")) {
            val c = app.pistio.core.voice.VoiceCommands.parse(q, map)
            println("  voice \"$q\" → ${c.intent} ${c.destinationName ?: ""} | ${c.reply}")
        }
        for (p in map.places) {
            val r = app.pistio.core.routing.Nearby.find(router, p.destination, app.pistio.core.routing.Need.TOILETS, SkierProfile.INTERMEDIATE, cond)
            val f = app.pistio.core.routing.Nearby.find(router, p.destination, app.pistio.core.routing.Need.FOOD, SkierProfile.INTERMEDIATE, cond)
            println("  at ${p.name}: ${r.spoken} / ${f.spoken}")
        }
        var reachable = 0
        for (lift in lifts) {
            val tree = router.tree(lift.geometry.first(), SkierProfile.ADVANCED, cond)
            val n = lifts.count { tree.isReachable(map.nearestNode(it.geometry.first())!!) }
            reachable += n
            println("  from ${lift.displayName}: $n/${lifts.size} lift bottoms reachable")
        }
        assertTrue(reachable > lifts.size)

        // What voice guidance would say on a few real routes (top of each lift → bottom of the others).
        val tops = lifts.filter { it.liftType?.isEnclosed == true }
        for (from in tops) for (to in lifts.filter { it.id != from.id }.take(3)) {
            val route = router.route(from.geometry.last(), map.nearestNode(to.geometry.first())!!, SkierProfile.INTERMEDIATE, cond) ?: continue
            val ms = app.pistio.core.guidance.ManeuverBuilder.build(route, map)
            println("  ${from.displayName} top → ${to.displayName}: ${route.steps.size} steps, ${ms.size} spoken")
            ms.forEach { println("      @${it.distanceAlong.toInt()} m  ${it.text}") }
            app.pistio.core.guidance.ManeuverBuilder.build(route, map, app.pistio.core.i18n.Speech.RO)
                .forEach { println("      @${it.distanceAlong.toInt()} m  RO: ${it.text}") }
        }

        // Regroup at the bottom of the first lift with the simulated group, minute by minute.
        val hub = lifts.maxBy { l -> map.nodes.indices.count { router.tree(map.nodes[it], SkierProfile.INTERMEDIATE, cond).isReachable(map.nearestNode(l.geometry.first())!!) } }
        val meet = hub.geometry.first()
        val t0 = Time.now()
        val regroup = app.pistio.core.group.Regroup(router, meet, "the bottom of ${hub.displayName}", t0)
        val demo = app.pistio.core.group.DemoGroup(router, meet, t0, cond)
        for (minute in 0..12) {
            val t = t0 + minute * 60.0
            val s = regroup.update(demo.fixes(t), t, RoutingConditions(t))
            println("  regroup +${minute}m: ${s.spoken}${if (s.news.isEmpty()) "" else "  NEWS: " + s.news}")
            if (s.everyoneHere) break
        }

        // The same day in Romanian.
        val ro = app.pistio.core.group.Regroup(router, meet, "baza ${app.pistio.core.i18n.Speech.RO.officialName(hub)}", t0, app.pistio.core.i18n.Speech.RO)
        val demoRo = app.pistio.core.group.DemoGroup(router, meet, t0, cond)
        for (minute in 0..12) {
            val t = t0 + minute * 60.0
            val s = ro.update(demoRo.fixes(t), t, RoutingConditions(t))
            println("  RO +${minute}m: ${s.spoken}${if (s.news.isEmpty()) "" else "  NOUTĂȚI: " + s.news}")
            if (s.everyoneHere) break
        }
    }
}
