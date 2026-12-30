package app.pistio.core

import app.pistio.core.community.*
import app.pistio.core.i18n.Speech
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.MapSymbol
import app.pistio.core.map.PisteMapStyle
import app.pistio.core.map.PointOfInterest.Kind
import app.pistio.core.map.Provenance
import app.pistio.core.map.ResortMap
import app.pistio.core.map.ToiletLevel
import app.pistio.core.routing.Nearby
import app.pistio.core.routing.Need
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlin.test.*

class MapPlacesTest {
    private val base = SampleResort.map().copy(pointsOfInterest = emptyList())
    private val now = 10_000.0
    private val sp = Speech.EN
    private val book = ContributionBook()
    private val door = Coordinate(SampleResort.bottom.latitude, SampleResort.bottom.longitude + 0.0004) // about 30 m from the lift

    private fun map(): ResortMap = base.applying(book.forResort(base.id), now)
    private fun add(m: MissingPlace, at: Coordinate = door) = MapPlaces.missing(m, at, base.id, "me", now).also { book.submit(it, now) }
    private fun fix(time: Double, speed: Double? = 0.0, accuracy: Double = 8.0, at: Coordinate = door) = TrackPoint(time, at, null, accuracy, speed)
    private fun spot(vararg f: TrackPoint, gaveUp: Boolean = false) = MapPlaces.spot(base, f.toList(), now, now + 5, gaveUp)
    private fun nearest(need: Need) = Nearby.find(Router(map()), SampleResort.top, need, SkierProfile.INTERMEDIATE, RoutingConditions(now)).best?.poi

    @Test fun onlyWhereTheyStand() {
        assertEquals(PlaceSpot(SpotState.READY, door), spot(fix(now - 20)))
        assertEquals(SpotState.LOOKING, spot().state)
        assertEquals(SpotState.LOOKING, spot(fix(now - 300)).state, "where they were five minutes ago")
        assertEquals(SpotState.MOVING, spot(fix(now - 10), fix(now, speed = 6.0)).state)
        assertEquals(SpotState.LOOKING, spot(fix(now, accuracy = 65.0)).state)
        assertEquals(SpotState.UNSURE, spot(fix(now, accuracy = 65.0), gaveUp = true).state)
        assertEquals(SpotState.READY, spot(fix(now - 5), fix(now, accuracy = 65.0)).state, "a rough one after a sharp one")
        val far = Coordinate(door.latitude + 0.2, door.longitude)
        assertEquals(SpotState.AWAY, spot(fix(now, at = far)).state)
        assertEquals(SpotState.LOOKING, spot(fix(now - 5), fix(now, accuracy = 65.0, at = Coordinate(door.latitude + 0.01, door.longitude))).state, "the sharp one was somewhere else")
    }

    @Test fun toiletsAreOnMyMapAtOnceAndCanBeTakenBack() {
        assertNull(nearest(Need.TOILETS))
        val c = add(MissingPlace(Kind.TOILETS, toilets = ToiletAnswer.SLOPE_LEVEL))
        val p = nearest(Need.TOILETS)!!
        assertEquals(door, p.coordinate)
        assertEquals(ToiletLevel.SLOPE_LEVEL, p.toiletLevel)
        assertNull(nearest(Need.FOOD))
        assertEquals(c, MapPlaces.added(p, book.all))
        assertEquals(listOf(c), MapPlaces.justAdded(book.all, base.id, now + 60))
        assertTrue(MapPlaces.justAdded(book.all, base.id, now + 3600).isEmpty())
        assertTrue(book.pending(base.id).isEmpty(), "nothing for others to confirm on this phone")
        book.remove(c.id)
        assertNull(nearest(Need.TOILETS))
    }

    @Test fun aRestaurantSaysWhatItsToiletsAreLike() {
        add(MissingPlace(Kind.RESTAURANT, " La Bufnița ", ToiletAnswer.NO_TOILETS))
        val p = nearest(Need.FOOD)!!
        assertEquals("La Bufnița", p.name)
        assertEquals(false, p.toilets)
        assertNull(nearest(Need.TOILETS))
    }

    @Test fun oneTheMapHasIsNotAddedTwice() {
        fun at(metres: Double) = Coordinate(door.latitude + metres / 111_320, door.longitude)
        add(MissingPlace(Kind.RESTAURANT, "La Bufnița", ToiletAnswer.STAIRS))
        val m = map()
        assertNotNull(MapPlaces.known(m, MissingPlace(Kind.RESTAURANT), at(30.0)))
        assertNotNull(MapPlaces.known(m, MissingPlace(Kind.BAR, "la bufnita"), at(80.0)))
        assertNull(MapPlaces.known(m, MissingPlace(Kind.BAR, "Panoramic"), at(30.0)), "the one next door")
        assertNull(MapPlaces.known(m, MissingPlace(Kind.RESTAURANT), at(60.0)))
        assertNotNull(MapPlaces.known(m, MissingPlace(Kind.TOILETS), at(50.0)), "the hut's own")
        assertNull(MapPlaces.known(m, MissingPlace(Kind.TOILETS), at(90.0)))
        // Published for everyone meanwhile, a few metres off: one pin, theirs.
        val published = base.copy(pointsOfInterest = listOf(m.pointsOfInterest.single().copy(id = "osm-node-900000000000001", coordinate = at(15.0))))
        assertEquals(listOf("osm-node-900000000000001"), published.applying(book.forResort(base.id), now).pointsOfInterest.map { it.id })
    }

    @Test fun theTeamGetsItAndHearsWhenItsTakenBack() {
        val c = add(MissingPlace(Kind.BAR, "Panoramic"))
        val r = ProblemReport.correction(c, "test", base)!!
        val body = ProblemOutbox.body(r)
        assertTrue("\"place\":{\"kind\":\"BAR\",\"name\":\"Panoramic\"}" in body, body)
        assertTrue("\"lat\":${door.latitude}" in body, body)
        assertEquals("Missing on the map: bar Panoramic", r.text)
        assertEquals(r, PistioJson.decodeProblems(PistioJson.encodeProblems(listOf(r))).single())
        val back = ProblemOutbox.body(ProblemReport.takenBack(c, "test", now))
        assertTrue("\"takenBack\":true" in back && "\"place\"" !in back && c.id in back, back)
        assertEquals("Panoramic", MapPlaces.title(MapPlaces.place(c)!!, sp))
        assertEquals("Toilets", MapPlaces.title(MissingPlace(Kind.TOILETS), sp))
    }

    /** As server/foundplaces.js puts them into a resort's map. */
    @Test fun whatSkiersAddedIsReadFromEveryonesMap() {
        val end = SampleResort.JSON.lastIndexOf(']')
        fun read(vararg nodes: String) = OsmImporter.build("s", "S", SampleResort.JSON.substring(0, end) + nodes.joinToString("") { ",$it" } + SampleResort.JSON.substring(end), OsmImporter.Options()).pointsOfInterest
            .filter { "90000000000000" in it.id }
        fun near(id: Int, metres: Int, tags: String) =
            """{"type":"node","id":90000000000000$id,"lat":${SampleResort.bottom.latitude - metres / 111_320.0},"lon":${SampleResort.bottom.longitude},"tags":{$tags}}"""
        val wc = read(near(1, 250, """"amenity":"toilets","pistio":"slope_level"""")).single()
        assertEquals(Kind.TOILETS, wc.kind)
        assertEquals(ToiletLevel.SLOPE_LEVEL, wc.toiletLevel)
        assertEquals(Provenance.COMMUNITY, wc.toiletSource)
        assertTrue(read(near(1, 250, """"amenity":"toilets"""")).isEmpty(), "one from OpenStreetMap that far is in the village")
        assertTrue(read(near(1, 900, """"amenity":"toilets","pistio":"yes"""")).isEmpty())
        val down = read(near(2, 20, """"amenity":"restaurant","name":"La Bufnița","toilets":"yes","toilets:level":"1","pistio":"yes"""")).single()
        assertEquals("La Bufnița", down.name)
        assertEquals(true, down.toilets)
        assertEquals(ToiletLevel.STAIRS, down.toiletLevel)
        assertEquals(false, read(near(3, 20, """"amenity":"bar","toilets":"no","pistio":"yes"""")).single().toilets)
    }

    /** As server/extraplaces.js puts it into a resort's map. */
    @Test fun aSkiRentalIsOnTheMapButIsNeitherFoodNorAMeetingPoint() {
        val end = SampleResort.JSON.lastIndexOf(']')
        val m = OsmImporter.build("s", "S", SampleResort.JSON.substring(0, end) +
            """,{"type":"node","id":9000000000000001,"lat":${SampleResort.bottom.latitude},"lon":${SampleResort.bottom.longitude},"tags":{"amenity":"ski_rental","name":"Casa Belcin"}}""" +
            SampleResort.JSON.substring(end), OsmImporter.Options())
        val p = m.pointsOfInterest.single { it.name == "Casa Belcin" }
        assertEquals(Kind.RENTAL, p.kind)
        assertTrue(!p.servesDrinks && !p.hasToilets)
        assertEquals(MapSymbol.RENTAL, PisteMapStyle.labels(m).single { it.poiId == p.id }.symbol)
        assertEquals("ski rental", sp.poiName(p.copy(name = null), m))
    }
}
