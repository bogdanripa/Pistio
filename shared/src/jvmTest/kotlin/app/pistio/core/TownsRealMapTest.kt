package app.pistio.core

import app.pistio.core.map.OsmImporter
import kotlin.test.Test
import kotlin.test.assertEquals

/** Real OpenStreetMap data: a valley with sixty villages and hamlets, and two resorts with one town. */
class TownsRealMapTest {
    private fun towns(file: String) = OsmImporter.build("t", "T", javaClass.getResource("/$file-osm.json")!!.readText()).towns.map { it.name }

    @Test
    fun mayrhofenNamesItsVillagesNotEveryHamlet() = assertEquals(setOf("Mayrhofen", "Schwendau", "Lanersbach", "Burgstall", "Finkenberg", "Mösl", "Vorderlanersbach"), towns("mayrhofen").toSet())

    @Test
    fun aResortWithOneTownNamesNone() {
        assertEquals(emptyList(), towns("poiana"))
        assertEquals(emptyList(), towns("kalinderu"))
    }
}
