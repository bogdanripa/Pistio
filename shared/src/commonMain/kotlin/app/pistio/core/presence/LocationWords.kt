package app.pistio.core.presence

import app.pistio.core.i18n.Speech

/**
 * The card on the map while Pistio may not use location: nothing is asked at launch, so this says what location is
 * for and has the button that asks. Shared so both apps say the same.
 */
object LocationWords {
    fun title(sp: Speech) = sp.texts.whereAreYouSkiing
    fun why(sp: Speech) = sp.texts.withYourLocationTheMap
    fun findMe(sp: Speech) = sp.texts.findMe
    /** The phone no longer shows its question (refused before): only its settings can change it. */
    fun off(sp: Speech) = sp.texts.locationIsOffForPistio
    fun openSettings(sp: Speech) = sp.texts.openSettings
}
