package app.pistio.core.activity

import app.pistio.core.Coordinate
import app.pistio.core.i18n.Speech
import app.pistio.core.map.LiftKind
import app.pistio.core.map.ResortMap
import app.pistio.core.map.liftKind
import kotlin.math.roundToInt

/**
 * What the recording is doing right now, as every surface shows it: the live drawer, the Lock Screen Live
 * Activity, the Android notification and the watches. One value, worked out here from the live state
 * ([LiveActivityDetector], null while unknown) and the pause ([AutoPause]), so they can never disagree
 * (the drawer said "Skiing" while the Lock Screen said "Stopped").
 */
enum class LiveMode(
    /** The Live Activity's `activity` value. */
    val key: String,
) {
    /** Recording, not enough fresh fixes to tell yet. */
    STARTING("starting"),
    SKIING("skiing"),
    LIFT("lift"),
    /** Standing still, still recording (a short stop, a queue, just off a lift). */
    STOPPED("stopped"),
    /** Paused by hand or after standing still a while: nothing recorded until it resumes. */
    PAUSED("paused");

    /** The activity it stands for, for the friends' map and the watch protocol ("SKIING", "LIFT", "STOPPED"). */
    val activity: ActivityKind
        get() = when (this) {
            SKIING -> ActivityKind.SKIING
            LIFT -> ActivityKind.LIFT
            else -> ActivityKind.STOPPED
        }
}

/**
 * The live status words. "Recording · Skiing", "Recording · On Chairlift 56 Miramonti", "Recording · Stopped",
 * "Paused · resumes when you move", or "Recording · Starting…" while there isn't enough data to tell.
 */
object LiveStatus {
    /** The one live mode: a pause wins, then the live state. */
    fun mode(activity: ActivityKind?, pause: PauseReason?): LiveMode = when {
        pause != null -> LiveMode.PAUSED
        activity == null -> LiveMode.STARTING
        activity == ActivityKind.SKIING -> LiveMode.SKIING
        activity == ActivityKind.LIFT -> LiveMode.LIFT
        else -> LiveMode.STOPPED
    }

    /** Short label for the Lock Screen, the notification and the watch: "Skiing", "On a lift", "Stopped", "Paused". */
    fun label(mode: LiveMode, sp: Speech): String = when (mode) {
        LiveMode.STARTING -> sp.texts.starting
        LiveMode.SKIING -> sp.texts.youAreSkiing
        LiveMode.LIFT -> sp.texts.onALift
        LiveMode.STOPPED -> sp.texts.stopped
        LiveMode.PAUSED -> sp.texts.paused
    }

    /** [label] of the current state. */
    fun label(activity: ActivityKind?, pause: PauseReason?, sp: Speech): String = label(mode(activity, pause), sp)

    /** The drawer's status line, paused or not. */
    fun line(activity: ActivityKind?, pause: PauseReason?, map: ResortMap?, at: Coordinate?, sp: Speech): String =
        if (pause != null) paused(pause, sp) else line(activity, map, at, sp)

    /**
     * The closed drawer's status line, short enough for one line: "Skiing Red Sulinar", "Paused". The dot beside it says
     * it's recording; the longer [line] is there once the drawer is pulled up.
     */
    fun peek(activity: ActivityKind?, pause: PauseReason?, map: ResortMap?, at: Coordinate?, sp: Speech): String =
        if (pause != null) sp.texts.paused else what(activity, map, at, sp)

    /** The status line while recording (not paused). */
    fun line(activity: ActivityKind?, map: ResortMap?, at: Coordinate?, sp: Speech): String =
        sp.texts.recording + " · " + what(activity, map, at, sp)

    /** The status line while the recording is paused: "Paused · resumes when you move" (auto) or "Paused" (by hand). */
    fun paused(reason: PauseReason?, sp: Speech): String =
        if (reason == PauseReason.AUTO) sp.texts.pausedResumesWhenYouMove
        else sp.texts.paused

    /**
     * The kind of lift you're riding, for the icon next to "On Chairlift 56": null unless recording on a lift
     * that's on the map (paused, skiing, or on a lift we can't place shows no lift icon).
     */
    fun liftKind(activity: ActivityKind?, pause: PauseReason?, map: ResortMap?, at: Coordinate?): LiftKind? {
        if (pause != null || activity != ActivityKind.LIFT || map == null || at == null) return null
        return map.nearestWay(at, 50.0)?.liftKind
    }

    /**
     * A friend's lift, for their badge on the map: on a lift ([activity] from their own live state), the kind of
     * the lift they're next to on [map] (gondola, chair, cable car, drag), else a generic lift; null when they
     * aren't on one.
     */
    fun friendLiftKind(activity: ActivityKind, map: ResortMap?, at: Coordinate): LiftKind? {
        if (activity != ActivityKind.LIFT) return null
        return map?.nearestWay(at, 50.0)?.takeIf { it.isLift }?.liftKind ?: LiftKind.GENERIC
    }

    fun what(activity: ActivityKind?, map: ResortMap?, at: Coordinate?, sp: Speech): String {
        val near = if (map != null && at != null) map.nearestWay(at, 50.0) else null
        return when (activity) {
            null -> label(LiveMode.STARTING, sp)
            ActivityKind.LIFT -> near?.takeIf { it.isLift }?.let { sp.texts.on + sp.shortName(it) } ?: sp.texts.onALift
            ActivityKind.SKIING -> near?.takeIf { !it.isLift && it.isNamed }?.let { sp.texts.skiing + sp.shortName(it) }
                ?: sp.texts.imSkiing
            // Standing still while recording is a stop; "Paused" is only ever a real pause.
            ActivityKind.STOPPED -> if (map != null && at != null && map.nearestWay(at, 150.0) == null) sp.texts.inTheVillage
                else label(LiveMode.STOPPED, sp)
        }
    }

    /**
     * "▲ 2,100 m" ("▲ 2.100 m" in Romanian: each language's thousands separator), or null when there's no real altitude: some fixes (mock locations, a few phones before the
     * first good GPS lock) report exactly 0 m, and showing "▲ 0 m" on a mountain is just wrong.
     */
    fun altitude(metres: Double?, sp: Speech): String? = metres?.takeIf { it.isFinite() && kotlin.math.abs(it) >= 0.5 }?.let {
        val m = it.roundToInt()
        val s = if (m >= 1000) "${m / 1000}${sp.texts.thousandsSeparator}${(m % 1000).toString().padStart(3, '0')}" else "$m"
        "▲ $s m"
    }
}
