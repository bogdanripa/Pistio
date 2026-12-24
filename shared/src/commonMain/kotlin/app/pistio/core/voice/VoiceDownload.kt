package app.pistio.core.voice

/**
 * When Pistio's own voice may be downloaded (Bogdan, 24 Dec 2026): once the skier has heard Pistio speak, on Wi-Fi,
 * with more than 70% of battery. Until it's there the phone's own voice speaks.
 */
object VoiceDownload {
    const val BATTERY_ABOVE = 70

    enum class Wait { HEAR_PISTIO_FIRST, WIFI, BATTERY }

    /** What the download still waits for; null: go. [battery] in percent, null when the phone doesn't say. */
    fun waitsFor(heardPistio: Boolean, wifi: Boolean, battery: Int?): Wait? = when {
        !heardPistio -> Wait.HEAR_PISTIO_FIRST
        !wifi -> Wait.WIFI
        battery == null || battery <= BATTERY_ABOVE -> Wait.BATTERY
        else -> null
    }
}
