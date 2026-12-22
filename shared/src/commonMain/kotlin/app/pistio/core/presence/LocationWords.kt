package app.pistio.core.presence

import app.pistio.core.i18n.Speech

/**
 * The card on the map while Pistio may not use location: nothing is asked at launch, so this says what location is
 * for and has the button that asks. Shared so both apps say the same.
 */
object LocationWords {
    fun title(sp: Speech) = sp.t("Where are you skiing?", "Unde schiezi?")
    fun why(sp: Speech) = sp.t("With your location, the map, the lifts and your friends open by themselves when you get to the slopes.",
        "Cu locația ta, harta, instalațiile și prietenii se deschid singure când ajungi pe pârtie.")
    fun findMe(sp: Speech) = sp.t("Find me", "Găsește-mă")
    /** The phone no longer shows its question (refused before): only its settings can change it. */
    fun off(sp: Speech) = sp.t("Location is off for Pistio.", "Locația e oprită pentru Pistio.")
    fun openSettings(sp: Speech) = sp.t("Open settings", "Deschide setările")
}
