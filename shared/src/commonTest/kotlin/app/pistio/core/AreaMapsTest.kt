package app.pistio.core

import app.pistio.core.map.AreaMaps
import app.pistio.core.map.AreaRequests
import app.pistio.core.map.LoadProblem
import app.pistio.core.map.MapFiles
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.ResortMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AreaMapsTest {
    private val now = 1_800_000_000.0
    private val files = mutableMapOf<String, String>()
    private val maps = AreaMaps(null, null) { f, t -> files[f] = t }
    private val a = area("a", 45.0)
    private val b = area("b", 46.0)

    private fun area(id: String, lat: Double) = ResortInfo.around(Coordinate(lat, 25.0)).copy(id = id, name = id.uppercase())
    private fun map(id: String, lat: Double = 45.0) =
        ResortMap(id, id, listOf(Coordinate(lat, 25.0), Coordinate(lat + 0.01, 25.01)), emptyList(), emptyMap(), attribution = "")

    private fun open(info: ResortInfo, m: ResortMap = map(info.id, info.box.center.latitude)) =
        assertTrue(maps.arrived(assertNotNull(maps.pick(info, now)), m))

    @Test fun opensAnAreaAndShowsItAgainWithoutALoad() {
        val t = assertNotNull(maps.pick(a, now))
        assertEquals(a, maps.state.loading)
        assertFalse(maps.state.isSlow(now + 20)); assertTrue(maps.state.isSlow(now + 21))
        assertTrue(maps.arrived(t, map("a")))
        assertFalse(maps.state.isLoading)
        open(b)
        assertNull(maps.pick(a, now), "in memory")
        assertEquals("a", maps.open?.id); assertEquals(a, maps.openInfo)
    }

    @Test fun theAreaOnItsWayTakesTheOpenOnesPlace() {
        assertNull(maps.state.takesOver(null))
        open(a)
        val t = assertNotNull(maps.pick(b, now))
        assertEquals(b, maps.state.takesOver("a"))
        maps.failed(t, LoadProblem.EMPTY, now)
        assertEquals(b, maps.state.takesOver("a"), "didn't open: its card says so")
        maps.cancel()
        assertNull(maps.state.takesOver("a"))
        maps.pick(a, now, fresh = true)
        assertNull(maps.state.takesOver("a"), "a new copy of the open map")
    }

    @Test fun theLatestPickWins() {
        val old = assertNotNull(maps.pick(a, now))
        val new = assertNotNull(maps.pick(b, now))
        assertFalse(maps.arrived(old, map("a")))
        assertNull(maps.open)
        assertEquals(b, maps.state.loading, "still loading the new one")
        assertTrue(maps.arrived(new, map("b")))
        assertNull(maps.pick(a, now), "the late one was kept for later")
    }

    /** Android: a map still loading replaced the one opened from memory after it. */
    @Test fun aPickFromMemoryAlsoBeatsAnOlderLoad() {
        open(a)
        val slow = assertNotNull(maps.pick(b, now))
        assertNull(maps.pick(a, now))
        assertFalse(maps.state.isLoading, "the chip goes")
        assertFalse(maps.arrived(slow, map("b")))
        assertEquals("a", maps.open?.id)
    }

    /** Both phones: an old load that failed said "Couldn't load A" while B was loading fine. */
    @Test fun anOldLoadThatFailsSaysNothing() {
        val old = assertNotNull(maps.pick(a, now))
        maps.pick(b, now)
        assertNull(maps.failed(old, LoadProblem.BUSY, now))
        assertNull(maps.state.failed)
        assertEquals(b, maps.state.loading)
    }

    @Test fun leavingDropsWhatIsLoadingAndWhatFailed() {
        val t = assertNotNull(maps.pick(a, now))
        maps.close()
        assertFalse(maps.state.isLoading)
        assertFalse(maps.arrived(t, map("a")))
        val f = assertNotNull(maps.pick(b, now))
        maps.failed(f, LoadProblem.BUSY, now)
        maps.close()
        assertNull(maps.state.failed)
        assertFalse(maps.stillWanted(f), "no retry reopens it")
    }

    @Test fun cancelKeepsTheOpenMap() {
        open(a)
        val t = assertNotNull(maps.pick(b, now))
        maps.cancel()
        assertFalse(maps.arrived(t, map("b")))
        assertEquals("a", maps.open?.id)
    }

    @Test fun busyServersAreTriedTenTimesThenItSaysSo() {
        var t = assertNotNull(maps.pick(a, now))
        for (n in 1..AreaMaps.RETRIES) {
            assertEquals(AreaMaps.Failure(n, false), maps.failed(t, LoadProblem.BUSY, now))
            assertTrue(maps.state.keepsTrying); assertTrue(maps.stillWanted(t))
            t = assertNotNull(maps.pick(a, now, byItself = true))
        }
        assertEquals(AreaMaps.Failure(0, true), maps.failed(t, LoadProblem.TIMED_OUT, now))
        assertFalse(maps.state.keepsTrying); assertFalse(maps.stillWanted(t))
        assertEquals(a, maps.toRetry)
        // My own "Try again" starts the count over.
        t = assertNotNull(maps.pick(a, now))
        assertEquals(AreaMaps.Failure(1, false), maps.failed(t, LoadProblem.BUSY, now))
    }

    @Test fun noSignalOrNothingThereIsNotRetried() {
        for (p in listOf(LoadProblem.OFFLINE, LoadProblem.EMPTY, LoadProblem.UNREADABLE, LoadProblem.NO_ANSWER)) {
            val t = assertNotNull(maps.pick(a, now))
            assertEquals(AreaMaps.Failure(0, false), maps.failed(t, p, now))
            assertEquals(a, maps.state.failed); assertFalse(maps.state.keepsTrying)
        }
    }

    /** With no signal at the ski area, every fix (one a second) started another load. */
    @Test fun theAreaImAtIsTriedOnceAMinute() {
        val t = assertNotNull(maps.pick(a, now, byItself = true))
        assertFalse(maps.justFailed("a", now), "loading, not failed")
        maps.failed(t, LoadProblem.OFFLINE, now)
        assertTrue(maps.justFailed("a", now + 5))
        assertFalse(maps.justFailed("b", now + 5))
        assertFalse(maps.justFailed("a", now + 61))
    }

    @Test fun fourAreasStayInMemory() {
        listOf("a", "b", "c", "d").forEach { maps.remember(map(it)) }
        assertNull(maps.pick(a, now)) // used again: now the newest
        maps.remember(map("e"))
        assertNotNull(maps.inMemory("a"))
        assertNull(maps.inMemory("b"))
    }

    @Test fun findsTheMapADayWasSkiedOn() {
        open(a); open(b)
        assertEquals("a", maps.inMemoryAt(a.box.center)?.id)
        assertEquals("b", maps.inMemoryAt(b.box.center)?.id)
        assertNull(maps.inMemoryAt(Coordinate(10.0, 10.0)))
        maps.saved(a, null, now)
        assertEquals("a", maps.areaAt(a.box.center).id)
        assertTrue(maps.areaAt(Coordinate(10.0, 10.0)).id.startsWith("area-"))
    }

    @Test fun savedAreasAndVersionsSurviveARelaunch() {
        maps.saved(a, "\"1\"", now)
        maps.saved(a, "\"2\"", now)
        val again = AreaMaps(files[AreaMaps.DOWNLOADED], files[AreaMaps.VERSIONS]) { _, _ -> }
        assertEquals(listOf(a), again.downloaded)
        assertEquals("\"2\"", again.etag("a"))
        assertEquals(emptyList(), AreaMaps("{broken", null) { _, _ -> }.downloaded)
    }

    @Test fun anEmptyAnswerNeverReplacesASavedMap() {
        assertFalse(maps.replaces(map("a"), hasSaved = true))
        assertTrue(maps.replaces(map("a"), hasSaved = false))
    }

    @Test fun looksForANewerMapOnceAWeekAndOnceAnHourWithoutAnAnswer() {
        val later = now + MapFiles.CHECK_AFTER + 1
        maps.saved(a, "\"1\"", now)
        assertFalse(maps.refreshDue("a", now, online = true, now = now + 60))
        assertFalse(maps.refreshDue("a", now, online = false, now = later))
        assertFalse(maps.refreshDue("a", null, online = true, now = later))
        assertTrue(maps.refreshDue("a", now, online = true, now = later))
        assertFalse(maps.refreshDue("a", now, online = true, now = later + 60), "no answer yet")
        assertTrue(maps.refreshDue("a", now, online = true, now = later + MapFiles.RETRY_AFTER + 1))
        maps.unchanged("a", later)
        assertEquals("\"1\"", maps.etag("a"))
        assertFalse(maps.refreshDue("a", now, online = true, now = later + 2 * MapFiles.RETRY_AFTER))
    }

    @Test fun aNewerMapIsNotSwappedInUnderSomeoneSkiing() {
        val old = map("a"); val new = map("a")
        open(a, old)
        assertFalse(maps.refreshed(a, new, null, inUse = true, now = now))
        assertSame(old, maps.open)
        maps.pick(a, now)
        assertSame(new, maps.open, "the next time it opens")
        assertTrue(maps.refreshed(a, old, null, inUse = false, now = now))
        assertSame(old, maps.open)
        assertFalse(maps.refreshed(b, map("b"), null, inUse = false, now = now), "not the open one")
    }

    @Test fun anEventsMapIsDownloadedOnce() {
        assertFalse(maps.keep(a, hasSaved = true, online = true))
        assertFalse(maps.keep(a, hasSaved = false, online = false))
        assertTrue(maps.keep(a, hasSaved = false, online = true))
        assertFalse(maps.keep(a, hasSaved = false, online = true), "already on its way")
        maps.kept(a)
        assertTrue(maps.keep(a, hasSaved = false, online = true))
    }

    @Test fun asksPistiosServerThenThePublicOnes() {
        val call = AreaRequests.server(a)
        assertEquals("POST /api/area", "${call.method} ${call.path}")
        assertFalse(call.auth)
        assertTrue(call.body!!.startsWith("""{"id":"a","name":"A","bbox":[${a.box.minLatitude},"""))
        assertEquals("data=a%26b%3D%22c%22%3B", AreaRequests.publicBody("a&b=\"c\";"))
        assertEquals(listOf("overpass-api.de", "overpass.private.coffee"), AreaRequests.publicServers.map { it.split('/')[2] })
        assertTrue(AreaRequests.isMap("\n{\"elements\":[]}"))
        assertFalse(AreaRequests.isMap("<html>busy</html>"))
    }
}
