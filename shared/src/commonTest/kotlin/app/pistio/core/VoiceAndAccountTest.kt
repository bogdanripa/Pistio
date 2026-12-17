package app.pistio.core

import app.pistio.core.account.GoogleIdToken
import app.pistio.core.voice.VoiceCommands
import app.pistio.core.voice.VoiceIntent
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceAndAccountTest {
    private val map = SampleResort.map()

    @Test
    fun navigateBySlopeNumberInEnglishAndRomanian() {
        val en = VoiceCommands.parse("Let's go to slope 12", map)
        assertEquals(VoiceIntent.NAVIGATE, en.intent)
        assertEquals("12", en.way?.ref)
        assertEquals("Navigating to blue 12.", en.reply)
        assertEquals("Blue 12", en.destinationName)

        val ro = VoiceCommands.parse("du-mă la pârtia 53", map)
        assertEquals("53", ro.way?.ref)

        val words = VoiceCommands.parse("take me to slope fourteen", map)
        assertEquals("14", words.way?.ref)
    }

    @Test
    fun navigateToLiftByNameAndToItsTop() {
        val lift = VoiceCommands.parse("take me to the Fortini chair", map)
        assertEquals("Fortini", lift.way?.name)
        assertEquals(lift.way?.geometry?.first(), lift.destination)

        val top = VoiceCommands.parse("go to the top of Ursul", map)
        assertEquals("Ursul", top.way?.name)
        assertEquals(top.way?.geometry?.last(), top.destination)
        assertTrue(top.reply.contains("the top of"))
    }

    @Test
    fun meetingPointsAndMisses() {
        val poi = VoiceCommands.parse("navigate to Cabana", map)
        assertEquals("Cabana", poi.destinationName)
        val miss = VoiceCommands.parse("let's go to slope 99", map)
        assertNull(miss.destination)
        assertEquals("I couldn't find slope 99.", miss.reply)
    }

    @Test
    fun controlCommands() {
        assertEquals(VoiceIntent.STOP_NAVIGATION, VoiceCommands.parse("stop navigation", map).intent)
        assertEquals(VoiceIntent.STOP_RECORDING, VoiceCommands.parse("stop recording", map).intent)
        assertEquals(VoiceIntent.START_RECORDING, VoiceCommands.parse("start recording", map).intent)
        assertEquals(VoiceIntent.REPEAT, VoiceCommands.parse("what's next?", map).intent)
        assertEquals(VoiceIntent.ETA, VoiceCommands.parse("how long", map).intent)
        assertEquals(VoiceIntent.MUTE, VoiceCommands.parse("be quiet", map).intent)
        assertEquals(VoiceIntent.UNMUTE, VoiceCommands.parse("unmute", map).intent)
        assertEquals(VoiceIntent.UNKNOWN, VoiceCommands.parse("hello there", map).intent)
    }

    @Test
    fun googleIdTokenClaims() {
        fun b64(s: String) = Base64.UrlSafe.encode(s.encodeToByteArray()).trimEnd('=')
        val token = b64("""{"alg":"RS256"}""") + "." +
            b64("""{"sub":"1234567890","email":"ana@example.com","name":"Ana Pop","aud":"web-client","picture":"https://x/p.png"}""") + ".sig"
        val a = GoogleIdToken.account(token, 1.0)!!
        assertEquals("google:1234567890", a.userId)
        assertEquals("Ana", a.firstName)
        assertEquals("web-client", GoogleIdToken.audience(token))
        assertNull(GoogleIdToken.account("not-a-token", 1.0))
    }
}
