package app.pistio.core

import app.pistio.core.map.ResortLinks
import app.pistio.core.map.ResortLinks.Link
import app.pistio.core.map.ResortLinks.Place
import app.pistio.core.map.SkiAreaCatalog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ResortLinksTest {
    @Test
    fun whichLinksAreOurs() {
        assertEquals(Link("poiana-brasov", null), ResortLinks.parse("https://pistioapp.com/resorts/poiana-brasov/"))
        assertEquals(Link("poiana-brasov", "sulinar"), ResortLinks.parse("https://www.pistioapp.com/resorts/poiana-brasov/sulinar/?utm=1#x"))
        assertEquals(Link("bansko", null), ResortLinks.parse("https://pistioapp.com/resorts/bansko"))
        for (l in listOf("https://pistioapp.com/resorts/", "https://pistioapp.com/resorts/a/map.json", "https://pistioapp.com/resorts/a/b/c", "https://evil.com/resorts/a/", "https://pistioapp.com.evil.com/resorts/a/", "https://pistioapp.com/events/a"))
            assertNull(ResortLinks.parse(l), l)
    }

    @Test
    fun whereTheyLead() {
        val text = """{"id":"ska-1","slug":"a","new":1,"features":[{"s":"sulinar","n":"Sulinar","ids":["osm-way-1","osm-way-2"]}]}"""
        assertEquals("https://pistioapp.com/resorts/a/list.json", ResortLinks.address(Link("a", "sulinar")))
        assertEquals(Place("ska-1", "osm-way-1"), ResortLinks.place(Link("a", "sulinar"), text))
        assertEquals(Place("ska-1", null), ResortLinks.place(Link("a", "gone"), text))
        assertNull(ResortLinks.place(Link("a", null), "<html>"))
        val catalog = SkiAreaCatalog.parse("id\tname\tcountry\tminLat\tminLon\tmaxLat\tmaxLon\n1\tOne\tRO\t45\t25\t45.1\t25.1\nfd830ae87b\tMadonna\tIT\t46.1\t10.7\t46.3\t10.9\n")
        assertEquals("One", ResortLinks.area("ska-1", catalog)?.name)
        // The app has this one under an id of its own.
        assertEquals("madonna-di-campiglio", ResortLinks.area("ska-fd830ae87b", catalog)?.id)
        assertEquals("madonna-di-campiglio", ResortLinks.area("madonna-di-campiglio", catalog)?.id)
        assertNull(ResortLinks.area("ska-2", catalog))
    }
}
