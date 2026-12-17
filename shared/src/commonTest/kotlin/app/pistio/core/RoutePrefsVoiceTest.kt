package app.pistio.core

import app.pistio.core.i18n.Speech
import app.pistio.core.routing.RoutePreferences
import app.pistio.core.routing.SlopeChoice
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
        assertEquals(mapOf("blue" to SlopeChoice.ALLOW, "red" to SlopeChoice.ALLOW, "black" to SlopeChoice.ALLOW), choices("allow all slopes"))
        assertEquals(mapOf("black" to SlopeChoice.ALLOW), choices("black slopes are fine"))
    }

    @Test
    fun destinationsAreNotPreferences() {
        assertNotEquals(VoiceIntent.SET_ROUTE_PREFS, VoiceCommands.parse("take me to red 53", null).intent)
        assertNotEquals(VoiceIntent.SET_ROUTE_PREFS, VoiceCommands.parse("du-mă la pârtia neagră", null, Speech.RO).intent)
    }

    @Test
    fun appliedToPreferences() {
        val p = RoutePreferences.BEGINNER.with(choices("prefer red over black"))
        assertEquals(RoutePreferences(red = SlopeChoice.ALLOW, black = SlopeChoice.PREFER_AVOID), p)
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
}
