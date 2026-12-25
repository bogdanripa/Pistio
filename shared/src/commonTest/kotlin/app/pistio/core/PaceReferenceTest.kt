package app.pistio.core

import app.pistio.core.i18n.SettingsWords
import app.pistio.core.i18n.Speech
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.routing.PaceBook
import app.pistio.core.routing.PaceReference
import app.pistio.core.routing.PaceStat
import app.pistio.core.routing.PaceSync
import app.pistio.core.routing.SkierProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PaceReferenceTest {
    private val base = SkierProfile.ADVANCED
    private fun at(speed: Double, runs: Int = 10) = PaceStat(speed / base.levelSpeedOn(PisteDifficulty.EASY), runs, 5000.0)

    @Test
    fun oneIsTheMedianSkierAndHigherIsFaster() {
        val ref = PaceReference(mapOf("easy" to 4.0), 7)
        val line = { s: Double -> PaceBook(mapOf("easy" to at(s))).summary(Speech.EN, base, ref).single() }
        assertEquals("1.00× on blues (from 10 runs)", line(4.0))
        assertEquals("1.25× on blues (from 10 runs)", line(5.0))
        assertEquals("0.50× on blues (from 10 runs)", line(2.0))
        // The comma where the language writes one.
        assertTrue("1,25×" in PaceBook(mapOf("easy" to at(5.0))).summary(Speech.RO, base, ref).single())
    }

    /** The multiple is about real speed: two skiers equally fast read the same, whatever level each picked. */
    @Test
    fun theLevelPickedDoesNotMatter() {
        val ref = PaceReference(mapOf("easy" to 4.0), 7)
        val easy = PisteDifficulty.EASY
        val lines = listOf(SkierProfile.BEGINNER, SkierProfile.INTERMEDIATE, SkierProfile.ADVANCED).map { p ->
            PaceBook(mapOf("easy" to PaceStat(4.4 / p.levelSpeedOn(easy), 5, 900.0))).summary(Speech.EN, p, ref).single()
        }
        assertEquals(listOf("1.10× on blues (from 5 runs)"), lines.distinct())
    }

    @Test
    fun coloursTooFewHaveSkiedSaySo() {
        val lines = PaceBook.sample().summary(Speech.EN, base, PaceReference.FIRST)
        assertEquals("On greens: too few skiers to compare yet", lines[0])
        assertEquals("1.35× on blues (from 96 runs)", lines[1])
        assertEquals("1.25× on reds (from 101 runs)", lines[2])
        assertEquals("1.46× on blacks (from 22 runs)", lines[3])
        assertEquals("1.00× on the flat", lines[4])
        assertEquals("About 2 min at a lift (from 30 rides)", lines[5])
        assertEquals(6, PaceBook.sample().summary(Speech.RO, base, PaceReference.FIRST).size)
    }

    @Test
    fun theServersMedianIsKeptAndTheFirstOneStandsIn() {
        assertEquals(PaceReference.FIRST, PaceReference.decode(null))
        assertEquals(PaceReference.FIRST, PaceReference.decode("<html>"))
        assertNull(PaceReference.parse("<html>"))
        // Too few skiers for a median yet.
        assertEquals(PaceReference.FIRST, PaceReference.parse("""{"speeds":{},"skiers":0,"computedAt":1.5}"""))
        val r = PaceReference.decode("""{"speeds":{"easy":4.2},"skiers":21,"computedAt":1.5}""")
        assertEquals(4.2, r.speeds["easy"])
        assertEquals(PaceReference.FIRST.speeds["advanced"], r.speeds["advanced"])
        assertTrue("21 skiers" in SettingsWords.paceHelp(r, Speech.EN))
        assertTrue("21 de schiori" in SettingsWords.paceHelp(r, Speech.RO))
    }

    @Test
    fun onlySpeedsAreSentAndSwitchingOffDeletesThem() {
        val body = PaceSync.body(PaceBook(mapOf("easy" to at(4.0), "advanced" to at(3.0, runs = 2)), learnedDays = listOf("d")), base, share = true)
        assertTrue(body.startsWith("""{"pace":{"easy":{"speed":4"""), body)
        assertFalse("advanced" in body, "two runs say nothing yet")
        assertEquals("""{"pace":{}}""", PaceSync.body(PaceBook.sample(), base, share = false))
        // After a reset: gone from the server too. A new phone sends nothing, so the other phone's stays.
        assertEquals("""{"pace":{}}""", PaceSync.body(PaceBook(learnedDays = listOf("d")), base, share = true))
        assertEquals("{}", PaceSync.body(PaceBook(), base, share = true))
    }

    @Test
    fun askedOnceADayOrWhenItChanged() {
        assertTrue(PaceSync.due("a", null, 0.0, 1000.0))
        assertFalse(PaceSync.due("a", "a", 1000.0, 1000.0 + 3600))
        assertTrue(PaceSync.due("b", "a", 1000.0, 1000.0 + 3600))
        assertTrue(PaceSync.due("a", "a", 1000.0, 1000.0 + PaceSync.EVERY_S))
    }
}
