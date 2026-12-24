package app.pistio.core

import app.pistio.core.i18n.Lang
import app.pistio.core.voice.VoiceDownload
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
        assertEquals(VoiceDownload.Wait.HEAR_PISTIO_FIRST, VoiceDownload.waitsFor(false, wifi = true, battery = 100))
        assertEquals(VoiceDownload.Wait.WIFI, VoiceDownload.waitsFor(true, wifi = false, battery = 100))
        assertEquals(VoiceDownload.Wait.BATTERY, VoiceDownload.waitsFor(true, wifi = true, battery = 70))
        assertEquals(VoiceDownload.Wait.BATTERY, VoiceDownload.waitsFor(true, wifi = true, battery = null))
        assertNull(VoiceDownload.waitsFor(true, wifi = true, battery = 71))
    }
}
