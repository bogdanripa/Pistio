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
    /** Waiting for the group ("where is everyone?"). */
    val groupWaiting: Boolean = false,
    val groupHere: Int = 0,
    val groupTotal: Int = 0,
    /** Seconds until everyone is together; null when unknown (someone silent or stuck). */
    val groupTogetherIn: Double? = null,
    /** The most pressing problem, short ("Ioana: stopped 6 min"), or null. */
    val groupConcern: String? = null,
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
    /** Watch → phone: "STOP_NAVIGATION", "START_RECORDING", "STOP_RECORDING", "REPEAT", "GROUP_START", "GROUP_STOP". */
    const val ACTION = "/pistio/action"
}

/** Compact group status for watches, from a regroup summary. */
object WatchGroup {
    fun concern(summary: app.pistio.core.group.RegroupSummary): String? {
        val m = summary.members.filter { it.concern }.maxByOrNull { it.idleFor } ?: return null
        val mins = kotlin.math.max(1, (m.idleFor / 60).toInt())
        return when (m.status) {
            app.pistio.core.group.RegroupStatus.STOPPED -> "${m.name}: stopped $mins min"
            app.pistio.core.group.RegroupStatus.NO_SIGNAL -> "${m.name}: no signal $mins min"
            app.pistio.core.group.RegroupStatus.CANT_REACH -> "${m.name}: can't get here"
            else -> null
        }
    }
}
