package app.pistio.core

import app.pistio.core.i18n.Lang
import app.pistio.core.voice.VoiceDownload
import app.pistio.core.voice.VoiceShape
import app.pistio.core.voice.VoiceText
import java.text.Normalizer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class VoiceTextTest {
    private fun prepare(t: String, lang: Lang) = VoiceText.prepare(Normalizer.normalize(t, Normalizer.Form.NFKD), lang)

    /** The expected texts come from the supertonic package itself (1.3.1). */
    @Test
    fun sameAsTheOriginal() {
        assertEquals("<ro>I\u0302n 200 de metri, fa\u0306 sta\u0302nga pe pa\u0302rtia ros\u0326ie 53, Lupului.</ro>",
            prepare("În 200 de metri, fă stânga pe pârtia roșie 53, Lupului", Lang.RO))
        assertEquals("<en>Take the Bruye\u0300res gondola - it's on your right.</en>",
            prepare("Take the Bruyères gondola – it’s on your right", Lang.EN))
        assertEquals("<en>You've joined \"N1\"!</en>", prepare(" You've joined “N1”!", Lang.EN))
    }

    @Test
    fun romanianQuotesAreQuotes() {
        assertEquals("<ro>Es\u0326ti la 2,5 km de \"Schatzi\" Ana.</ro>", prepare("Ești la 2,5 km de „Schatzi” / Ana", Lang.RO))
    }

    @Test
    fun lettersTheVoiceDoesntKnowAreLeftOut() {
        val table = IntArray(200) { -1 }.also { it['a'.code] = 7; it['b'.code] = 8 }
        assertContentEquals(longArrayOf(7, 8), VoiceText.ids("aXb\u4e00", table))
    }

    @Test
    fun downloadsOnlyAfterSpeakingOnWifiWithBattery() {
        assertEquals(VoiceDownload.Wait.HEAR_PISTIO_FIRST, VoiceDownload.waitsFor(4_000_000_000, false, wifi = true, battery = 100))
        assertEquals(VoiceDownload.Wait.WIFI, VoiceDownload.waitsFor(4_000_000_000, true, wifi = false, battery = 100))
        assertEquals(VoiceDownload.Wait.BATTERY, VoiceDownload.waitsFor(4_000_000_000, true, wifi = true, battery = 70))
        assertEquals(VoiceDownload.Wait.BATTERY, VoiceDownload.waitsFor(4_000_000_000, true, wifi = true, battery = null))
        assertEquals(VoiceDownload.Wait.PHONE_TOO_SMALL, VoiceDownload.waitsFor(3_000_000_000, true, wifi = true, battery = 100))
        assertNull(VoiceDownload.waitsFor(4_000_000_000, true, wifi = true, battery = 71))
    }

    private fun manifest(everyone: Boolean, names: List<String>, scheme: String = "https") = names.joinToString(",",
        """{"version":1,"everyone":$everyone,"files":[""", "]}") { """{"name":"$it","url":"$scheme://x/$it","bytes":5,"sha256":"${"a".repeat(64)}"}""" }
    private val names = listOf("duration.onnx", "text.onnx", "vector.onnx", "vocoder.onnx", "voice.bin", "letters.bin", "LICENSE.txt")

    @Test
    fun onlyAWholePackForThisBuild() {
        assertEquals(35, VoiceDownload.pack(manifest(true, names), testBuild = false)?.bytes)
        assertNull(VoiceDownload.pack(manifest(false, names), testBuild = false))
        assertEquals(1, VoiceDownload.pack(manifest(false, names), testBuild = true)?.version)
        assertNull(VoiceDownload.pack(manifest(true, names.drop(1)), testBuild = true))
        assertNull(VoiceDownload.pack(manifest(true, names.drop(1) + "../x"), testBuild = true))
        assertNull(VoiceDownload.pack(manifest(true, names, "http"), testBuild = true))
        assertNull(VoiceDownload.pack("<html>", testBuild = true))
    }

    @Test
    fun switchedOffOnlyByAClearWord() {
        assertEquals(true, VoiceDownload.off("""{"off":true}"""))
        for (t in listOf(manifest(true, names), manifest(false, names), "", "<html>", "[]", """{"off":false}""", """{"off":{}}"""))
            assertEquals(false, VoiceDownload.off(t), t)
        assertNull(VoiceDownload.pack("""{"off":true}""", testBuild = true))
    }

    @Test
    fun blocksCoverTheWholeSentence() {
        assertEquals(1, VoiceShape.blocks(0f))
        assertEquals(15, VoiceShape.blocks(1f)) // 44,100 / 3,072 = 14.4
    }

    @Test
    fun noiseIsNormalAndAlwaysTheSame() {
        val x = VoiceShape.noise(14_401)
        assertEquals(0.0, x.average(), 0.03)
        assertEquals(1.0, x.map { it * it.toDouble() }.average(), 0.05)
        assertContentEquals(x, VoiceShape.noise(14_401))
    }

    @Test
    fun silenceIsCutAndQuietSoundRaised() {
        // 0.4 s of near silence, 1 s of words, 0.5 s of near silence.
        val peaks = FloatArray(190) { if (it in 40 until 140) 0.34f else 0.001f }
        val cut = VoiceShape.cut(peaks)!!
        assertEquals(36, cut.from)
        assertEquals(150, cut.until)
        assertEquals(2.5f, cut.gain, 0.001f)
        // Loud from the first piece to the last: all of it stays, no quieter than it was.
        val loud = VoiceShape.cut(FloatArray(20) { 0.95f })!!
        assertEquals(listOf(0, 20), listOf(loud.from, loud.until))
        assertEquals(1f, loud.gain)
        assertNull(VoiceShape.cut(FloatArray(50)))
        assertNull(VoiceShape.cut(FloatArray(0)))
    }
}
