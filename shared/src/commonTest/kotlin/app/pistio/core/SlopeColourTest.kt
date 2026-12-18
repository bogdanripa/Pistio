package app.pistio.core

import app.pistio.core.activity.DayInsights
import app.pistio.core.guidance.ManeuverBuilder
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.WayType
import app.pistio.core.routing.Itinerary
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A slope is called by the colour that covers most of it, not by its first OSM way: Campiglio's red 73
 * "Spinale diretta" starts with a short way tagged easy, and the route banner said "Start down blue 73".
 */
class SlopeColourTest {
    /**
     *   1 top ── 73 (easy, ~110 m) ──► 2 ── 73 (intermediate, ~1.1 km) ──► 3 ── 73 (intermediate) ──► 4
     *   1 ── 72 (easy) ──► 4, and an unlabelled easy way 5 ──► 2 that keeps its own colour.
     */
    private val json = """
    {"elements":[
      {"type":"node","id":1,"lat":46.2230,"lon":10.8480},
      {"type":"node","id":2,"lat":46.2240,"lon":10.8480},
      {"type":"node","id":3,"lat":46.2340,"lon":10.8410},
      {"type":"node","id":4,"lat":46.2330,"lon":10.8320},
      {"type":"node","id":5,"lat":46.2245,"lon":10.8470},
      {"type":"way","id":1,"nodes":[1,2],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"73","name":"Spinale diretta"}},
      {"type":"way","id":2,"nodes":[2,3],"tags":{"piste:type":"downhill","piste:difficulty":"intermediate","ref":"73","name":"Spinale diretta"}},
      {"type":"way","id":3,"nodes":[3,4],"tags":{"piste:type":"downhill","piste:difficulty":"intermediate","ref":"73","name":"Spinale diretta"}},
      {"type":"way","id":4,"nodes":[1,4],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"72"}},
      {"type":"way","id":5,"nodes":[5,2],"tags":{"piste:type":"downhill","piste:difficulty":"easy"}}
    ]}
    """
    private val map = OsmImporter.build("t", "T", json)
    private val en = Speech(Lang.EN, null)
    private val ro = Speech(Lang.RO, null)

    @Test
    fun aSlopeIsNamedByTheColourCoveringMostOfIt() {
        val first = map.ways.values.first { it.ref == "73" && it.difficulty == PisteDifficulty.EASY }
        // The way itself stays easy (routing still sees it as tagged)...
        assertEquals(PisteDifficulty.EASY, first.difficulty)
        // ...but the slope is red, wherever it's named.
        assertEquals(PisteDifficulty.INTERMEDIATE, first.signedDifficulty)
        assertEquals("Red 73 Spinale diretta", first.displayName)
        assertEquals("red 73, Spinale diretta", en.officialName(first))
        assertEquals("Roșie 73 Spinale diretta", ro.shortName(first))
        assertEquals("pârtia roșie 73, Spinale diretta", ro.officialName(first))
        assertEquals("red slope", first.kindLabel)
        // All its pieces are one slope in a run's title.
        val keys = map.ways.values.filter { it.ref == "73" }.map { DayInsights.slopeKey(it) }.toSet()
        assertEquals(1, keys.size)
        // Search by colour finds it as red, not blue.
        assertTrue(map.search("red 73").any { it.id == first.id })
        assertTrue(map.search("blue 73").none { it.ref == "73" })
        // Other slopes keep their colour; an unlabelled way is its own.
        assertEquals(PisteDifficulty.EASY, map.ways.values.first { it.ref == "72" }.signedDifficulty)
        assertEquals(PisteDifficulty.EASY, map.ways.values.first { it.type == WayType.PISTE && !it.isNamed }.signedDifficulty)
    }

    @Test
    fun theRouteBannerSaysRed() {
        val r = assertNotNull(Router(map).route(Coordinate(46.2230, 10.8480), map.nearestNode(Coordinate(46.2340, 10.8410))!!,
            SkierProfile.INTERMEDIATE, RoutingConditions(1_700_000_000.0)))
        val first = ManeuverBuilder.build(r, map, en).first()
        assertTrue(first.text.startsWith("Start down red 73, Spinale diretta"), first.text)
        assertTrue(Itinerary.legs(r, map.ways).first().title.contains("red"), Itinerary.legs(r, map.ways).first().title)
        assertTrue(Itinerary.legs(r, map.ways).none { it.title.contains("blue") }, Itinerary.legs(r, map.ways).joinToString { it.title })
    }

    @Test
    fun theColourSurvivesACachedMapAndACommunityFix() {
        val cached = PistioJson.decodeMap(PistioJson.encodeMap(map.copy(ways = map.ways.mapValues { it.value.copy(slopeDifficulty = null) })))
        assertEquals(PisteDifficulty.INTERMEDIATE, cached.ways.getValue(map.ways.values.first { it.ref == "73" }.id).signedDifficulty)
    }
}
