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
 * `PISTIO_OSM_JSON=/path/resort.json ./gradlew :shared:jvmTest --tests '*RealDataTest*' -i`
 */
class RealDataTest {
    @Test
    fun realResortExtract() {
        val path = System.getenv("PISTIO_OSM_JSON") ?: return
        val map = OsmImporter.build("real", "Real", File(path).readText())
        val router = Router(map)
        val cond = RoutingConditions(Time.now())
        val lifts = map.catalog.filter { it.isLift }
        println("nodes ${map.nodes.size} edges ${map.edges.size} lifts ${lifts.size} pistes ${map.catalog.size - lifts.size} " +
            "named ${(map.namedCoverage * 100).toInt()}% POIs ${map.pointsOfInterest.size}")
        var reachable = 0
        for (lift in lifts) {
            val tree = router.tree(lift.geometry.first(), SkierProfile.ADVANCED, cond)
            val n = lifts.count { tree.isReachable(map.nearestNode(it.geometry.first())!!) }
            reachable += n
            println("  from ${lift.displayName}: $n/${lifts.size} lift bottoms reachable")
        }
        assertTrue(reachable > lifts.size)
    }
}
