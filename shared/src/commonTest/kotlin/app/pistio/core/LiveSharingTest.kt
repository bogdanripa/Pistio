package app.pistio.core

import app.pistio.core.map.ResortInfo
import app.pistio.core.map.SkiAreaCatalog
import app.pistio.core.social.DayPosition
import app.pistio.core.social.Friend
import app.pistio.core.social.HeadingTo
import app.pistio.core.social.LiveFix
import app.pistio.core.social.LiveSharing
import app.pistio.core.social.SkiGroup
import app.pistio.core.social.SocialGraph
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveSharingTest {
    private fun group(vararg ids: String, expiresAt: Double? = null) =
        SkiGroup("g", "Crew", "me", ids.toList(), 0.0, expiresAt)

    @Test fun nobodyToShareWith() {
        assertFalse(LiveSharing.hasAudience(SocialGraph(), "me", 100.0))
        assertFalse(LiveSharing.hasAudience(SocialGraph(groups = listOf(group("me"))), "me", 100.0))
        assertFalse(LiveSharing.hasAudience(SocialGraph(groups = listOf(group("me", "ana", expiresAt = 50.0))), "me", 100.0))
    }

    @Test fun aFriendOrAGroupMateIsEnough() {
        assertTrue(LiveSharing.hasAudience(SocialGraph(friends = listOf(Friend("ana", "Ana", 0.0))), "me", 100.0))
        assertTrue(LiveSharing.hasAudience(SocialGraph(groups = listOf(group("me", "ana"))), "me", 100.0))
    }

    private val sinaia = ResortInfo("sinaia", "Sinaia", BoundingBox(45.33, 25.48, 45.38, 25.55))
    private val madonna = ResortInfo("madonna", "Madonna", BoundingBox(46.18, 10.78, 46.27, 10.90))

    @Test fun onlyTheAreaImPhysicallyIn() {
        val slope = Coordinate(45.355, 25.50)
        val home = Coordinate(44.43, 26.10)
        val catalog = SkiAreaCatalog(listOf(sinaia))
        assertEquals("sinaia", LiveSharing.areaAt(slope, sinaia, emptyList(), SkiAreaCatalog.EMPTY)?.id)
        // Exploring Madonna while in Sinaia: still Sinaia.
        assertEquals("sinaia", LiveSharing.areaAt(slope, madonna, listOf(madonna, sinaia), SkiAreaCatalog.EMPTY)?.id)
        assertEquals("sinaia", LiveSharing.areaAt(slope, null, emptyList(), catalog)?.id)
        // Exploring from home.
        assertNull(LiveSharing.areaAt(home, sinaia, listOf(sinaia, madonna), catalog))
    }

    private fun fix(at: Double, area: String? = "sinaia", dayStart: Double? = 900.0) =
        LiveFix(45.355, 25.50, activity = "SKIING", way = "Red 1", battery = 50, area = area, at = at,
            heading = HeadingTo("Hut", 45.36, 25.51), dayStart = dayStart, areaName = "Sinaia")

    @Test fun onePositionADay() {
        val d = DayPosition(null)
        d.offer(fix(1000.0), "2026-12-22")
        val out = assertNotNull(d.next(1000.0, online = true))
        assertNull(out.battery); assertNull(out.way); assertNull(out.heading)
        assertEquals("sinaia", out.area)
        assertNull(d.next(1001.0, online = true), "already on its way")
        assertTrue(d.done(200, 1001.0))
        assertFalse(d.wants("2026-12-22"))
        assertTrue(d.wants("2026-12-23"))
        d.offer(fix(5000.0), "2026-12-22")
        assertNull(d.next(5000.0, online = true))
        d.offer(fix(90000.0), "2026-12-23")
        assertNotNull(d.next(90000.0, online = true))
    }

    @Test fun relaunchedTheSameDayItIsntSentAgain() {
        val d = DayPosition("2026-12-22")
        d.offer(fix(1000.0), "2026-12-22")
        assertNull(d.next(1000.0, online = true))
    }

    @Test fun offlineAllDayItGoesLaterWithItsOwnTime() {
        val d = DayPosition(null)
        d.offer(fix(1000.0), "2026-12-22")
        d.offer(fix(9000.0), "2026-12-22")
        assertNull(d.next(9000.0, online = false))
        assertEquals(1000.0, d.next(20000.0, online = true)?.at)
        assertFalse(d.done(0, 20000.0))
        assertNull(d.next(20001.0, online = true), "backing off")
        assertNotNull(d.next(20100.0, online = true))
    }

    @Test fun onlyRealDaysAtASkiArea() {
        val d = DayPosition(null)
        d.offer(fix(1000.0, area = null), "2026-12-22")
        d.offer(fix(1000.0, dayStart = null), "2026-12-22")
        assertNull(d.next(1000.0, online = true))
    }

    @Test fun tooOldOrRefusedIsDropped() {
        val d = DayPosition(null)
        d.offer(fix(0.0), "2026-12-22")
        assertNull(d.next(13 * 3600.0, online = true))
        assertNull(d.pending)
        d.offer(fix(50000.0), "2026-12-22")
        assertNotNull(d.next(50000.0, online = true))
        assertFalse(d.done(400, 50000.0))
        assertNull(d.pending)
    }
}
