package app.pistio.core

import app.pistio.core.map.MapFiles
import app.pistio.core.map.MapVersions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MapFilesTest {
    private val day = 86_400.0
    private val now = 1_800_000_000.0

    @Test fun onlyCatalogAreasAndPresetsHaveAFile() {
        assertEquals("https://maps.pistioapp.com/v1/ska-00041b7c10.json", MapFiles.url("ska-00041b7c10"))
        assertEquals("https://maps.pistioapp.com/v1/poiana-brasov.json", MapFiles.url("poiana-brasov"))
        assertNull(MapFiles.url("osm-sinaia-4535-2552"))
        assertNull(MapFiles.url("area-4535-2552"))
    }

    @Test fun aSavedMapIsCheckedOnceAWeek() {
        val v = MapVersions().checked("a", "\"1\"", now)
        assertFalse(v.due("a", 0.0, now + 6 * day))
        assertTrue(v.due("a", now + 8 * day, now + 8 * day))
        assertEquals("\"1\"", v.etag("a"))
    }

    @Test fun aMapSavedBeforeVersionsCountsFromItsFile() {
        assertFalse(MapVersions().due("a", now - 2 * day, now))
        assertTrue(MapVersions().due("a", now - 8 * day, now))
    }

    @Test fun aWrongClockDoesNotStopTheChecks() {
        assertTrue(MapVersions().checked("a", null, now + 400 * day).due("a", now, now))
    }

    @Test fun survivesTheDiskAndABrokenFile() {
        val v = MapVersions().checked("a", "W/\"x\"", now).checked("b", null, now)
        assertEquals(v, MapFiles.decode(MapFiles.encode(v)))
        assertEquals(MapVersions(), MapFiles.decode("{broken"))
        assertEquals(MapVersions(), MapFiles.decode(null))
    }
}
