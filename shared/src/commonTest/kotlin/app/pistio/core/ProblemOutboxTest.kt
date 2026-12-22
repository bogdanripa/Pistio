package app.pistio.core

import app.pistio.core.community.Contribution
import app.pistio.core.community.ContributionKind
import app.pistio.core.community.ProblemKind
import app.pistio.core.community.ProblemOutbox
import app.pistio.core.community.ProblemReport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProblemOutboxTest {
    private fun report(text: String) = ProblemReport.create(ProblemKind.APP_BUG, text, "me", 100.0, client = "ios 1.0.7")

    @Test
    fun reportsWaitUntilTheServerHasThem() {
        val box = ProblemOutbox(null)
        box.add(report("one")); box.add(report("two"))
        // No answer, signed out, busy, or a server that doesn't know the path yet: kept, and the round stops.
        for (status in listOf(0, 401, 404, 429, 503)) assertFalse(box.answered(box.next()!!.id, status), "$status")
        assertEquals(2, box.size)
        // Across a relaunch.
        val again = ProblemOutbox(box.encode())
        assertEquals("one", again.next()!!.text)
        assertTrue(again.answered(again.next()!!.id, 200))
        assertEquals("two", again.next()!!.text)
        // The server will never take this one: it doesn't hold up the others for ever.
        assertTrue(again.answered(again.next()!!.id, 400))
        assertNull(again.next())
    }

    @Test
    fun reportsSavedByOlderAppsStillGo() {
        val old = """[{"id":"a1b2c3d4","kind":"DANGER","text":"rock","authorId":"me","createdAt":5.0,"sent":false}]"""
        assertEquals("rock", ProblemOutbox(old).next()!!.text)
        assertEquals(0, ProblemOutbox("not json").size)
    }

    @Test
    fun theBodyLeavesOutTheAuthor() {
        val body = ProblemOutbox.body(report("say \"hi\""))
        assertTrue("\"kind\":\"APP_BUG\"" in body && "say \\\"hi\\\"" in body)
        assertFalse("author" in body)
        assertFalse("lat" in body)
    }

    @Test
    fun mapCorrectionsGoToTheTeamAndLiveReportsDont() {
        fun c(kind: ContributionKind) = Contribution.create(kind, "area", "w1", Coordinate(46.2, 10.8), "Fortini", "me", 100.0)
        val r = assertNotNull(ProblemReport.correction(c(ContributionKind.NAME), "android 1.0"))
        assertEquals(ProblemKind.MAP_WRONG, r.kind)
        assertEquals("Name: Fortini", r.text)
        assertEquals("w1", r.wayId)
        assertNull(ProblemReport.correction(c(ContributionKind.CLOSURE), "android 1.0"))
    }
}
