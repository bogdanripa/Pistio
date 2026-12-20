package app.pistio.core

import app.pistio.core.community.Contribution
import app.pistio.core.community.applying
import app.pistio.core.i18n.Speech
import app.pistio.core.map.Fuzzy
import app.pistio.core.map.MapSymbol
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.PisteMapStyle
import app.pistio.core.Coordinate
import app.pistio.core.map.MapWay
import app.pistio.core.map.PointOfInterest
import app.pistio.core.map.Provenance
import app.pistio.core.map.ResortMap
import app.pistio.core.map.SeedName
import app.pistio.core.map.ToiletLevel
import app.pistio.core.map.WayType
import app.pistio.core.routing.Nearby
import app.pistio.core.routing.Need
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import app.pistio.core.voice.VoiceCommands
import app.pistio.core.voice.VoiceIntent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The sample resort with huts, a bar and toilets, local names, and a number shared by a lift and a
 * slope (like Campiglio's lift 32 and slope 32):
 *
 *   Fortini chair is lift 32; blue 14 becomes slope 32; Ursul drag is lift 55.
 *   Cabana at the top, its toilets downstairs (level -1).
 *   Rifugio Lupului on red 53, mapped as a building and as a point; step-free toilets.
 *   Bar Ursul by the drag lift; public toilets on slope 32; a pizzeria down in the village.
 */
object Mountain {
    val JSON = SampleResort.JSON
        .replace("""{"aerialway":"chair_lift","name":"Fortini"}""", """{"aerialway":"chair_lift","name":"Fortini","ref":"32"}""")
        .replace("""{"aerialway":"drag_lift","name":"Ursul"}""", """{"aerialway":"drag_lift","name":"Ursul","ref":"55"}""")
        .replace(""""piste:difficulty":"easy","ref":"14"""", """"piste:difficulty":"easy","ref":"32"""")
        .replace("""    ]}""", """,
      {"type":"node","id":12,"lat":45.0102,"lon":25.0002,"tags":{"amenity":"toilets","level":"-1"}},
      {"type":"node","id":20,"lat":45.00495,"lon":25.00215},
      {"type":"node","id":21,"lat":45.00495,"lon":25.00235},
      {"type":"node","id":22,"lat":45.00515,"lon":25.00235},
      {"type":"node","id":23,"lat":45.00515,"lon":25.00215},
      {"type":"way","id":200,"nodes":[20,21,22,23,20],"tags":{"tourism":"alpine_hut","name":"Rifugio Lupului","toilets:wheelchair":"yes"}},
      {"type":"node","id":24,"lat":45.0050,"lon":25.0023,"tags":{"amenity":"restaurant","name":"Rifugio Lupului"}},
      {"type":"node","id":25,"lat":45.0061,"lon":25.0101,"tags":{"amenity":"bar","name":"Bar Ursul"}},
      {"type":"node","id":26,"lat":45.0031,"lon":25.0061,"tags":{"amenity":"toilets"}},
      {"type":"node","id":27,"lat":45.0300,"lon":25.0300,"tags":{"amenity":"restaurant","name":"Pizzeria Sat"}}
    ]}""")

    val names = listOf(
        SeedName("Pradalago", listOf("prada lago"), "32", WayType.LIFT),
        SeedName("Fortini", listOf("32", "the 32"), "32", WayType.LIFT, toTop = false, isArea = false),
        SeedName("5 Laghi", listOf("5 lague", "cinque laghi"), "55", WayType.LIFT),
    )

    fun map(): ResortMap = OsmImporter.build("mountain", "Mountain", JSON, OsmImporter.Options(names = names))
}

class MountainTest {
    private val map = Mountain.map()
    private val router = Router(map)
    private val cond = RoutingConditions(1_700_000_000.0)
    private fun poi(name: String) = map.pointsOfInterest.single { it.name == name }

    @Test
    fun hutsBarsAndToilets() {
        val kinds = map.pointsOfInterest.filter { it.kind != PointOfInterest.Kind.LIFT_STATION }.groupingBy { it.kind }.eachCount()
        assertEquals(mapOf(PointOfInterest.Kind.RESTAURANT to 2, PointOfInterest.Kind.BAR to 1, PointOfInterest.Kind.TOILETS to 1), kinds)
        assertTrue(map.pointsOfInterest.none { it.name == "Pizzeria Sat" }, "village restaurants are left out")
        // The Cabana's toilets are its own, downstairs.
        assertEquals(true, poi("Cabana").toilets)
        assertEquals(ToiletLevel.STAIRS, poi("Cabana").toiletLevel)
        // Mapped twice, kept once; step-free toilets are only probably at slope level.
        val lupului = poi("Rifugio Lupului")
        assertEquals(ToiletLevel.SLOPE_LEVEL, lupului.toiletLevel)
        assertEquals(Provenance.INFERRED, lupului.toiletSource)
        assertNull(poi("Bar Ursul").toilets)
    }

    @Test
    fun nearestToiletsBySkiingTimeAvoidingStairs() {
        val top = SampleResort.top
        val r = Nearby.find(router, top, Need.TOILETS, SkierProfile.INTERMEDIATE, cond)
        // The Cabana is right here, but downstairs; Rifugio Lupului is a couple of minutes down the red, step-free.
        assertEquals("Rifugio Lupului", r.best?.poi?.name)
        assertTrue(r.spoken.startsWith("Nearest toilets: Rifugio Lupului, about 2 minutes."), r.spoken)
        assertTrue(r.spoken.endsWith("Probably at slope level."), r.spoken)
        val stepFree = Nearby.find(router, top, Need.TOILETS, SkierProfile.INTERMEDIATE, cond, stepFreeOnly = true)
        assertEquals(listOf("Rifugio Lupului"), stepFree.options.map { it.poi.name })
        val ro = Nearby.find(router, top, Need.FOOD, SkierProfile.INTERMEDIATE, cond, Speech.RO)
        assertTrue(ro.spoken.startsWith("Cel mai apropiat loc de mâncat: Cabana"), ro.spoken)
    }

    @Test
    fun oneToiletReportFixesTheMap() {
        val now = 1_700_000_000.0
        val cabana = poi("Cabana")
        val level = map.applying(listOf(Contribution.toilets(cabana, ToiletLevel.SLOPE_LEVEL, map.id, "ana", now)), now)
            .pointsOfInterest.single { it.id == cabana.id }
        assertEquals(ToiletLevel.SLOPE_LEVEL, level.toiletLevel)
        assertEquals(Provenance.COMMUNITY, level.toiletSource)
        val none = map.applying(listOf(Contribution.toilets(cabana, null, map.id, "ana", now)), now)
            .pointsOfInterest.single { it.id == cabana.id }
        assertEquals(false, none.toilets)
        assertFalse(none.hasToilets)
    }

    @Test
    fun askingForToiletsFoodAndDrink() {
        assertEquals(VoiceIntent.FIND_TOILETS, VoiceCommands.parse("where are the toilets?", map).intent)
        assertTrue(VoiceCommands.parse("toilets without stairs", map).stepFree)
        assertFalse(VoiceCommands.parse("I need a toilet", map).stepFree)
        assertEquals(VoiceIntent.FIND_TOILETS, VoiceCommands.parse("unde e toaleta", map, Speech.RO).intent)
        assertEquals(VoiceIntent.FIND_FOOD, VoiceCommands.parse("where can we eat", map).intent)
        assertEquals(VoiceIntent.FIND_FOOD, VoiceCommands.parse("unde mâncăm", map, Speech.RO).intent)
        assertEquals(VoiceIntent.FIND_DRINK, VoiceCommands.parse("o bere?", map, Speech.RO).intent)
        // A named hut is a destination, not "the nearest restaurant".
        val named = VoiceCommands.parse("take me to rifugio lupului", map)
        assertEquals(VoiceIntent.NAVIGATE, named.intent)
        assertEquals("Rifugio Lupului", named.destinationName)
    }

    @Test
    fun localNamesAndSharedNumbers() {
        // "32" alone is the lift, as the group says it; "slope 32" is still the slope.
        val lift = VoiceCommands.parse("let's go to 32", map)
        assertEquals("Fortini", lift.way?.name)
        assertEquals(SampleResort.bottom, lift.destination)
        assertEquals(WayType.PISTE, VoiceCommands.parse("take me to slope 32", map).way?.type)
        // Areas lead to the top of their lift, even misheard.
        val area = VoiceCommands.parse("go to pradalgo", map)
        assertEquals("Pradalago", area.place?.name)
        assertEquals(SampleResort.top, area.destination)
        assertEquals("Navigating to Pradalago, the top of the Fortini chairlift.", area.reply)
        assertEquals(VoiceIntent.NAVIGATE, VoiceCommands.parse("Pradalago", map).intent)
        assertEquals("5 Laghi", VoiceCommands.parse("take me to cinque laghi", map).place?.name)
        assertEquals("5 Laghi", VoiceCommands.parse("let's go to 5 lague", map).place?.name)
        assertEquals("Navighez spre Pradalago, sus la telescaunul 32 Fortini.",
            VoiceCommands.parse("hai la pradalago", map, Speech.RO).reply)
    }

    @Test
    fun fuzzyNames() {
        assertEquals(1, Fuzzy.distance("marileva", "marilleva"))
        assertTrue(Fuzzy.close("marileva", "Marilleva"))
        assertTrue(Fuzzy.close("groste", "Grostè"))
        assertFalse(Fuzzy.close("bar", "Boch"))
    }

    @Test
    fun pisteNamedLikeAnotherRunsNumber() {
        // Real data: one run numbered "7" and another named "7" with no number used to crash labels().
        val a = Coordinate(46.0, 10.0); val b = Coordinate(46.01, 10.0); val c = Coordinate(46.0, 10.02); val d = Coordinate(46.01, 10.02)
        val ways = listOf(
            MapWay("w1", WayType.PISTE, PisteDifficulty.EASY, ref = "7", geometry = listOf(a, b)),
            MapWay("w2", WayType.PISTE, PisteDifficulty.EASY, name = "7", geometry = listOf(c, d)),
            MapWay("w3", WayType.PISTE, PisteDifficulty.EASY, name = " ", ref = "", geometry = listOf(a, d)),
        ).associateBy { it.id }
        val m = map.copy(ways = ways, edges = emptyList())
        val labels = PisteMapStyle.labels(m).filter { it.symbol != MapSymbol.AREA && it.symbol != MapSymbol.LIFT }
        assertEquals(1, labels.count { it.symbol == MapSymbol.PISTE_NUMBER && it.text == "7" })
        assertEquals(1, labels.count { it.symbol == MapSymbol.PISTE_NAME && it.text == "7" })
    }

    @Test
    fun pastDayNamesItsOwnRunsAndLiftsFromFurtherOut() {
        val labels = PisteMapStyle.labels(map)
        val red = map.ways.values.first { it.type == WayType.PISTE && it.ref == "53" }
        val lift = map.ways.values.first { it.isLift && it.ref == "32" }
        val day = PisteMapStyle.dayLabels(labels, listOf(red, lift))
        // Zoomed out to the whole day: the live map has no run numbers or lift names yet, the day's map has its own.
        assertTrue(PisteMapStyle.visible(labels, 12.0).none { it.symbol == MapSymbol.PISTE_NUMBER || it.symbol == MapSymbol.LIFT })
        assertTrue(PisteMapStyle.visible(labels, 13.25).none { it.symbol == MapSymbol.PISTE_NUMBER })
        assertNotNull(PisteMapStyle.visible(day, 13.25).singleOrNull { it.symbol == MapSymbol.PISTE_NUMBER && it.text == "53" })
        assertTrue(day.single { it.symbol == MapSymbol.PISTE_NUMBER && it.text == "53" }.minZoom <= 11.5)
        assertTrue(day.single { it.symbol == MapSymbol.LIFT && it.text == "32 Fortini" }.minZoom <= 11.0)
        // Runs and lifts not skied that day keep their usual zoom.
        val other = labels.filter { it.symbol == MapSymbol.PISTE_NUMBER && it.text != "53" }
        assertTrue(other.all { o -> day.single { it.id == o.id }.minZoom == o.minZoom })
    }

    @Test
    fun pisteMapLabels() {
        val labels = PisteMapStyle.labels(map)
        assertNotNull(labels.singleOrNull { it.symbol == MapSymbol.AREA && it.text == "PRADALAGO" })
        assertTrue(labels.none { it.symbol == MapSymbol.AREA && it.text == "FORTINI" }, "lift names aren't areas")
        val red = labels.single { it.symbol == MapSymbol.PISTE_NUMBER && it.text == "53" }
        assertEquals(PisteDifficulty.INTERMEDIATE, red.difficulty)
        assertNotNull(labels.singleOrNull { it.symbol == MapSymbol.LIFT && it.text == "32 Fortini" })
        assertEquals(ToiletLevel.SLOPE_LEVEL, labels.single { it.text == "Rifugio Lupului" }.toilets)
        assertNull(labels.single { it.text == "Bar Ursul" }.toilets)
        // Zoomed out: areas only (and station blocks); zoomed in: run numbers too.
        assertTrue(PisteMapStyle.visible(labels, 12.0).all { it.symbol == MapSymbol.AREA })
        assertTrue(PisteMapStyle.visible(labels, 16.0).any { it.symbol == MapSymbol.PISTE_NUMBER })
        // The base-map filter keeps alpha and washes towards white.
        val m = PisteMapStyle.baseColorMatrix()
        assertEquals(20, m.size)
        assertEquals(1f, m[18])
        assertTrue(m[4] > 0f)
    }
}
