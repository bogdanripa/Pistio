package app.pistio.core

import app.pistio.core.i18n.Speech
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.routing.RoutePreferences
import app.pistio.core.routing.SkierProfile
import app.pistio.core.routing.SlopeChoice
import app.pistio.core.routing.Sport
import app.pistio.core.voice.VoiceCommands
import app.pistio.core.voice.VoiceIntent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class RoutePrefsVoiceTest {
    private fun choices(text: String, s: Speech = Speech.EN) = VoiceCommands.parse(text, null, s).let {
        assertEquals(VoiceIntent.SET_ROUTE_PREFS, it.intent, text); it.slopeChoices
    }

    @Test
    fun avoid() {
        assertEquals(mapOf("black" to SlopeChoice.AVOID), choices("avoid black slopes"))
        assertEquals(mapOf("black" to SlopeChoice.AVOID), choices("No blacks please"))
        assertEquals(mapOf("red" to SlopeChoice.AVOID, "black" to SlopeChoice.AVOID), choices("avoid red and black slopes"))
        assertEquals(mapOf("black" to SlopeChoice.AVOID), choices("fără pârtii negre", Speech.RO))
    }

    @Test
    fun ratherNot() {
        assertEquals(mapOf("red" to SlopeChoice.PREFER_AVOID), choices("I'd rather not do reds"))
        assertEquals(mapOf("black" to SlopeChoice.PREFER_AVOID), choices("avoid black slopes if possible"))
        assertEquals(mapOf("red" to SlopeChoice.PREFER_AVOID), choices("mai bine fără roșii", Speech.RO))
    }

    @Test
    fun preferOver() {
        assertEquals(mapOf("red" to SlopeChoice.ALLOW, "black" to SlopeChoice.PREFER_AVOID), choices("prefer red over black"))
        assertEquals(mapOf("blue" to SlopeChoice.ALLOW, "red" to SlopeChoice.PREFER_AVOID), choices("blue rather than red"))
        assertEquals(mapOf("red" to SlopeChoice.ALLOW, "black" to SlopeChoice.PREFER_AVOID), choices("prefer roșii în loc de negre", Speech.RO))
    }

    @Test
    fun allow() {
        assertEquals(mapOf("green" to SlopeChoice.ALLOW, "blue" to SlopeChoice.ALLOW, "red" to SlopeChoice.ALLOW, "black" to SlopeChoice.ALLOW), choices("allow all slopes"))
        assertEquals(mapOf("black" to SlopeChoice.ALLOW), choices("black slopes are fine"))
    }

    /** Green has its own choice (Bogdan, 2026-12-24: "especially for those with snowboards"), rather not by default, fine for beginners. */
    @Test
    fun greenSlopes() {
        assertEquals(mapOf("green" to SlopeChoice.AVOID), choices("no green slopes"))
        assertEquals(mapOf("green" to SlopeChoice.PREFER_AVOID), choices("prefer not green slopes"))
        assertEquals(mapOf("green" to SlopeChoice.PREFER_AVOID), choices("mai bine fără pârtii verzi", Speech.RO))
        assertEquals("OK, I'll keep you off green slopes.", VoiceCommands.parse("no green slopes", null).reply)
        assertEquals(listOf(SlopeChoice.ALLOW, SlopeChoice.PREFER_AVOID, SlopeChoice.PREFER_AVOID),
            listOf(RoutePreferences.BEGINNER, RoutePreferences.INTERMEDIATE, RoutePreferences.ADVANCED).map { it.green })
        val p = RoutePreferences.INTERMEDIATE.with(choices("prefer not green slopes")).applyTo(SkierProfile.INTERMEDIATE)
        assertEquals(setOf(PisteDifficulty.NOVICE, PisteDifficulty.ADVANCED, PisteDifficulty.EXPERT), p.preferAvoid)
        assertEquals(setOf(PisteDifficulty.EASY), RoutePreferences(blue = SlopeChoice.AVOID).applyTo(SkierProfile.INTERMEDIATE).avoid)
    }

    /** Skis: greens are fine. Snowboard: rather not. Not asked yet: as the level has them (Bogdan, 2027-01-01). */
    @Test
    fun skisOrSnowboard() {
        val fine = SlopeChoice.ALLOW; val rather = SlopeChoice.PREFER_AVOID
        for (level in listOf(RoutePreferences.INTERMEDIATE, RoutePreferences.ADVANCED)) {
            assertEquals(listOf(fine, rather, rather), listOf(Sport.SKI, Sport.SNOWBOARD, null).map { level.on(it).green })
            assertEquals(level.copy(green = fine), level.on(Sport.SKI), "only the greens change")
            assertEquals(level.on(Sport.SKI), level.changed(level, null, Sport.SKI))
            assertEquals(level, level.on(Sport.SKI).changed(level, Sport.SKI, Sport.SNOWBOARD))
        }
        // "Snowboarders should always have rather not for greens. no matter their skill level" (Bogdan, 2027-01-01).
        val beginner = RoutePreferences.BEGINNER
        assertEquals(listOf(fine, rather, fine), listOf(Sport.SKI, Sport.SNOWBOARD, null).map { beginner.on(it).green })
        assertEquals(beginner.copy(green = rather), beginner.changed(beginner, null, Sport.SNOWBOARD))
        assertEquals(beginner, beginner.on(Sport.SNOWBOARD).changed(beginner, Sport.SNOWBOARD, Sport.SKI))
    }

    /** What someone chose for greens by hand, and for the other colours, is theirs. */
    @Test
    fun theirOwnColoursStay() {
        val level = RoutePreferences.ADVANCED
        val never = level.copy(green = SlopeChoice.AVOID, black = SlopeChoice.AVOID)
        for (s in Sport.entries) assertEquals(never, never.changed(level, null, s))
        val greensOnABoard = level.copy(green = SlopeChoice.ALLOW)
        assertEquals(greensOnABoard, greensOnABoard.changed(level, null, Sport.SNOWBOARD))
        val noBlacks = level.copy(black = SlopeChoice.AVOID)
        assertEquals(noBlacks.copy(green = SlopeChoice.ALLOW), noBlacks.changed(level, null, Sport.SKI))
    }

    @Test
    fun yesOrNo() {
        for (t in listOf("Yes", "yes please", "OK, go there anyway", "Da", "hai, mergem")) assertEquals(true, VoiceCommands.answerYesNo(t), t)
        for (t in listOf("No", "no thanks", "Nu, mersi", "renunță")) assertEquals(false, VoiceCommands.answerYesNo(t), t)
        for (t in listOf("", "no green slopes", "take me to red 53", "please")) assertEquals(null, VoiceCommands.answerYesNo(t), t)
    }

    @Test
    fun destinationsAreNotPreferences() {
        assertNotEquals(VoiceIntent.SET_ROUTE_PREFS, VoiceCommands.parse("take me to red 53", null).intent)
        assertNotEquals(VoiceIntent.SET_ROUTE_PREFS, VoiceCommands.parse("du-mă la pârtia neagră", null, Speech.RO).intent)
    }

    @Test
    fun appliedToPreferences() {
        val p = RoutePreferences.BEGINNER.with(choices("prefer red over black"))
        assertEquals(RoutePreferences(green = SlopeChoice.ALLOW, red = SlopeChoice.ALLOW, black = SlopeChoice.PREFER_AVOID), p)
        assertEquals("OK, I'll keep you off black slopes.", VoiceCommands.parse("avoid black slopes", null).reply)
    }
}

class NearestAreaTest {
    @Test
    fun nearestRealSkiAreaWins() {
        val json = """{"elements":[
          {"type":"way","id":1,"tags":{"name":"Sledging hill","landuse":"winter_sports"},"bounds":{"minlat":44.50,"minlon":26.10,"maxlat":44.501,"maxlon":26.101}},
          {"type":"way","id":2,"tags":{"name":"Sinaia","landuse":"winter_sports"},"bounds":{"minlat":45.33,"minlon":25.50,"maxlat":45.38,"maxlon":25.56}},
          {"type":"way","id":3,"tags":{"name":"Far away","landuse":"winter_sports"},"bounds":{"minlat":45.60,"minlon":24.50,"maxlat":45.65,"maxlon":24.56}}
        ]}"""
        val bucharest = app.pistio.core.Coordinate(44.4268, 26.1025)
        val n = kotlin.test.assertNotNull(app.pistio.core.map.ResortFinder.nearest(json, bucharest))
        assertEquals("Sinaia", n.name)
        kotlin.test.assertTrue(n.distance in 100_000.0..130_000.0, "${n.distance}")
        // No answer from OpenStreetMap: the areas Pistio knows still count.
        assertEquals("Poiana Brașov", app.pistio.core.map.ResortFinder.nearest(null, bucharest, app.pistio.core.map.ResortInfo.presets)?.name)
    }

    @Test
    fun theChoicesReadAsOneLineEach() {
        val prefs = RoutePreferences(green = SlopeChoice.PREFER_AVOID, red = SlopeChoice.AVOID, black = SlopeChoice.PREFER_AVOID)
        assertEquals("Rather not green, black · Avoid red", prefs.summary(Speech.EN))
        assertEquals("Raczej bez: zielone, czarne · Unikaj: czerwone", prefs.summary(Speech(app.pistio.core.i18n.Lang.PL, null)))
    }
}
