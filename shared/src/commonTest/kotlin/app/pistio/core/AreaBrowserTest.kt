package app.pistio.core

import app.pistio.core.map.AreaBrowser
import app.pistio.core.map.ResortInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AreaBrowserTest {
    private fun el(name: String, minLat: Double, minLon: Double, maxLat: Double, maxLon: Double) =
        """{"type":"way","id":1,"bounds":{"minlat":$minLat,"minlon":$minLon,"maxlat":$maxLat,"maxlon":$maxLon},"tags":{"landuse":"winter_sports","name":"$name"}}"""

    private val tonale = listOf(
        el("Passo del Tonale", 46.250, 10.560, 46.275, 10.620),
        el("Passo del Tonale", 46.240, 10.600, 46.262, 10.640), // a second sector polygon
        el("Slittovia", 46.300, 10.700, 46.301, 10.701),         // a sledging hill
        el("Dolomiti Superski", 46.0, 11.0, 47.0, 12.5),          // a whole region
    ).joinToString(",", """{"elements":[""", "]}")

    @Test
    fun areasFromATile() {
        val areas = AreaBrowser.parse(tonale)
        assertEquals(listOf("Passo del Tonale"), areas.map { it.name })
        val t = areas.single()
        assertTrue(t.box.contains(Coordinate(46.262, 10.630)))
        assertTrue(t.id.startsWith("osm-passo-del-tonale-"))
    }

    @Test
    fun tilesAndZoom() {
        assertEquals(listOf("46_10", "46_11"), AreaBrowser.tiles(BoundingBox(46.1, 10.8, 46.4, 11.2)))
        assertTrue(AreaBrowser.shouldLoad(BoundingBox(46.20, 10.80, 46.30, 10.90)))
        assertFalse(AreaBrowser.shouldLoad(BoundingBox(45.5, 10.0, 46.5, 11.5)))
        assertTrue(AreaBrowser.tileQuery("46_10").contains("(46,10,47,11)"))
    }

    @Test
    fun knownAreasWinAndCoverTheirSectors() {
        val campiglio = ResortInfo.presets.first()
        val listed = AreaBrowser.parse(tonale) + ResortInfo("osm-pinzolo-4617-1076", "Pinzolo", BoundingBox(46.15, 10.72, 46.19, 10.80))
        // Pinzolo is part of the Campiglio preset: zooming in there opens Campiglio.
        assertEquals(campiglio.id, AreaBrowser.areaAt(Coordinate(46.17, 10.76), listOf(campiglio), listed)?.id)
        assertEquals("Passo del Tonale", AreaBrowser.areaAt(Coordinate(46.26, 10.60), listOf(campiglio), listed)?.name)
        assertNull(AreaBrowser.areaAt(Coordinate(45.0, 9.0), listOf(campiglio), listed))
        // Zoomed out: Campiglio and Tonale have names; Pinzolo doesn't get a second one.
        val names = AreaBrowser.names(BoundingBox(46.1, 10.4, 46.4, 11.0), listOf(campiglio), listed, openId = null).map { it.name }
        assertEquals(listOf("Madonna di Campiglio", "Passo del Tonale"), names)
        assertEquals(listOf("Passo del Tonale"), AreaBrowser.names(BoundingBox(46.1, 10.4, 46.4, 11.0), listOf(campiglio), listed, campiglio.id).map { it.name })
        // Further out the two names would overlap: the known area keeps its name.
        assertEquals(listOf("Madonna di Campiglio"), AreaBrowser.names(BoundingBox(45.9, 10.3, 46.6, 11.2), listOf(campiglio), listed, null).map { it.name })
    }
}
