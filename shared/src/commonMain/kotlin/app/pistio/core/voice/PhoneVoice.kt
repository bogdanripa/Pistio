package app.pistio.core.voice

import app.pistio.core.i18n.Lang

/**
 * A voice the phone itself can speak with. [level]: higher sounds better, on the phone's own scale (only compared
 * with voices of the same phone). [offline]: works with no signal and is already on the phone. [suggested]: the one
 * the phone would use if asked for the language only, which on Android is also the one picked in its settings.
 */
data class PhoneVoice(val id: String, val locale: String, val level: Int, val offline: Boolean = true, val suggested: Boolean = false)

/**
 * Which of the phone's voices reads the guidance. Asked for a language only, a phone may answer with its most basic
 * voice while a better one is installed, so Pistio looks at all of them.
 */
object PhoneVoices {
    /** The best voice for [lang] that works with no signal; null when the phone has none. [region]: the phone's, "GB". */
    fun best(voices: List<PhoneVoice>, lang: Lang, region: String?): PhoneVoice? =
        voices.filter { it.offline && language(it.locale) == lang.tag }
            .sortedWith(
                compareByDescending<PhoneVoice> { it.level }
                    .thenByDescending { it.suggested }
                    .thenByDescending { regionOf(it.locale) == region?.uppercase() }
                    // Accents most people are used to, before Indian, Irish or South African English.
                    .thenByDescending { regionOf(it.locale) == "US" }
                    .thenByDescending { regionOf(it.locale) == "GB" }
                    .thenBy { it.id },
            )
            .firstOrNull()

    private fun parts(locale: String) = locale.replace('_', '-').split('-')
    private fun language(locale: String) = parts(locale).first().lowercase()
    private fun regionOf(locale: String) = parts(locale).drop(1).firstOrNull { it.length == 2 }?.uppercase()
}
