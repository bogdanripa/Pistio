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
        assertTrue(MapVersions().due("a", now - 8 * day, now))
    }

    @Test fun aWrongClockDoesNotStopTheChecks() {
        assertTrue(MapVersions().checked("a", null, now + 400 * day).due("a", now, now))
    }

    /** Build 46 saved Val Thorens hours before the maps had towns: build 47 showed no names for a week. */
    @Test fun aMapFromBeforeTheLastEditionIsCheckedAtOnceAndOnlyOnce() {
        val old = MapFiles.decode("{\"areas\":{\"a\":{\"etag\":\"x\",\"checkedAt\":$now}}}")
        assertEquals("x", old.etag("a"))
        assertTrue(old.due("a", now, now + 60))
        assertTrue(MapVersions().due("a", now, now + 60), "saved before versions were kept")
        assertFalse(MapFiles.decode(MapFiles.encode(old.checked("a", "x", now + 60))).due("a", now, now + 120))
    }

    @Test fun survivesTheDiskAndABrokenFile() {
        val v = MapVersions().checked("a", "W/\"x\"", now).checked("b", null, now)
        assertEquals(v, MapFiles.decode(MapFiles.encode(v)))
        assertEquals(MapVersions(), MapFiles.decode("{broken"))
        assertEquals(MapVersions(), MapFiles.decode(null))
    }
}
