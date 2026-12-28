package app.pistio.core

import app.pistio.core.map.AreaFinder
import app.pistio.core.map.AreaFinderPhone
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.SkiAreaCatalog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AreaFinderTest {
    private fun area(id: String, lat: Double, lon: Double = 25.5) =
        ResortInfo(id, id.uppercase(), BoundingBox(lat - 0.03, lon - 0.03, lat + 0.03, lon + 0.03))

    private val home = area("home", 45.35)
    /** 11 km north of [home]: close enough that a fix at home doesn't count as far from it. */
    private val next = area("next", 45.45)
    private val far = area("far", 46.5)
    private val town = Coordinate(44.0, 26.0)

    private inner class Phone : AreaFinderPhone {
        override var now = 1_800_000_000.0
        override var openArea: ResortInfo? = null
        override var recordingDay = false
        override var downloaded = listOf(home, next, far)
        override var catalog = SkiAreaCatalog.EMPTY
        var loading: ResortInfo? = null
        override val isLoading get() = loading != null
        var failed: String? = null
        val loads = mutableListOf<String>()
        val questions = ArrayDeque<(String?) -> Unit>()
        val tileAsks = mutableListOf<Pair<String, (String?) -> Unit>>()
        val logs = mutableListOf<String>()
        override fun justFailed(info: ResortInfo) = failed == info.id
        override fun load(info: ResortInfo, byItself: Boolean) { loads += info.id; loading = info }
        override fun close() { openArea = null; loading = null }
        override fun cancelLoading() { loading = null }
        override fun ask(query: String, answer: (String?) -> Unit) { questions += answer }
        override fun tile(tile: String, answer: (String?) -> Unit) { tileAsks += tile to answer }
        override fun log(category: String, event: String, data: Map<String, Any?>, level: String) { logs += "$category $event ${data["reason"] ?: data["from"] ?: ""}".trim() }
        override fun changed() {}
    }

    private val phone = Phone()
    private val finder = AreaFinder(phone)

    /** The map being loaded arrives. */
    private fun arrives() {
        val info = assertNotNull(phone.loading)
        phone.loading = null
        phone.openArea = info
        finder.opened(info)
    }

    private fun atHome() { finder.onLocation(home.box.center); arrives() }
    private fun view(a: ResortInfo, size: Double = 0.05) = view(a.box.center, size)
    private fun view(c: Coordinate, size: Double = 0.05) = BoundingBox(c.latitude - size, c.longitude - size, c.latitude + size, c.longitude + size)

    @Test fun arrivingOpensTheAreaWithAWelcome() {
        atHome()
        assertEquals(listOf("home"), phone.loads)
        assertEquals("HOME", finder.state.welcome)
        assertTrue("area arrived" in phone.logs)
        assertFalse(finder.state.away)
        finder.onLocation(home.box.center)
        assertEquals(1, phone.loads.size, "already open")
    }

    @Test fun drivingHomeClosesTheMapAndNamesTheNearestArea() {
        atHome()
        finder.onLocation(town)
        assertNull(phone.openArea)
        assertTrue(finder.state.away); assertNull(finder.state.welcome)
        phone.questions.removeFirst()("""{"elements":[]}""") // no skiing here
        assertTrue(finder.state.away)
        assertEquals("HOME", finder.state.nearest?.name)
    }

    @Test fun aRecordingDayKeepsItsMap() {
        atHome()
        phone.recordingDay = true
        finder.onLocation(town)
        assertEquals(home, phone.openArea)
    }

    @Test fun lookupsAreRareAndSoonerAfterNoAnswer() {
        finder.onLocation(town)
        assertEquals(1, phone.questions.size)
        phone.questions.removeFirst()(null)
        phone.questions.clear() // the nearest area's question
        phone.now += 60; finder.onLocation(town)
        assertEquals(0, phone.questions.size)
        phone.now += 70; finder.onLocation(town)
        assertEquals(1, phone.questions.size, "after 2 minutes without an answer")
        phone.questions.removeFirst()("""{"elements":[]}""")
        phone.questions.clear()
        phone.now += 29 * 60; finder.onLocation(town)
        assertEquals(0, phone.questions.size)
        phone.now += 2 * 60; finder.onLocation(town)
        assertEquals(1, phone.questions.size)
    }

    /** The camera got there while the map was still loading, and didn't move again when it came. */
    @Test fun panningAwayEndsExploringAlsoWhenTheCameraWasThereFirst() {
        finder.onLocation(town)
        finder.explore(far, "page")
        phone.questions.removeFirst()("""{"elements":[]}""")
        finder.cameraSettled(view(far), byHand = false)
        arrives()
        assertTrue(finder.state.browsing)
        finder.cameraSettled(view(Coordinate(45.9, 26.5), 0.5), byHand = false)
        assertFalse(finder.state.browsing)
        assertNull(phone.openArea)
    }

    /** Moved on by hand before the camera had rested over the area: exploring never ended. */
    @Test fun panningAwayByHandRightAfterItOpensEndsExploring() {
        atHome()
        finder.explore(far, "page"); arrives()
        finder.cameraSettled(view(Coordinate(47.5, 25.5), 0.5), byHand = true)
        assertFalse(finder.state.browsing)
        assertEquals(home, phone.loading)
    }

    /** A busy map server can take minutes to say where I am: moving the map away didn't wait to be seen again. */
    @Test fun panningAwayEndsExploringWhileALookupIsUnderWay() {
        finder.onLocation(town)
        finder.explore(far, "page"); arrives()
        finder.cameraSettled(view(far), byHand = false)
        finder.cameraSettled(view(Coordinate(45.9, 26.5), 0.5), byHand = true)
        assertFalse(finder.state.browsing); assertTrue(finder.state.away)
        assertNull(phone.openArea)
        assertEquals(1, phone.questions.size)
        phone.questions.removeFirst()("""{"elements":[]}""")
        assertTrue(finder.state.away)
        assertEquals(1, phone.questions.size, "the nearest area, not where I am again")
    }

    /** A lookup answered while I was in Explore took me out of it. */
    @Test fun aLateLookupDoesNotEndExploring() {
        finder.onLocation(town)
        finder.explore(far, "page")
        phone.questions.removeFirst()("""{"elements":[]}""")
        assertTrue(finder.state.browsing); assertEquals(far, phone.loading)
        arrives()
        assertEquals(far, phone.openArea); assertTrue(finder.state.browsing); assertNull(finder.state.welcome)
    }

    @Test fun aFixWhereIAmDoesNotEndExploringButTheLocationButtonDoes() {
        atHome()
        finder.explore(far, "page")
        finder.onLocation(home.box.center) // still on the map while the other one loads
        assertTrue(finder.state.browsing)
        arrives()
        finder.onLocation(home.box.center)
        assertTrue(finder.state.browsing); assertEquals(far, phone.openArea)
        finder.endExplore("back")
        assertFalse(finder.state.browsing)
        assertEquals(home, phone.loading)
        arrives()
        assertFalse(finder.state.away)
    }

    @Test fun goingHomeWhileTheExploredMapLoadsDropsIt() {
        atHome()
        finder.explore(far, "page")
        finder.endExplore("back")
        assertFalse(phone.isLoading)
        assertEquals(home, phone.openArea)
        assertFalse(finder.state.away)
    }

    /** Android: home from an area close to mine dropped the load of my own map. */
    @Test fun homeFromANeighbouringAreaOpensMine() {
        atHome()
        finder.explore(next, "page"); arrives()
        finder.endExplore("back")
        assertEquals(home, phone.loading)
    }

    @Test fun arrivingAtTheExploredAreaEndsTheVisit() {
        finder.explore(far, "page"); arrives()
        finder.onLocation(far.box.center)
        assertFalse(finder.state.browsing); assertFalse(finder.state.away)
        assertTrue("explore exit arrived" in phone.logs)
    }

    @Test fun theLatestFixIsLookedAtOnceTheAreaIsOpen() {
        finder.onLocation(home.box.center)
        finder.onLocation(town)
        arrives()
        assertNull(phone.openArea, "I had already left")
        assertTrue(finder.state.away)
    }

    @Test fun anAreaThatJustFailedIsNotOpenedForEveryFix() {
        phone.failed = "home"
        finder.onLocation(home.box.center)
        assertEquals(emptyList(), phone.loads)
    }

    @Test fun aPickByHandHoldsForTwoHours() {
        finder.pickedByHand()
        finder.onLocation(home.box.center)
        assertEquals(emptyList(), phone.loads)
        phone.now += 2 * 3600 + 1
        finder.onLocation(home.box.center)
        assertEquals(listOf("home"), phone.loads)
    }

    @Test fun zoomingInOverAnotherAreaExploresItAndMovingAwayEndsThat() {
        atHome()
        finder.cameraSettled(view(far), byHand = false)
        assertEquals(far, phone.loading); assertTrue(finder.state.browsing)
        assertFalse(finder.exploringOnPurpose("far"))
        arrives()
        finder.cameraSettled(view(Coordinate(47.5, 25.5)), byHand = false)
        assertFalse(finder.state.browsing)
        assertEquals(home, phone.loading, "my own area again")
        assertTrue(finder.takeHoldCamera()); assertFalse(finder.takeHoldCamera())
    }

    @Test fun theCameraOnItsWayIsNotAChoice() {
        atHome()
        finder.explore(far, "page")
        finder.cameraSettled(view(home), byHand = false) // before it flies there
        assertEquals(far, phone.loading)
        arrives()
        finder.cameraSettled(view(next), byHand = false) // passing over
        assertEquals(far, phone.openArea); assertFalse(phone.isLoading); assertTrue(finder.state.browsing)
        finder.cameraSettled(view(far), byHand = false)
        assertTrue(finder.exploringOnPurpose("far"))
        finder.cameraSettled(view(Coordinate(47.5, 25.5)), byHand = false)
        assertFalse(finder.state.browsing)
    }

    @Test fun theAreaJustLeftDoesNotOpenUnderTheCamera() {
        finder.onLocation(town)
        phone.questions.removeFirst()("""{"elements":[]}""")
        finder.explore(far, "page"); arrives()
        finder.endExplore("back")
        assertNull(phone.openArea)
        finder.cameraSettled(view(far), byHand = false)
        assertFalse(phone.isLoading, "still flying to me")
        finder.cameraSettled(view(town), byHand = false)
        finder.cameraSettled(view(far), byHand = false)
        assertEquals(far, phone.loading, "zoomed in on it again")
    }

    @Test fun namesComeTileByTile() {
        val v = BoundingBox(44.2, 24.2, 46.8, 25.9)
        finder.cameraSettled(v, byHand = false)
        assertTrue(finder.state.names.isNotEmpty())
        assertEquals(1, phone.tileAsks.size, "one at a time")
        phone.tileAsks[0].second("""{"elements":[]}""")
        assertEquals(2, phone.tileAsks.size)
        finder.cameraSettled(BoundingBox(40.0, 20.0, 50.0, 30.0), byHand = false)
        assertEquals(emptyList(), finder.state.names)
    }

    @Test fun whereIAmOnlyCountsInTheOpenArea() {
        val c = home.box.center
        assertNull(finder.hereInArea(c, phone.now))
        atHome()
        assertEquals(c, finder.hereInArea(null, 0.0))
        phone.now += 3 * 3600
        assertNull(finder.hereInArea(null, 0.0), "too old")
        assertEquals(c, finder.hereInArea(c, phone.now))
        finder.explore(far, "page")
        assertNull(finder.hereInArea(c, phone.now))
        assertEquals(0, finder.kmTo(home, c))
        assertEquals("home", finder.areaAt(c)?.id)
    }

    /** Seen at Poiana Brașov on 2026-12-28: moving the map just past the preset's edge opened OpenStreetMap's copy of the same resort. */
    @Test fun movingTheMapPastTheEdgeOfMyResortKeepsIt() {
        val poiana = ResortInfo.presets.first { it.id == "poiana-brasov" }
        phone.downloaded = listOf(poiana)
        phone.catalog = SkiAreaCatalog.parse("id\tname\tcountry\tminLat\tminLon\tmaxLat\tmaxLon\ne057dafbfd\tPoiana Brașov\tRO\t45.5648\t25.5421\t45.5918\t25.5667")
        finder.onLocation(poiana.box.center); arrives()
        phone.recordingDay = true
        val past = Coordinate(45.5630, 25.5544)
        assertFalse(poiana.box.contains(past))
        finder.cameraSettled(view(past), byHand = false)
        phone.tileAsks[0].second("""{"elements":[{"type":"relation","id":1,"bounds":{"minlat":45.5648,"minlon":25.5421,"maxlat":45.5918,"maxlon":25.5667},"tags":{"name":"Poiana Brașov"}}]}""")
        finder.cameraSettled(view(past), byHand = false)
        assertEquals(listOf("poiana-brasov"), phone.loads)
        assertEquals("poiana-brasov", phone.openArea?.id)
        assertFalse(finder.state.browsing)
    }
}
