package app.pistio.core.presence

import app.pistio.core.Coordinate
import app.pistio.core.map.ResortMap
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Starts the ski day by itself, and ends one it started: every decision, for both phones. No location requests are
 * needed for it until the skier gets to a lift:
 *
 * 1. [atCheck]: at a ski area, small geofences around the lift bases ([LiftBases]) are wanted. In the evening already,
 *    for the next morning: a phone may not run the app overnight (iPhones often don't), and geofences need no running app.
 * 2. [arm]: the map is there: these fences. The phone puts them up.
 * 3. [fence]: got to a lift base or left it: a short precise look (a "burst"), unless it's not the time.
 * 4. [burstFix]: a lift ride or a run ([SkiStartDetector]) starts the day: [started].
 *
 * The phones do the rest: geofences, GPS, notifications, recording. What has to outlive the app being closed is
 * handed to [save] as text on each change, and comes back as `saved` at the next launch. Not thread-safe: main
 * thread only.
 */
class AutoStart(saved: String?, private val save: (String) -> Unit) {

    /** What the phone knows now. [enabled]: the setting is on and the permissions are there. [day] is yyyy-mm-dd, local. */
    data class Moment(
        /** Epoch seconds. */
        val time: Double,
        val day: String,
        val hour: Int,
        val enabled: Boolean,
        val recording: Boolean,
        /** The day of "Not today" or Undo ([PresenceMemory.quietDay]). */
        val quietDay: String?,
    )

    @Serializable
    data class Fence(val id: String, val center: Coordinate)

    @Serializable
    private data class State(
        /** The day that last started by itself: once a day only. */
        val startedDay: String? = null,
        /** When it did (epoch s), for Undo in the app. Null once undone. */
        val startedAt: Double? = null,
        /** The ski area whose lifts are watched, and for which day. */
        val area: String? = null,
        val areaDay: String? = null,
        val fences: List<Fence> = emptyList(),
        /** The last burst (epoch s) per fence and direction. */
        val bursts: Map<String, Double> = emptyMap(),
    )

    enum class Action {
        NOTHING,
        /** Get the ski area's map, then call [arm]. */
        ARM,
        /** Take the lift fences down and end a burst. */
        DISARM,
        /** Left the ski area with a day that started by itself: stop and save it. */
        STOP_DAY,
    }

    /** Undo on the Ski screen, for a recording that started by itself. ASK: there's a real track to lose by now. */
    enum class Undo { HIDDEN, AT_ONCE, ASK }

    /** [reason] is for the log. [checkAtStart]: too early or too late now, so look again the next time it's just after [FIRST_HOUR]. */
    data class Step(val action: Action, val reason: String, val checkAtStart: Boolean = false)

    /** The fences to put up, or [why] there are none (for the log). */
    data class Arming(val fences: List<Fence>, val mainLifts: Int, val why: String?)

    /**
     * A burst that ended, for the log. [transition] is "enter" or "exit". [longestGap]: the most seconds without a
     * usable fix, from its start to its end (nearly all of it: the phone put the app to sleep).
     */
    data class Ended(val fence: String, val transition: String, val fixes: Int, val seconds: Int, val longestGap: Int)

    private class Burst(val fence: String, val transition: String, val since: Double) {
        val detector = SkiStartDetector()
        var fixes = 0
        /** The time of the last usable fix, and the longest wait for one so far. */
        var last = since
        var gap = 0.0
    }

    private var state: State = saved?.let { runCatching { json.decodeFromString(State.serializer(), it) }.getOrNull() } ?: State()
        set(v) {
            if (field == v) return
            field = v
            save(json.encodeToString(State.serializer(), v))
        }

    /** The ski area whose map is being fetched for [arm]. Not saved: a new launch asks again. */
    private var arming: String? = null
    private var burst: Burst? = null

    /** The ski area whose lift bases are watched. */
    val area: String? get() = state.area
    val fences: List<Fence> get() = state.fences
    val bursting: Boolean get() = burst != null

    /**
     * A burst that should have ended by [time]: the phone's own timer sleeps when the app does. Whatever wakes the app
     * ends it, or it would keep every other lift from being looked at.
     */
    fun overdue(time: Double): Boolean = burst?.let { time - it.since >= BURST_S } ?: false

    fun startedToday(day: String): Boolean = state.startedDay == day

    /** Why the day can't start by itself now, or null when it can. */
    fun blocked(now: Moment): String? = notToday(now) ?: if (now.hour !in FIRST_HOUR until LAST_HOUR) "hours" else null

    private fun notToday(now: Moment): String? = when {
        now.recording -> "recording"
        !now.enabled -> "off"
        state.startedDay == now.day -> "auto_started"
        now.quietDay == now.day -> "not_today"
        else -> null
    }

    /** The day the fences put up now are for: today, or tomorrow once today is over or has started by itself. */
    fun fencesDay(now: Moment): String =
        if (now.hour < LAST_HOUR && state.startedDay != now.day) now.day
        else runCatching { LocalDate.parse(now.day).plus(1, DateTimeUnit.DAY).toString() }.getOrDefault(now.day)

    /** Why the lifts can't be watched for [fencesDay], or null when they can. No fence starts a burst before its hours. */
    private fun unwatched(now: Moment): String? = when {
        now.recording -> "recording"
        !now.enabled -> "off"
        fencesDay(now) == now.day && now.quietDay == now.day -> "not_today"
        else -> null
    }

    /** After each check of where the skier is. */
    fun atCheck(d: PresenceDecision, now: Moment): Step {
        if (now.recording && state.startedDay == now.day && d.zone == PresenceZone.FAR) return Step(Action.STOP_DAY, "left_area")
        val resort = d.resort?.takeIf { d.zone == PresenceZone.AT_RESORT }
        val why = unwatched(now) ?: if (resort == null) "left_area" else null
        val again = resort != null && lookAgainAtStart(now)
        if (why != null || resort == null) {
            val on = state.area != null || arming != null || burst != null
            return Step(if (on) Action.DISARM else Action.NOTHING, why ?: "", checkAtStart = again)
        }
        val armed = state.area == resort.id && state.areaDay == fencesDay(now)
        if (armed || arming == resort.id) return Step(Action.NOTHING, "", checkAtStart = again)
        arming = resort.id
        return Step(Action.ARM, "", checkAtStart = again)
    }

    /**
     * At a ski area outside skiing hours: whether the next morning needs a check of its own. In the evening it does whatever
     * today was (skied, "Not today"): tomorrow is another day. The fences are up by then if the map was there; this is
     * the second chance, when the phone allows it.
     */
    private fun lookAgainAtStart(now: Moment): Boolean =
        if (now.hour < FIRST_HOUR) notToday(now) == null else now.hour >= LAST_HOUR && now.enabled && !now.recording

    /**
     * The map [atCheck] asked for ([map] null: it couldn't be had, and the next check asks again). Up to [max] fences
     * around the lift bases, nearest [near] first. Null when they're no longer wanted: the skier left meanwhile.
     */
    fun arm(area: String, map: ResortMap?, near: Coordinate, max: Int, now: Moment): Arming? {
        if (arming != area) return null
        arming = null
        val why = unwatched(now) ?: if (map == null) "no_map" else null
        if (why != null || map == null) return Arming(emptyList(), 0, why)
        val bases = LiftBases.of(map, near, max)
        val fences = bases.map { Fence(it.id, it.center) }
        state = state.copy(area = area, areaDay = fencesDay(now), fences = fences, bursts = emptyMap())
        return Arming(fences, bases.count { it.main }, if (fences.isEmpty()) "no_lifts" else null)
    }

    /** No fences any more (taken down, or the phone lost them). The ski area they were in, or null if there were none. */
    fun disarm(): String? {
        val was = state.area
        arming = null
        state = state.copy(area = null, areaDay = null, fences = emptyList())
        return was
    }

    /** At launch, or when one of them fired for nothing: why the fences should go, or null to keep them. */
    fun stale(now: Moment): String? = when {
        state.area == null -> null
        state.areaDay != fencesDay(now) -> "stale_day"
        else -> unwatched(now)
    }

    /**
     * Got to ([entered]) or left a lift base. Null: a burst starts now. Otherwise why not, for the log; the fences are
     * no use any more when [stale] says so.
     *
     * The same fence and direction again within [COOLDOWN_S] is its edge flapping. Arriving at a lift and riding away
     * from it are different: after a long queue, riding up still counts.
     */
    fun fence(id: String, entered: Boolean, now: Moment): String? {
        blocked(now)?.let { return it }
        if (state.fences.none { it.id == id }) return "unknown"
        if (burst != null) return "running"
        val transition = if (entered) "enter" else "exit"
        val key = "$id|$transition"
        state.bursts[key]?.let { if (now.time - it < COOLDOWN_S) return "cooldown" }
        state = state.copy(bursts = state.bursts + (key to now.time))
        burst = Burst(id, transition, now.time)
        return null
    }

    /**
     * A precise fix during a burst. LIFT or RUN: the skier is skiing. The accuracies are in metres, negative when the
     * phone has none; poor fixes and ones from before the burst are left out.
     */
    fun burstFix(s: PresenceSample, accuracy: Double, altitudeAccuracy: Double): SkiStartDetector.Sign {
        val b = burst ?: return SkiStartDetector.Sign.NONE
        // A fix from long after its time (the app slept meanwhile) could make a drive up the road look like a lift.
        if (accuracy < 0 || accuracy > MAX_ACCURACY_M || s.time < b.since - 60 || s.time > b.since + BURST_S + 60) return SkiStartDetector.Sign.NONE
        b.fixes++
        b.gap = maxOf(b.gap, s.time - b.last)
        b.last = maxOf(b.last, s.time)
        val height = altitudeAccuracy >= 0 && altitudeAccuracy < MAX_ALTITUDE_ACCURACY_M
        return b.detector.add(if (height) s else s.copy(altitude = null))
    }

    /** The burst is over: a lift ride or a run, its time, or something else. Null if none was running. */
    fun endBurst(time: Double): Ended? {
        val b = burst ?: return null
        burst = null
        return Ended(b.fence, b.transition, b.fixes, (time - b.since).toInt(), maxOf(b.gap, time - b.last).toInt())
    }

    /** The day started by itself (or the phone wouldn't let it): no second try today. */
    fun started(day: String) { state = state.copy(startedDay = day) }

    /** The day started by itself at [time] (epoch s), and is being recorded. */
    fun started(day: String, time: Double) { state = state.copy(startedDay = day, startedAt = time) }

    /** The day that started by itself was stopped ([Action.STOP_DAY]): back at a ski area today, it may start again. */
    fun stopped() { state = state.copy(startedDay = null, startedAt = null) }

    /** Undone, in the app or from the notification: nothing left to undo. */
    fun undone() { state = state.copy(startedAt = null) }

    /**
     * Whether the recording on screen can be undone at [now]. [since]: its first point (null: none yet). One started by
     * hand later the same day is somebody's choice, so not that one.
     */
    fun undo(now: Double, since: Double?): Undo {
        val at = state.startedAt ?: return Undo.HIDDEN
        val ours = since == null || since - at in -60.0..FIRST_POINT_S
        return when {
            !ours || now - at !in -60.0..<UNDO_S -> Undo.HIDDEN
            now - at < UNDO_ASK_S -> Undo.AT_ONCE
            else -> Undo.ASK
        }
    }

    /** Debug hooks and tests: a fence to fire by hand, with no cooldown. */
    fun debugFence(id: String, center: Coordinate) {
        state = state.copy(fences = state.fences.filter { it.id != id } + Fence(id, center), bursts = emptyMap())
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** The day may start by itself from this hour until [LAST_HOUR] (local time). */
        const val FIRST_HOUR = 7
        const val LAST_HOUR = 15
        const val COOLDOWN_S = 10 * 60.0
        /** A burst ends after this long with no lift ride or run. */
        const val BURST_S = 5 * 60.0
        const val MAX_ACCURACY_M = 50.0
        /** The Ski screen offers Undo this long, and asks first after [UNDO_ASK_S]. */
        const val UNDO_S = 30 * 60.0
        const val UNDO_ASK_S = 5 * 60.0
        /** A recording's first point comes at most this long after it starts. */
        private const val FIRST_POINT_S = 3 * 60.0
        const val MAX_ALTITUDE_ACCURACY_M = 30.0
    }
}
