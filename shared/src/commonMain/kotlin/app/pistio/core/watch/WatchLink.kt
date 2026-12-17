package app.pistio.core.watch

import app.pistio.core.guidance.Turn
import kotlinx.serialization.Serializable

/**
 * What the phone sends to the watch (Wear OS Data Layer / Apple WatchConnectivity), as JSON.
 * The watch is a companion: the phone does GPS, routing and speech; the watch shows the next
 * instruction, taps the wrist and takes voice requests. Field names are part of the protocol —
 * the watchOS app decodes the same JSON with Codable.
 */
@Serializable
data class WatchState(
    val signedIn: Boolean = false,
    val resort: String? = null,
    val navigating: Boolean = false,
    val destination: String? = null,
    /** Next instruction, compact ("Keep left · Red 53") and spoken form. */
    val nextShort: String? = null,
    val nextText: String? = null,
    val nextTurn: Turn? = null,
    val distanceToNext: Double? = null,
    val remainingSeconds: Double? = null,
    val offRoute: Boolean = false,
    val recording: Boolean = false,
    /** "SKIING", "LIFT", "STOPPED". */
    val activity: String? = null,
    val runs: Int = 0,
    val verticalMetres: Double = 0.0,
    val topSpeed: Double = 0.0,
    /** Last thing said, so the watch can show it and tap the wrist. */
    val lastAnnouncement: String? = null,
    /** Increases with every announcement; the watch vibrates when it changes. */
    val announcementId: Long = 0,
)

object WatchPaths {
    /** Phone → watch: current [WatchState] (Data Layer data item / application context). */
    const val STATE = "/pistio/state"
    /** Watch → phone: recognised speech text, handled like a phone voice command. */
    const val VOICE = "/pistio/voice"
    /** Watch → phone: "STOP_NAVIGATION", "START_RECORDING", "STOP_RECORDING", "REPEAT". */
    const val ACTION = "/pistio/action"
}
