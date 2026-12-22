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
    /** Just replanned after a wrong turn: "Rerouting…" for a few seconds. */
    val rerouting: Boolean = false,
    /** What's left of the itinerary, current line first ("Take chairlift 5 Vigo", "Ski red 12 Busa del Vigo"); passed lines are gone. */
    val upcoming: List<String> = emptyList(),
    val recording: Boolean = false,
    /** The recording is paused (by hand or after standing still); [activity] is then "STOPPED". */
    val paused: Boolean = false,
    /** "SKIING", "LIFT", "STOPPED". */
    val activity: String? = null,
    /** The phone's live status word, as on its Lock Screen ("Skiing", "On a lift", "Stopped", "Paused"); see LiveStatus. */
    val status: String? = null,
    /** On a lift that's on the map: its kind's [app.pistio.core.map.LiftKind.key] ("gondola", "chair", …), for its icon; else null. */
    val lift: String? = null,
    val runs: Int = 0,
    val verticalMetres: Double = 0.0,
    /** Ski distance (SkiDayStats.downhillDistance), the phone's "Skied". */
    val skiedMetres: Double = 0.0,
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
    /** Following a friend's shared ride: "Following Bogdan → Rifugio Graffer" (or its "ended" line). */
    val following: String? = null,
    /** The app's language ("en", "ro"), so the watch speaks it too; null from older phones (then the watch's own). */
    val lang: String? = null,
    /** [lastAnnouncement] says the skier has arrived: the watch taps differently. */
    val arrived: Boolean = false,
)

object WatchPaths {
    /** Phone → watch: current [WatchState] (Data Layer data item / application context). */
    const val STATE = "/pistio/state"
    /** Watch → phone: recognised speech text, handled like a phone voice command. */
    const val VOICE = "/pistio/voice"
    /**
     * Watch → phone: "STOP_NAVIGATION", "START_RECORDING", "STOP_RECORDING", "PAUSE_RECORDING", "RESUME_RECORDING",
     * "REPEAT", "GROUP_START", "GROUP_STOP".
     */
    const val ACTION = "/pistio/action"
}

/** Compact group status for watches, from a regroup summary. */
object WatchGroup {
    fun concern(summary: app.pistio.core.group.RegroupSummary): String? = concern(summary, app.pistio.core.i18n.Lang.EN)

    fun concern(summary: app.pistio.core.group.RegroupSummary, lang: app.pistio.core.i18n.Lang): String? {
        val m = summary.members.filter { it.concern }.maxByOrNull { it.idleFor } ?: return null
        val mins = kotlin.math.max(1, (m.idleFor / 60).toInt())
        val ro = lang == app.pistio.core.i18n.Lang.RO
        return when (m.status) {
            app.pistio.core.group.RegroupStatus.STOPPED -> if (ro) "${m.name}: oprit de $mins min" else "${m.name}: stopped $mins min"
            app.pistio.core.group.RegroupStatus.LAST_SEEN -> if (ro) "${m.name}: ultima dată acum $mins min" else "${m.name}: last seen $mins min ago"
            app.pistio.core.group.RegroupStatus.CANT_REACH -> if (ro) "${m.name}: nu poate ajunge" else "${m.name}: can't get here"
            else -> null
        }
    }
}
