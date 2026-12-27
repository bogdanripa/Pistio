package app.pistio.core

import app.pistio.core.map.SkiAreaList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Bogdan, 2026-12-27: "you can cache it on the phone, but it should be downloaded / updated". */
class SkiAreaListTest {
    private val files = mutableMapOf<String, String>()
    private var diskFull = false
    private val day = 86_400.0
    private val t = 1_798_360_000.0

    private fun tsv(vararg names: String) = "id\tname\tcountry\tminLat\tminLon\tmaxLat\tmaxLon\n" +
        names.joinToString("") { "$it-id\t$it\tRO\t45.0\t25.0\t45.1\t25.1\n" }
    private fun published(vararg names: String) = tsv(*names) + "#end\t${names.size}\n"
    private fun start(bundled: String? = tsv("Sinaia", "Azuga")) =
        SkiAreaList({ bundled }, files[SkiAreaList.LIST], files[SkiAreaList.VERSION]) { f, text -> if (!diskFull) files[f] = text; !diskFull }
    private val SkiAreaList.names get() = catalog.areas.map { it.name }

    @Test fun theAppsOwnListUntilOneIsDownloaded() {
        val list = start()
        assertEquals(listOf("Sinaia", "Azuga"), list.names)
        assertNull(list.etag)
        assertFalse(list.due(online = false, now = t))
        assertTrue(list.due(online = true, now = t))
    }

    @Test fun aNewListShowsAtOnceAndAfterARestart() {
        val list = start()
        assertTrue(list.received(published("Sinaia", "Azuga", "Nou"), "\"v2\"", t))
        assertEquals(listOf("Sinaia", "Azuga", "Nou"), list.names)
        assertEquals("RO", list.catalog.country("ska-Nou-id"))

        val again = start()
        assertEquals(listOf("Sinaia", "Azuga", "Nou"), again.names)
        assertEquals("\"v2\"", again.etag)
        // Once a day, and an unchanged list counts as looked up.
        assertFalse(again.due(online = true, now = t + day / 2))
        assertTrue(again.due(online = true, now = t + day + 1))
        again.unchanged(t + day + 1)
        assertFalse(start().due(online = true, now = t + day + 2))
        assertEquals("\"v2\"", start().etag)
        // The phone's clock was ahead, and is right again.
        assertTrue(start().due(online = true, now = t - 30 * day))
    }

    @Test fun aBrokenDownloadNeverReplacesTheList() {
        val list = start()
        val good = published("Sinaia", "Azuga", "Nou", "Straja")
        assertTrue(list.received(good, "\"v2\"", t))
        val cut = good.dropLast(30)
        val holed = good.replace("Azuga-id\tAzuga\tRO\t45.0\t25.0\t45.1\t25.1", "Azuga-id\tAzu")
        for (bad in listOf("", "<html>Busy</html>", tsv("Sinaia", "Azuga"), cut, holed, published(), published("Sinaia"))) {
            assertFalse(list.received(bad, "\"v3\"", t + 2 * day), bad)
        }
        assertEquals(4, list.names.size)
        assertEquals("\"v2\"", list.etag)
        assertEquals(good, files[SkiAreaList.LIST])
    }

    @Test fun aDamagedSavedListIsForgottenAndDownloadedAgain() {
        start().received(published("Sinaia", "Nou"), "\"v2\"", t)
        files[SkiAreaList.LIST] = files.getValue(SkiAreaList.LIST).dropLast(12)
        val list = start()
        assertEquals(listOf("Sinaia", "Azuga"), list.names)
        // Without its version, or the server would answer "you have it".
        assertNull(list.etag)
        assertTrue(list.due(online = true, now = t + 1))
    }

    @Test fun noAnswerWaitsAnHour() {
        val list = start()
        assertTrue(list.due(online = true, now = t))
        assertFalse(list.due(online = true, now = t + 600))
        assertTrue(list.due(online = true, now = t + 3_601))
    }

    @Test fun aFullDiskKeepsTheOldFilesButShowsTheNewList() {
        val list = start()
        diskFull = true
        assertTrue(list.received(published("Sinaia", "Nou"), "\"v2\"", t))
        assertEquals(listOf("Sinaia", "Nou"), list.names)
        assertNull(list.etag)
        assertEquals(listOf("Sinaia", "Azuga"), start().names)
    }
}
