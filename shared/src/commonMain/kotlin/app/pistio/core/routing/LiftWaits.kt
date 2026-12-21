package app.pistio.core.routing

import app.pistio.core.map.LiftType
import app.pistio.core.map.MapWay
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.max

/** Where a lift's expected wait comes from, best first. */
enum class WaitSource(val key: String) {
    /** Skiers measured it there in the last few minutes, and you'll be there soon. */
    LIVE("live"),
    /** What it usually is at that lift at the time you'll get there (same half hour, weekday or weekend). */
    USUAL("usual"),
    /** Your own measured waits at this very lift around that time of day. */
    OWN("own"),
    /** Your own usual dead time at this kind of lift. */
    PERSONAL("personal"),
    /** The lift type's default. */
    DEFAULT("default"),
}

/** The wait expected at a lift's bottom station: [seconds] incl. getting on, and the arrival time it is for. */
data class LiftWait(val seconds: Double, val source: WaitSource, val at: Double)

/**
 * How long a lift costs before and after the ride. There is always some dead time at the bottom (walk in,
 * a short line, the chair or cabin) even when nobody has reported a queue; a reported or measured queue
 * replaces it when longer, rather than adding to it.
 *
 * Queues depend on the time of day, so the wait is for when you'll *reach* the lift: a live wait counts fully
 * only when it is fresh and the lift is close, fading into the usual wait for that half hour as either grows.
 */
object LiftWaits {
    /** Getting off at the top and clear of the station (s). */
    const val UNLOAD = 30.0
    /** From the front of the line to sitting on the lift (s). */
    const val LOADING = 60.0
    /** A live wait's weight reaches zero when its age plus the time to get there reaches this (s). */
    const val LIVE_HORIZON = 40 * 60.0

    /** The lift type's default, moved toward this skier's own measured waits ([SkierProfile.liftDeadTime]). */
    fun typical(t: LiftType, profile: SkierProfile): Double = profile.liftDeadTime[t.osmValue] ?: t.boardingTime

    /** Expected wait at [way]'s bottom station (s) for a skier setting off now. */
    fun deadTime(way: MapWay, t: LiftType, profile: SkierProfile, conditions: RoutingConditions): Double =
        estimate(way, t, profile, conditions, 0.0).seconds

    /**
     * Expected wait at [way]'s bottom station for a skier reaching it [elapsed] seconds after
     * [RoutingConditions.departAt]: live (fading with age and distance) → usual for that half hour →
     * your own waits at this lift around then ([own]) → your own usual at this lift type → the type's default.
     */
    fun estimate(way: MapWay, t: LiftType, profile: SkierProfile, conditions: RoutingConditions, elapsed: Double): LiftWait {
        val arrival = conditions.departAt + elapsed
        val base = typical(t, profile)
        val baseSource = if (t.osmValue in profile.liftDeadTime) WaitSource.PERSONAL else WaitSource.DEFAULT
        // Today's forecast for that half hour (the usual wait × how busy today is) beats the plain usual wait.
        val usual = if (conditions.forecastWaits[way.id].isNullOrEmpty() && conditions.typicalWaits[way.id].isNullOrEmpty()) null
        else slotKey(arrival, conditions.zone).let { k -> conditions.forecastWaits[way.id]?.get(k) ?: conditions.typicalWaits[way.id]?.get(k) }
        val mine = if (usual == null) own(way.id, profile, arrival, conditions.zone) else null
        val fallback = when {
            usual != null -> LiftWait(max(base, usual + LOADING), WaitSource.USUAL, arrival)
            mine != null -> LiftWait(base * (1 - mine.second) + (mine.first + LOADING) * mine.second, WaitSource.OWN, arrival)
            else -> LiftWait(base, baseSource, arrival)
        }
        val q = conditions.queueDelay[way.id] ?: return fallback
        if (way.id !in conditions.liveQueues) {
            // A report, not a measurement: replaces the guess when longer (as it always has).
            return if (q + LOADING > fallback.seconds) fallback.copy(seconds = q + LOADING) else fallback
        }
        val age = conditions.liveWaitAt[way.id]?.let { max(0.0, conditions.now - it) } ?: 0.0
        val w = (1 - (age + elapsed) / LIVE_HORIZON).coerceIn(0.0, 1.0)
        if (w <= 0) return fallback
        val live = max(base, q + LOADING)
        val blended = live * w + fallback.seconds * (1 - w)
        return LiftWait(blended, if (w >= 0.5) WaitSource.LIVE else fallback.source, arrival)
    }

    /** Your own waits count within this many half hours of the arrival's (one: 10:30 uses 10:00–11:29). */
    const val OWN_SLOT_REACH = 1
    /** Your own waits at a lift weigh half against the default with this many samples (like [PaceBook.LIFT_HALF_WEIGHT]). */
    const val OWN_HALF_WEIGHT = 3.0

    /**
     * Your own measured wait at [liftId] around [arrival]'s half hour: the median of your queues there within
     * [OWN_SLOT_REACH] half hours, and how far to trust it (samples / (samples + [OWN_HALF_WEIGHT])); null without any.
     */
    fun own(liftId: String, profile: SkierProfile, arrival: Double, zone: TimeZone): Pair<Double, Double>? {
        val log = profile.liftWaitLog[liftId] ?: return null
        val slot = slot(arrival, zone).second
        val near = log.filter { kotlin.math.abs(it.slot - slot) <= OWN_SLOT_REACH }.map { it.wait }
        val m = app.pistio.core.Median.of(near) ?: return null
        return m to near.size / (near.size + OWN_HALF_WEIGHT)
    }

    /** "we-21": weekday ("wd") or weekend ("we") and the local half hour (0–47) of [epoch]. */
    fun slotKey(epoch: Double, zone: TimeZone): String {
        val (day, slot) = slot(epoch, zone)
        return "$day-$slot"
    }

    /** ("we", 21) for a Saturday 10:30–10:59 local time. */
    fun slot(epoch: Double, zone: TimeZone): Pair<String, Int> {
        val t = Instant.fromEpochMilliseconds((epoch * 1000).toLong()).toLocalDateTime(zone)
        val weekend = t.dayOfWeek == DayOfWeek.SATURDAY || t.dayOfWeek == DayOfWeek.SUNDAY
        return (if (weekend) "we" else "wd") to t.hour * 2 + (if (t.minute >= 30) 1 else 0)
    }

    /** "11:00" / "11:30": the start of the half hour [epoch] falls in. */
    fun slotClock(epoch: Double, zone: TimeZone): String {
        val s = slot(epoch, zone).second
        return "${(s / 2).toString().padStart(2, '0')}:${if (s % 2 == 1) "30" else "00"}"
    }
}
