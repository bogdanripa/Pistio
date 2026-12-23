package app.pistio.core

import app.pistio.core.map.MapLabel
import app.pistio.core.map.MapSymbol
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.PisteMapStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TownsTest {
    private data class P(val kind: String, val name: String, val lat: Double, val lon: Double, val lifts: Int, val more: String = "")

    /** Where the villages of Les Trois Vallées are, each with [P.lifts] lifts starting in it. */
    private val valleys = listOf(
        P("hamlet", "Val Thorens", 45.298, 6.580, 9),
        P("hamlet", "Les Menuires", 45.324, 6.537, 7),
        P("village", "Saint-Martin-de-Belleville", 45.380, 6.505, 1),
        P("village", "Méribel", 45.397, 6.566, 5),
        P("village", "Courchevel", 45.415, 6.634, 6),
        P("hamlet", "La Tania", 45.431, 6.596, 3),
        P("hamlet", "Praranger", 45.345, 6.560, 1),
        P("town", "Moûtiers", 45.485, 6.530, 0),
    )

    /** Overpass JSON: each place, its lifts going up 600 m to the east and a slope back down. */
    private fun osm(places: List<P>): String {
        var id = 1L
        val out = mutableListOf<String>()
        fun node(lat: Double, lon: Double, tags: String = "") = (id++).also { out += """{"type":"node","id":$it,"lat":$lat,"lon":$lon$tags}""" }
        for (p in places) {
            node(p.lat, p.lon, ""","tags":{"place":"${p.kind}","name":"${p.name}","ele":"1500"${p.more}}""")
            repeat(p.lifts) { i ->
                val a = node(p.lat + 0.0005 * i, p.lon + 0.001); val b = node(p.lat + 0.0005 * i, p.lon + 0.009)
                out += """{"type":"way","id":${id++},"nodes":[$a,$b],"tags":{"aerialway":"chair_lift","name":"${p.name} $i"}}"""
                out += """{"type":"way","id":${id++},"nodes":[$b,$a],"tags":{"piste:type":"downhill","piste:difficulty":"easy"}}"""
            }
        }
        return """{"elements":[${out.joinToString(",")}]}"""
    }

    private fun map(places: List<P>) = OsmImporter.build("t", "T", osm(places))
    private fun names(places: List<P>) = map(places).towns.map { it.name }
    private fun List<MapLabel>.towns() = filter { it.symbol == MapSymbol.TOWN }.map { it.text }

    @Test
    fun anAreaAcrossValleysNamesItsVillagesTheOnesWithMostLiftsFirst() {
        val towns = names(valleys)
        assertEquals(listOf("Val Thorens", "Courchevel"), towns.take(2).sortedDescending())
        assertFalse("Moûtiers" in towns, "down in the valley, no lift near it")
        assertFalse("Praranger" in towns, "a hamlet with a single lift")
        assertEquals(6, towns.size)
    }

    @Test
    fun anAreaWithOneTownStaysAsItIs() {
        assertEquals(emptyList(), names(valleys.take(1)))
        // A town and a hamlet of it, 1 km apart.
        assertEquals(emptyList(), names(listOf(P("town", "Sinaia", 45.350, 25.550, 3), P("hamlet", "Cota 1000", 45.358, 25.548, 1))))
    }

    @Test
    fun aNameInSeveralLanguagesIsShownInOne() {
        val far = P("village", "Corvara", 46.550, 11.873, 3)
        fun of(name: String, more: String = "") = names(listOf(far, P("village", name, 46.574, 11.672, 3, more))).first { it != "Corvara" }
        assertEquals("Ortisei", of("Urtijëi - Ortisei - St. Ulrich", ""","name:en":"Ortisei""""))
        assertEquals("Urtijëi", of("Urtijëi - Ortisei - St. Ulrich"))
        assertEquals("Hakuba", of("白馬村", ""","name:en":"Hakuba""""))
        assertEquals("Bușteni", of("Bușteni"))
        assertEquals("Saint-Martin-de-Belleville", of("Saint-Martin-de-Belleville", ""","name:en":"St Martin""""))
    }

    @Test
    fun fewerNamesZoomedOutNoneOnceTheValleyFillsTheScreen() {
        val labels = PisteMapStyle.labels(map(valleys))
        fun at(zoom: Double) = PisteMapStyle.visible(labels, zoom).towns()
        assertTrue(at(9.0).size < at(11.75).size)
        assertTrue("Val Thorens" in at(11.75) && "Les Menuires" in at(11.75) && "Courchevel" in at(11.75))
        assertEquals(emptyList(), at(13.5))
        assertEquals(emptyList(), at(8.0))
        assertEquals(emptyList(), PisteMapStyle.dayLabels(labels, emptyList()).towns())
    }

    @Test
    fun aTownGivesWayToAnotherSkiAreasName() {
        val town = PisteMapStyle.labels(map(valleys)).first { it.text == "Courchevel" }
        assertTrue(PisteMapStyle.underAreaName(town, town.at, "Les Trois Vallées", 11.0))
        assertFalse(PisteMapStyle.underAreaName(town, Coordinate(45.30, 6.58), "Les Trois Vallées", 11.0))
    }

    @Test
    fun aQuarterOfATownIsNotNamedBesideIt() {
        val towns = names(valleys + P("village", "Le Praz", 45.424, 6.630, 2))
        assertTrue("Courchevel" in towns && "Le Praz" !in towns)
    }

    @Test
    fun aTownsHeightIsNotALiftStations() {
        assertTrue(map(valleys).heightMarks.isEmpty())
    }
}
