package app.pistio.core

import app.pistio.core.conditions.ConditionsAsk
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.ResortInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** What screens ask a map for on every redraw is worked out once, where the map is read. */
class PreparedMapTest {
    private val json = javaClass.getResource("/kalinderu-osm.json")!!.readText()

    @Test fun aBuiltMapAnswersTheSameAndOnlyOnce() {
        val built = PistioCore.buildMap("k", "Pârtia Kalinderu", json, app.pistio.core.map.SkiAreaCatalog.EMPTY)
        val plain = OsmImporter.build("k", "Pârtia Kalinderu", json)
        val box = assertNotNull(built.boundingBox)
        assertEquals(BoundingBox.enclosing(plain.nodes), box)
        assertSame(box, built.boundingBox)
        assertSame(built.liftEnds, built.liftEnds)
        val lifts = built.edges.filter { built.ways[it.wayId]?.isLift == true }.map { it.wayId }.toSet()
        assertTrue(lifts.isNotEmpty())
        assertEquals(lifts.size, built.liftEnds.size)
        val info = ResortInfo("k", "Pârtia Kalinderu", box)
        assertEquals(ConditionsAsk.of(info, plain), ConditionsAsk.of(info, built))
    }
}
