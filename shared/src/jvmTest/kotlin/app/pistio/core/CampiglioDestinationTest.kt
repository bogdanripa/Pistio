package app.pistio.core

import app.pistio.core.guidance.ManeuverBuilder
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.map.LiftType
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import app.pistio.core.voice.VoiceCommands
import app.pistio.core.voice.VoiceIntent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * "Guide me to the top of the Spinale gondola", said at Campiglio on 18 Dec 2026, on the real map
 * (resources/campiglio-osm.json, © OpenStreetMap contributors, ODbL). The app got the destination right (node 62,
 * gondola 37's top station) but the route got there by skiing 290 m of red 73 from the Boch chair and then a
 * 230 m "skate" back up to the station, which guidance never said: the last instruction was "continue onto red 73",
 * and red 73 goes down to the village.
 */
class CampiglioDestinationTest {
    private val json = CampiglioDestinationTest::class.java.getResource("/campiglio-osm.json")!!.readText()
    private val map = OsmImporter.build("madonna-di-campiglio", "Campiglio", json)
    /** The same mountain without the pilot group's seeded names ("Spinale" → lift 37). */
    private val unseeded = OsmImporter.build("campiglio-unseeded", "Campiglio", json)
    private val cond = RoutingConditions(1_700_000_000.0)

    private fun gondola37(m: ResortMap) = m.ways.values.single { it.isLift && it.ref == "37" }
    private fun topNode(m: ResortMap, ref: String) = m.nearestNode(m.ways.values.single { it.isLift && it.ref == ref }.geometry.last())!!

    private fun assertTopOfGondola37(text: String, m: ResortMap, speech: Speech = Speech.EN) {
        val c = VoiceCommands.parse(text, m, speech)
        assertEquals(VoiceIntent.NAVIGATE, c.intent, text)
        assertEquals(gondola37(m).id, c.way?.id, "$text → ${c.way?.displayName}: ${c.reply}")
        assertFalse(c.askEnd, text)
        val dest = assertNotNull(c.destination, text)
        assertEquals(topNode(m, "37"), m.nearestNode(dest), "$text → ${c.reply}")
        assertTrue(dest.distanceTo(gondola37(m).geometry.last()) < 1.0, text)
    }

    @Test
    fun theTopOfTheSpinaleGondolaIsGondola37sTopStation() {
        val g = gondola37(map)
        assertEquals("Spinale Express", g.name)
        assertEquals(LiftType.GONDOLA, g.liftType)
        // Node 62: the last node of gondola 37 and its "Spinale express" station.
        assertEquals(62, topNode(map, "37"))
        assertTrue(map.pointsOfInterest.any { it.kind.name == "LIFT_STATION" && it.name == "Spinale express" && it.nodeId == 62 })
    }

    @Test
    fun englishPhrasingsGoToTheTopOfGondola37() {
        for (m in listOf(map, unseeded)) for (t in listOf(
            "guide me to the top of the Spinale gondola",
            "take me to the top of Gondola 37 Spinale Express",
            "Spinale gondola top",
            "take me to Spinale",
            // As the iPhone heard it on the day.
            "Let's go to Spinale on top of",
            "let's go to the top of the spinale gondola",
            "navigate to the spinale cable car, top",
        )) assertTopOfGondola37(t, m)
        // On its own, a seeded name is a destination too.
        assertTopOfGondola37("Spinale", map)
    }

    @Test
    fun romanianPhrasingsGoToTheTopOfGondola37() {
        for (m in listOf(map, unseeded)) for (t in listOf(
            "sus la telegondola Spinale",
            "du-mă sus la telegondola Spinale",
            "du-mă sus la telecabina Spinale",
            "du-mă în vârful telegondolei Spinale",
            "du-mă la Spinale",
            "telegondola Spinale sus",
        )) assertTopOfGondola37(t, m, Speech.RO)
    }

    @Test
    fun theSpokenLiftKindPicksBetweenLiftsThatShareAName() {
        // Chairlift 38 "Spinale II" also ends at the summit, 28 m from the gondola.
        for (m in listOf(map, unseeded)) {
            for ((t, sp) in listOf("top of the Spinale chair" to Speech.EN, "take me to the top of the spinale chairlift" to Speech.EN,
                    "du-mă sus la telescaunul Spinale" to Speech.RO)) {
                val c = VoiceCommands.parse(t, m, sp)
                val way = assertNotNull(c.way, t)
                assertEquals(LiftType.CHAIR_LIFT, way.liftType, "$t → ${way.displayName}")
                assertEquals("38", way.ref, t)
                assertEquals(topNode(m, "38"), m.nearestNode(c.destination!!), t)
            }
        }
    }

    @Test
    fun theBottomStillMeansTheBottom() {
        for (m in listOf(map, unseeded)) {
            val c = VoiceCommands.parse("take me to the bottom of the Spinale gondola", m)
            assertEquals(gondola37(m).id, c.way?.id)
            assertEquals(m.nearestNode(gondola37(m).geometry.first()), m.nearestNode(c.destination!!), c.reply)
        }
    }

    @Test
    fun theRouteEndsAtTheStationAndSaysHowToGetThere() {
        val router = Router(map)
        val boch = map.ways.getValue("osm-way-47405272")
        // 11:26:50Z: on the Boch chair, to the top of gondola 37.
        val r = assertNotNull(router.routeFromLift(boch, boch.geometry[1], 62, SkierProfile.INTERMEDIATE, cond))
        assertEquals(62, r.steps.last().endNode, r.summary)
        assertTrue(r.geometry.last().distanceTo(map.nodes[62]) < 1.0)
        // No skating up to a top station, and no 230 m climb either: since walking uphill costs what it should
        // (UphillWalkTest), the way up is a lift that ends next to the station, then a short level walk.
        val tail = r.steps.takeLastWhile { it.type == WayType.CONNECTOR }
        for (s in tail) assertTrue(map.ways.getValue(s.wayId).walkOnly || s.distance < 50, "${s.wayId} ${s.distance}")
        assertTrue(tail.sumOf { it.distance } < 60, r.summary)
        // And it's said: the last instruction isn't "continue onto red 73".
        for (sp in listOf(Speech.EN, Speech.RO)) {
            val last = ManeuverBuilder.build(r, map, sp).last()
            if (tail.sumOf { it.distance } >= 40) {
                assertTrue(last.text.contains(if (sp.lang == Lang.RO) "stația de sus: telegondola 37 Spinale Express" else "top station of the Spinale Express gondola"), last.text)
            } else {
                assertFalse(last.text.contains("73"), last.text)
            }
        }
    }

    @Test
    fun fromTheNubeDOroQueueTheChairToTheSummitIsTheWay() {
        // Where Bogdan stood in a queue (46.236, 10.848): chairlift 40 Nube d'Oro starts 100 m away and ends 39 m
        // from gondola 37's top station; the gondola's own bottom is 1.7 km away. Not a different "Spinale".
        val r = assertNotNull(Router(map).route(Coordinate(46.236, 10.848), 62, SkierProfile.INTERMEDIATE, cond))
        val lifts = r.steps.filter { it.type == WayType.LIFT }.map { map.ways.getValue(it.wayId).ref }
        assertEquals(listOf("40"), lifts, r.summary)
        assertEquals(62, r.steps.last().endNode)
        assertTrue(r.steps.last().distance < 50, r.summary)
    }

    @Test
    fun noSlopeSkatesUpToATwoWayLiftsTopStation() {
        // Gondola 37 runs both ways (oneway=no), so its top is boarded too. A slope passing below it is a walk up,
        // never a skate in.
        val top = topNode(map, "37")
        val into = map.edges.filter { it.to == top && map.ways.getValue(it.wayId).type == WayType.CONNECTOR }
        assertTrue(into.isNotEmpty())
        for (e in into) {
            val w = map.ways.getValue(e.wayId)
            assertTrue(w.walkOnly || e.length < 50, "${w.id} from ${e.from}: ${e.length.toInt()} m, skated")
        }
    }
}
