package app.pistio.core

import app.pistio.core.map.MapLabel
import app.pistio.core.map.MapSymbol
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.PisteMapStyle
import app.pistio.core.map.SkiAreaCatalog
import app.pistio.core.map.Towns
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TownsTest {
    private data class P(val kind: String, val name: String, val lat: Double, val lon: Double, val lifts: Int, val more: String = "")

    /** Where the villages of Les Trois Vallées are, each with [P.lifts] lifts starting in it. */
    private val valleys = listOf(
        P("village", "Val Thorens", 45.298, 6.580, 9),
        P("village", "Les Menuires", 45.324, 6.537, 7),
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
        assertEquals(listOf("Val Thorens", "Les Menuires"), towns.take(2))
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

    /** Real data around Méribel (OpenStreetMap): its hamlet has no more stations near it than Belvedere, a few houses above. */
    @Test
    fun aVillageCalledLikeASkiAreaIsTheOneNamed() {
        fun hamlet(name: String, lat: Double, lon: Double) = mapOf("place" to "hamlet", "name" to name) to Coordinate(lat, lon)
        val places = listOf(hamlet("Belvedere", 45.39300, 6.57480), hamlet("Meribel-les-Allues", 45.39906, 6.56661),
            hamlet("Morel", 45.40379, 6.56915), hamlet("Méribel-Mottaret", 45.37379, 6.58096), hamlet("Méribel Village", 45.41647, 6.56506),
            hamlet("La Gittaz", 45.41196, 6.56169), mapOf("place" to "village", "name" to "Courchevel") to Coordinate(45.41410, 6.63499))
        val lifts = listOf(45.39095, 6.56729, 45.38044, 6.55432, 45.39672, 6.57117, 45.38898, 6.59316, 45.40258, 6.56994, 45.40246, 6.57758,
            45.40483, 6.57893, 45.39435, 6.58842, 45.41538, 6.56543, 45.40508, 6.57796, 45.39088, 6.56802, 45.37715, 6.56348,
            45.39143, 6.56711, 45.38928, 6.58805, 45.39206, 6.56820, 45.39394, 6.57562, 45.39394, 6.57562, 45.39641, 6.58560,
            45.40807, 6.56088, 45.39448, 6.56559, 45.42836, 6.55757, 45.40807, 6.56088, 45.39278, 6.56702, 45.39263, 6.56631,
            45.39692, 6.57395, 45.39633, 6.57452, 45.39129, 6.56685, 45.39052, 6.55976, 45.39528, 6.57459, 45.39420, 6.57507,
            45.39559, 6.57509, 45.39386, 6.57694, 45.40256, 6.58724, 45.40754, 6.60205, 45.39881, 6.58862, 45.38892, 6.59854,
            45.38193, 6.56324, 45.38034, 6.55480, 45.40474, 6.57847, 45.40107, 6.58249, 45.39605, 6.57545, 45.39570, 6.57568,
            45.40470, 6.57818, 45.40346, 6.57729, 45.39661, 6.58468, 45.39647, 6.58534,
            45.37108, 6.58066, 45.34355, 6.57748, 45.37213, 6.58010, 45.37991, 6.59706,
            45.37411, 6.58013, 45.37392, 6.57314, 45.37242, 6.58013, 45.36845, 6.57305, 45.37149, 6.57757, 45.37083, 6.57687,
            45.41479, 6.63308, 45.39621, 6.62032, 45.41456, 6.63215, 45.40634, 6.61408, 45.41401, 6.63175, 45.41051, 6.61624)
            .chunked(2).map { (lat, lon) -> Coordinate(lat, lon) }
        val catalog = SkiAreaCatalog.parse("id\tname\tcountry\tminLat\tminLon\tmaxLat\tmaxLon\n" +
            "e13d9d82f7\tMéribel\tFR\t45.3035\t6.4732\t45.4484\t6.6794\n23365b5cea\tCourchevel\tFR\t45.3653\t6.5777\t45.4412\t6.6858")
        assertTrue("Belvedere" in Towns.across(places, lifts).map { it.name }, "without the ski areas")
        assertEquals(setOf("Méribel", "Méribel-Mottaret", "Courchevel"), Towns.across(places, lifts, catalog.areas).take(3).map { it.name }.toSet())
        assertFalse("Belvedere" in Towns.across(places, lifts, catalog.areas).map { it.name })
        assertFalse("La Gittaz" in Towns.across(places, lifts, catalog.areas).map { it.name }, "one station, where two gondolas meet")
    }

    /** La Tania and La Nouvaz are 440 m apart, with the same lifts around: the one the lifts start from is the resort. */
    @Test
    fun betweenTwoAlikeTheOneWithTheLiftsAtItsDoorIsNamed() {
        fun hamlet(name: String, lat: Double, lon: Double) = mapOf("place" to "hamlet", "name" to name) to Coordinate(lat, lon)
        val lifts = listOf(Coordinate(45.4316, 6.5966), Coordinate(45.4318, 6.5970), Coordinate(45.4314, 6.5960), Coordinate(45.3700, 6.5800))
        val towns = Towns.across(listOf(hamlet("La Nouvaz", 45.43538, 6.60015), hamlet("La Tania", 45.43217, 6.59640),
            mapOf("place" to "village", "name" to "Far") to Coordinate(45.3701, 6.5801)), lifts)
        assertEquals(setOf("La Tania", "Far"), towns.map { it.name }.toSet())
    }

    /** Real places (Ski Arlberg, Alta Badia): the hamlet above has more lifts, the village below is the one people know. */
    @Test
    fun aVillageBeatsAHamletWithMoreLifts() {
        fun place(kind: String, name: String, lat: Double, lon: Double) = mapOf("place" to kind, "name" to name) to Coordinate(lat, lon)
        fun lifts(n: Int, lat: Double, lon: Double) = List(n) { Coordinate(lat + it * 0.0001, lon) }
        assertEquals(setOf("Lech", "Zürs"), Towns.across(
            listOf(place("hamlet", "Oberlech", 47.21844, 10.13757), place("village", "Lech", 47.20912, 10.14013), place("village", "Zürs", 47.17122, 10.16317)),
            lifts(10, 47.2184, 10.1375) + lifts(3, 47.2091, 10.1401) + lifts(5, 47.1712, 10.1631)).map { it.name }.toSet())
        assertEquals(setOf("Corvara", "San Cassiano"), Towns.across(
            listOf(place("hamlet", "Sciüz", 46.54525, 11.88367), place("village", "Corvara - Corvara in Badia", 46.54957, 11.87403),
                mapOf("place" to "village", "name" to "San Ćiascian - St. Kassian - San Cassiano", "name:it" to "San Cassiano") to Coordinate(46.57114, 11.93209)),
            lifts(10, 46.5452, 11.8836) + lifts(3, 46.5495, 11.8740) + lifts(3, 46.5711, 11.9320)).map { it.name }.toSet())
    }

    @Test
    fun aTownsHeightIsNotALiftStations() {
        assertTrue(map(valleys).heightMarks.isEmpty())
    }
}
