package app.pistio.core

import app.pistio.core.i18n.Lang
import app.pistio.core.voice.PhoneVoice
import app.pistio.core.voice.PhoneVoices
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PhoneVoicesTest {
    private val daniel = PhoneVoice("daniel", "en-GB", 0, suggested = true)
    private val samantha = PhoneVoice("samantha", "en-US", 1)
    private val ava = PhoneVoice("ava", "en-US", 3)
    private val ioana = PhoneVoice("ioana", "ro-RO", 0)

    @Test
    fun aBetterVoiceWinsOverTheOneThePhoneSuggests() {
        assertEquals("ava", PhoneVoices.best(listOf(daniel, samantha, ava, ioana), Lang.EN, "GB")?.id)
        assertEquals("samantha", PhoneVoices.best(listOf(daniel, samantha, ioana), Lang.EN, "GB")?.id)
    }

    @Test
    fun amongEqualsTheOnePickedInThePhonesSettingsStays() {
        val picked = PhoneVoice("zz", "en-AU", 3, suggested = true)
        assertEquals("zz", PhoneVoices.best(listOf(ava, picked), Lang.EN, "US")?.id)
    }

    @Test
    fun amongEqualsThePhonesRegionThenAmerican() {
        val indian = PhoneVoice("a", "en-IN", 2)
        val british = PhoneVoice("b", "en-GB", 2)
        val american = PhoneVoice("c", "en_US", 2)
        assertEquals("b", PhoneVoices.best(listOf(indian, british, american), Lang.EN, "gb")?.id)
        assertEquals("c", PhoneVoices.best(listOf(indian, british, american), Lang.EN, "RO")?.id)
    }

    @Test
    fun neverAVoiceThatNeedsSignal() {
        val online = PhoneVoice("online", "ro-RO", 5, offline = false)
        assertEquals("ioana", PhoneVoices.best(listOf(online, ioana), Lang.RO, "RO")?.id)
        assertNull(PhoneVoices.best(listOf(online, ava), Lang.RO, "RO"))
    }
}
