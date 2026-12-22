package app.pistio.core

import app.pistio.core.community.Contribution
import app.pistio.core.community.ContributionKind
import app.pistio.core.community.SlopeCard
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay
import app.pistio.core.map.WayType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SlopeCardTest {
    private val en = Speech(Lang.EN, null)
    private val ro = Speech(Lang.RO, null)
    private val way = MapWay(id = "w66", name = "Rastkogel Panoramaabfahrt", type = WayType.PISTE,
        geometry = listOf(Coordinate(47.17, 11.86), Coordinate(47.16, 11.87)))

    private fun report(kind: ContributionKind, at: Double, wayId: String = "w66") = Contribution(
        id = "c$at", kind = kind, resortId = "r", wayId = wayId, coordinate = Coordinate(47.17, 11.86),
        value = "", authorId = "u", createdAt = at, confirmations = emptySet())

    @Test fun allEightLiveReportsOnTheCard() {
        assertEquals(ContributionKind.liveReports.toSet(), SlopeCard.reportOrder.toSet())
        assertEquals(8, SlopeCard.reportOrder.size)
    }

    @Test fun noReports_invitesOnlyWhenOnSite() {
        assertEquals("No reports right now. Be the first.", SlopeCard.liveLine(way, emptyList(), 1000.0, true, en))
        assertEquals("No reports right now.", SlopeCard.liveLine(way, emptyList(), 1000.0, false, en))
        assertFalse(SlopeCard.hasLive(way, emptyList(), 1000.0))
    }

    @Test fun newestReportOnThisWay_withCount() {
        val now = 10_000.0
        val rs = listOf(report(ContributionKind.ICY, now - 600), report(ContributionKind.FOG, now - 60),
            report(ContributionKind.ACCIDENT, now - 30, wayId = "other"))
        val line = SlopeCard.liveLine(way, rs, now, true, en)
        assertTrue(line.startsWith("Fog"), line)
        assertTrue(line.endsWith("+1 more"), line)
        assertTrue(SlopeCard.hasLive(way, rs, now))
    }

    @Test fun expiredReportsDontCount() {
        val now = 100_000.0
        val old = report(ContributionKind.FOG, now - ContributionKind.FOG.lifetime - 1)
        assertFalse(SlopeCard.hasLive(way, listOf(old), now))
    }

    @Test fun romanian() {
        assertEquals("CUM E ACUM?", SlopeCard.howIsIt(ro))
        assertEquals("DU-MĂ LA", SlopeCard.takeMeTo(ro))
    }
}
