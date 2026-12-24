package app.pistio.core

import app.pistio.core.community.Contribution
import app.pistio.core.community.ContributionKind
import app.pistio.core.community.ContributionStatus
import app.pistio.core.community.applying
import app.pistio.core.guidance.Announcement
import app.pistio.core.guidance.ManeuverBuilder
import app.pistio.core.guidance.Turn
import app.pistio.core.guidance.VoiceGuide
import app.pistio.core.map.OsmImporter
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A slope heading south ends at P. Two lifts start next to it: "Fortini" ~95 m to the east (the
 * skier's left) and "Ursul", a 6-seat bubble chair, ~95 m to the west (their right).
 */
private const val TWO_LIFTS = """
{"elements":[
  {"type":"node","id":1,"lat":45.010,"lon":25.000},
  {"type":"node","id":2,"lat":45.000,"lon":25.000},
  {"type":"node","id":3,"lat":45.0002,"lon":25.0012},
  {"type":"node","id":4,"lat":45.012,"lon":25.003},
  {"type":"node","id":5,"lat":45.0002,"lon":24.9988},
  {"type":"node","id":6,"lat":45.012,"lon":24.997},
  {"type":"way","id":10,"nodes":[1,2],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"3"}},
  {"type":"way","id":11,"nodes":[3,4],"tags":{"aerialway":"chair_lift","name":"Fortini"}},
  {"type":"way","id":12,"nodes":[5,6],"tags":{"aerialway":"chair_lift","name":"Ursul","aerialway:bubble":"yes","aerialway:occupancy":"6"}}
]}
"""

class GuidanceTest {
    private val now = 1_700_000_000.0
    private val start = Coordinate(45.010, 25.000)

    private fun twoLifts() = OsmImporter.build("t", "T", TWO_LIFTS)

    private fun routeTo(map: app.pistio.core.map.ResortMap, liftName: String) =
        Router(map).route(start, map.nearestNode(map.catalog.first { it.name == liftName }.geometry.last())!!,
            SkierProfile.INTERMEDIATE, RoutingConditions(now))!!

    @Test
    fun liftOnTheLeftAndRight() {
        val map = twoLifts()
        val left = ManeuverBuilder.build(routeTo(map, "Fortini"), map).last()
        assertTrue(left.isLift)
        assertEquals(Turn.LEFT, left.turn)
        // Another lift starts close by, so it says which one it is not… unless it knows features.
        assertTrue(left.text.startsWith("Take the Fortini chairlift, on your left."), left.text)

        val right = ManeuverBuilder.build(routeTo(map, "Ursul"), map).last()
        assertEquals(Turn.RIGHT, right.turn)
        assertEquals("Take the Ursul chairlift, on your right. It's the 6-seater with a bubble.", right.text)
    }

    @Test
    fun communityLandmarkIsSpoken() {
        val base = twoLifts()
        val fortini = base.catalog.first { it.name == "Fortini" }
        val c = Contribution.create(ContributionKind.LANDMARK, "t", fortini.id, fortini.geometry.first(), "the blue bubble", "a", now)
            .copy(status = ContributionStatus.VERIFIED)
        val map = base.applying(listOf(c), now)
        val m = ManeuverBuilder.build(routeTo(map, "Fortini"), map).last()
        assertEquals("Take the Fortini chairlift, on your left. It's the one with the blue bubble.", m.text)
    }

    @Test
    fun forkAfterLiftTop() {
        val map = SampleResort.map()
        val router = Router(map)
        val route = router.route(SampleResort.bottom, map.nearestNode(SampleResort.ursulBottom)!!, SkierProfile.INTERMEDIATE, RoutingConditions(now))!!
        val ms = ManeuverBuilder.build(route, map)
        assertEquals(2, ms.size, ms.map { it.text }.toString())
        assertTrue(ms[0].isLift)
        assertEquals("Take the Fortini chairlift, straight ahead.", ms[0].text)
        assertTrue(ms[1].atLiftTop)
        assertEquals("At the top, turn right onto blue 12.", ms[1].text)
    }

    @Test
    fun quietBetweenManeuversThenPrepareActArrive() {
        val map = twoLifts()
        val route = routeTo(map, "Fortini")
        val guide = VoiceGuide.create(route, map, "Fortini")
        val start = guide.start()
        assertEquals(Announcement.Kind.START, start.kind)
        assertTrue(start.text.startsWith("Route to Fortini. About"), start.text)

        // Ski down the slope (south) at 10 m/s, one fix per 20 m.
        val said = mutableListOf<Announcement>()
        var lat = 45.010
        while (lat > 45.0) {
            guide.update(Coordinate(lat, 25.000), 10.0)?.let { said += it }
            lat -= 0.00018
        }
        // Then along the connector and up the lift.
        guide.update(Coordinate(45.0001, 25.0006), 3.0)?.let { said += it }
        var top = 45.0002
        while (top < 45.0121) {
            guide.update(Coordinate(top, 25.0012 + (top - 45.0002) / 0.0118 * 0.0018), 4.0)?.let { said += it }
            top += 0.0005
        }
        val kinds = said.map { it.kind }
        assertEquals(listOf(Announcement.Kind.PREPARE, Announcement.Kind.ACT, Announcement.Kind.ARRIVE), kinds, said.toString())
        assertTrue(said[0].text.startsWith("In 200 metres, take the Fortini chairlift, on your left") ||
            said[0].text.startsWith("In 150 metres, take the Fortini chairlift, on your left"), said[0].text)
        assertEquals(Turn.LEFT, said[1].turn)
        assertEquals("You've arrived at Fortini.", said[2].text)
    }

    @Test
    fun distancesAreRounded() {
        assertEquals("200 metres", VoiceGuide.roundDistance(212.0))
        assertEquals("40 metres", VoiceGuide.roundDistance(37.0))
        assertEquals("1.2 kilometres", VoiceGuide.roundDistance(1180.0))
    }

    @Test
    fun repeatAndEta() {
        val map = twoLifts()
        val guide = VoiceGuide.create(routeTo(map, "Fortini"), map, "Fortini")
        guide.update(Coordinate(45.005, 25.000), 8.0)
        assertNotNull(guide.next)
        assertTrue(guide.repeat().text.contains("take the Fortini chairlift"), guide.repeat().text)
        assertTrue(guide.eta().text.endsWith("to Fortini."))
    }
}

/** Blue 65 for 220 m, then a fork: red 66 goes on to the right, blue 67 to the left. 65 itself starts at a fork off blue 64. */
private const val SHORT_SLOPE = """
{"elements":[
  {"type":"node","id":1,"lat":45.0300,"lon":25.0000},
  {"type":"node","id":2,"lat":45.0200,"lon":25.0000},
  {"type":"node","id":3,"lat":45.0182,"lon":25.0010},
  {"type":"node","id":4,"lat":45.0100,"lon":25.0000},
  {"type":"node","id":5,"lat":45.0100,"lon":25.0100},
  {"type":"node","id":6,"lat":45.0100,"lon":24.9900},
  {"type":"way","id":64,"nodes":[1,2,6],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"64"}},
  {"type":"way","id":65,"nodes":[2,3],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"65"}},
  {"type":"way","id":66,"nodes":[3,4],"tags":{"piste:type":"downhill","piste:difficulty":"intermediate","ref":"66"}},
  {"type":"way","id":67,"nodes":[3,5],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"67"}}
]}
"""

/** Bogdan, 2026-12-24: "when you take a slope for just a few meters, we also mention the next one: take 65 blue for 200 meters then 66 red". */
class ShortSlopeGuidanceTest {
    private val map = OsmImporter.build("s", "S", SHORT_SLOPE)
    private val route = Router(map).route(Coordinate(45.0300, 25.0), map.nearestNode(Coordinate(45.0100, 25.0))!!,
        SkierProfile.INTERMEDIATE, RoutingConditions(1_700_000_000.0))!!

    @Test
    fun aShortSlopeIsSaidWithTheNextOne() {
        assertEquals(listOf("Start down blue 64.", "Keep left onto blue 65 for 200 metres, then keep right onto red 66.", "Keep right onto red 66."),
            ManeuverBuilder.build(route, map).map { it.text })
        assertEquals("Ține stânga spre pârtia albastră 65, vreo 200 de metri, apoi ține dreapta spre pârtia roșie 66.",
            ManeuverBuilder.build(route, map, app.pistio.core.i18n.Speech.RO)[1].text)
    }

    /** What was just said isn't said again as a heads-up, only at the turn itself. */
    @Test
    fun theNextOneIsOnlySaidAgainWhereItIs() {
        val guide = VoiceGuide.create(route, map, "Bar")
        guide.start()
        val said = mutableListOf<Announcement>()
        fun ski(a: Coordinate, b: Coordinate, n: Int) = (0..n).forEach { k ->
            guide.update(Coordinate(a.latitude + (b.latitude - a.latitude) * k / n, a.longitude + (b.longitude - a.longitude) * k / n), 8.0)?.let { said += it }
        }
        ski(Coordinate(45.0300, 25.0), Coordinate(45.0200, 25.0), 80)
        ski(Coordinate(45.0200, 25.0), Coordinate(45.0182, 25.0010), 20)
        assertEquals(listOf(Announcement.Kind.PREPARE, Announcement.Kind.ACT, Announcement.Kind.ACT), said.map { it.kind }, said.toString())
        assertEquals("Keep right onto red 66.", said.last().text)
    }
}

/**
 * Three little areas, none with a name on its first piece of slope:
 * - a 330 m unnamed blue that runs into blue 7 "Panoramica";
 * - a 330 m unnamed red down to the "Vigo" chairlift;
 * - a lone unnamed blue.
 */
private const val UNNAMED = """
{"elements":[
  {"type":"node","id":1,"lat":45.030,"lon":25.000},
  {"type":"node","id":2,"lat":45.027,"lon":25.000},
  {"type":"node","id":3,"lat":45.018,"lon":25.000},
  {"type":"node","id":4,"lat":45.030,"lon":25.050},
  {"type":"node","id":5,"lat":45.027,"lon":25.050},
  {"type":"node","id":6,"lat":45.036,"lon":25.050},
  {"type":"node","id":7,"lat":45.030,"lon":25.100},
  {"type":"node","id":8,"lat":45.027,"lon":25.100},
  {"type":"way","id":20,"nodes":[1,2],"tags":{"piste:type":"downhill","piste:difficulty":"easy"}},
  {"type":"way","id":21,"nodes":[2,3],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"7","name":"Panoramica"}},
  {"type":"way","id":22,"nodes":[4,5],"tags":{"piste:type":"downhill","piste:difficulty":"intermediate"}},
  {"type":"way","id":23,"nodes":[5,6],"tags":{"aerialway":"chair_lift","name":"Vigo"}},
  {"type":"way","id":24,"nodes":[7,8],"tags":{"piste:type":"downhill","piste:difficulty":"easy"}}
]}
"""

class UnnamedSlopeGuidanceTest {
    private val map = OsmImporter.build("u", "U", UNNAMED)
    private val cond = RoutingConditions(1_700_000_000.0)

    private fun route(from: Coordinate, to: Coordinate) =
        assertNotNull(Router(map).route(from, map.nearestNode(to)!!, SkierProfile.INTERMEDIATE, cond))

    private fun first(from: Coordinate, to: Coordinate, sp: app.pistio.core.i18n.Speech = app.pistio.core.i18n.Speech.EN) =
        ManeuverBuilder.build(route(from, to), map, sp).first()

    @Test
    fun anUnnamedPieceGoesByTheRunItJoins() {
        val m = first(Coordinate(45.030, 25.000), Coordinate(45.018, 25.000))
        assertEquals("Start down blue 7, Panoramica.", m.text)
        assertEquals("Straight on · Blue 7 Panoramica", m.short)
        // The join itself is no new instruction: it's the same run.
        assertEquals(1, ManeuverBuilder.build(route(Coordinate(45.030, 25.000), Coordinate(45.018, 25.000)), map).size)
        assertEquals("Dă-i pe pârtia albastră 7, Panoramica.", first(Coordinate(45.030, 25.000), Coordinate(45.018, 25.000), app.pistio.core.i18n.Speech.RO).text)
    }

    @Test
    fun otherwiseItSaysWhereItLeads() {
        val m = first(Coordinate(45.030, 25.050), Coordinate(45.036, 25.050))
        assertEquals("Start down the red slope towards the Vigo chairlift.", m.text)
        assertEquals("Straight on · Red slope towards Chairlift Vigo", m.short)
        val ro = first(Coordinate(45.030, 25.050), Coordinate(45.036, 25.050), app.pistio.core.i18n.Speech.RO)
        assertEquals("Dă-i pe pârtia roșie spre telescaunul Vigo.", ro.text)
        assertEquals("Înainte · Pârtie roșie spre Telescaun Vigo", ro.short)
    }

    @Test
    fun elseJustItsColourAndNeverUnnamed() {
        val m = first(Coordinate(45.030, 25.100), Coordinate(45.027, 25.100))
        assertEquals("Start down the blue slope.", m.text)
        assertEquals("Straight on · Blue slope", m.short)
        assertTrue(map.ways.values.none { it.displayName.contains("Unnamed") }, map.ways.values.joinToString { it.displayName })
    }
}
