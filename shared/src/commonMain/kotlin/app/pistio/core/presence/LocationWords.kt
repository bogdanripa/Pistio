package app.pistio.core.presence

import app.pistio.core.i18n.Speech

/**
 * The card on the map while Pistio may not use location: nothing is asked at launch, so this says what location is
 * for and has the button that asks. There is no START without location, so that button is the card's big one and says
 * so; Explore comes under it (Bogdan, 28 Dec 2026). Shared so both apps say the same.
 *
 * [blocked]: the phone no longer shows its question (refused before), only its settings can change it.
 */
object LocationWords {
    fun title(sp: Speech, blocked: Boolean) = if (blocked) sp.texts.locationIsOffForPistio else sp.texts.whereAreYouSkiing
    fun why(sp: Speech) = sp.texts.withYourLocationTheMap
    fun turnOn(sp: Speech) = sp.texts.turnOnLocationCaps
    /** The button's second line: what for, and where it leads when that's the settings. */
    fun toStart(sp: Speech, blocked: Boolean) = if (blocked) sp.texts.turnOnLocationInSettings else sp.texts.turnOnLocationToStart
}
