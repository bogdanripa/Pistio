package app.pistio.core

import app.pistio.core.map.OsmImporter
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Lifts that serve no slope are left off the ski map (real Overpass extracts, © OpenStreetMap contributors, ODbL).
 * Bușteni's "Pârtia Kalinderu": the one red run and its chairlift, plus the Bușteni–Babele tourist cable car whose
 * stations are ~1 km and ~4 km from any slope. It showed as a big lift with nothing to ski.
 */
class SkiMapCleanupTest {
    private fun load(name: String) = SkiMapCleanupTest::class.java.getResource("/$name")!!.readText()
    private val everyLift = OsmImporter.Options(liftSlopeRadius = 1e7)

    private fun lifts(m: ResortMap) = m.ways.values.filter { it.isLift }
    private fun pistes(m: ResortMap) = m.ways.values.filter { it.type == WayType.PISTE }

    @Test
    fun kalinderuKeepsTheChairliftAndDropsTheTouristCableCar() {
        val before = OsmImporter.build("k", "Pârtia Kalinderu", load("kalinderu-osm.json"), everyLift)
        val map = OsmImporter.build("k", "Pârtia Kalinderu", load("kalinderu-osm.json"))
        assertEquals(setOf("osm-way-29595654", "osm-way-33421785"), lifts(before).map { it.id }.toSet())
        assertEquals(listOf("osm-way-29595654"), lifts(map).map { it.id }) // the chairlift, not Telecabina Bușteni–Babele
        assertEquals(7, pistes(map).size) // every Kalinderu piece stays
        assertEquals(pistes(before).size, pistes(map).size)
    }

    @Test
    fun realResortsLoseNoSkiLift() {
        for ((file, id) in listOf("campiglio-osm.json" to "madonna-di-campiglio", "poiana-osm.json" to "poiana-brasov", "mayrhofen-osm.json" to "mayrhofen")) {
            val json = load(file)
            val before = OsmImporter.build(id, id, json, OsmImporter.Options.forResort(id).copy(liftSlopeRadius = 1e7))
            val map = OsmImporter.build(id, id, json)
            val dropped = lifts(before).map { it.id }.toSet() - lifts(map).map { it.id }.toSet()
            println("$id: lifts ${lifts(before).size} -> ${lifts(map).size}, pistes ${pistes(before).size} -> ${pistes(map).size}; dropped " +
                dropped.map { before.ways.getValue(it).let { w -> "${w.displayName} (${w.id})" } })
            assertEquals(pistes(before).size, pistes(map).size)
            assertTrue(dropped.size * 10 <= lifts(before).size, "$id dropped too many: $dropped")
        }
    }

    @Test
    fun whatIsClosedForGoodIsLeftOff() {
        // Poiana Brașov: two old platters marked disused, and Slalom, marked abandoned.
        val ids = OsmImporter.build("poiana-brasov", "Poiana Brașov", load("poiana-osm.json")).ways.keys
        for (id in listOf(151628776, 244807624, 1410891732)) assertTrue("osm-way-$id" !in ids, "$id is still there")

        fun gone(vararg t: Pair<String, String>) = OsmImporter.closedForGood(mapOf(*t))
        assertTrue(gone("aerialway" to "chair_lift", "abandoned" to "yes")) // Sinaia's old Valea Dorului chair
        assertTrue(gone("piste:type" to "downhill", "piste:abandoned" to "yes"))
        assertTrue(!gone("piste:type" to "downhill", "piste:status" to "closed")) // for now
        assertTrue(!gone("piste:type" to "downhill", "highway" to "track", "abandoned" to "yes")) // the road is
        assertTrue(!gone("aerialway" to "chair_lift", "abandoned" to "no"))
    }
}
