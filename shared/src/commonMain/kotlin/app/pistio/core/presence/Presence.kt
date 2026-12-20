package app.pistio.core.presence

import app.pistio.core.Coordinate
import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortInfo
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.serialization.Serializable
import kotlin.math.max

/**
 * Where the skier is relative to ski areas, which decides how hard the phone looks for them:
 * far away, a fix now and then; near a resort, every few minutes; skiing, continuous GPS.
 */
enum class PresenceZone { FAR, NEAR, AT_RESORT }

/** How often, and how precisely, to ask for location. The platform maps this to its own APIs. */
enum class LocationMode(val intervalSeconds: Long, val precise: Boolean) {
    /** Home, or anywhere far from skiing: a coarse fix a few times a day (plus OS geofences). */
    OCCASIONAL(6 * 3600, false),
    /** Within driving distance of a resort, or at one overnight. */
    NEAR(15 * 60, false),
    /** At a resort in skiing hours: watch for the day starting. */
    WATCHFUL(5 * 60, false),
    /** Recording a ski day: continuous GPS. */
    RECORDING(1, true),
}

/** One location fix as seen by the presence check (times in epoch seconds). */
@Serializable
data class PresenceSample(
    val time: Double,
    val coordinate: Coordinate,
    val altitude: Double? = null,
    /** m/s, if the OS reported it. */
    val speed: Double? = null,
)

/** What the check remembers between runs. Kept small: it's stored on the device only. */
@Serializable
data class PresenceMemory(
    val last: PresenceSample? = null,
    /** Where the phone spent the night (hotel, chalet): leaving it in the morning means the day is starting. */
    val overnight: Coordinate? = null,
    val overnightDay: String? = null,
    /** Day (yyyy-mm-dd, local) of the last start reminder, so it's sent once a day at most. */
    val nudgedDay: String? = null,
    /** "Not skiing today" was tapped. */
    val quietDay: String? = null,
    val finishNudgedDay: String? = null,
    /** Stationary since (epoch s), while recording late in the day. */
    val stillSince: Double? = null,
    /** The last ski area we said "Welcome to …" for, and when (yyyy-mm-dd). */
    val welcomedResort: String? = null,
    val welcomedDay: String? = null,
)

/**
 * START: "Start recording?" (may also be the welcome). WELCOME: arrived outside skiing hours. FINISH: end of day.
 * FRIENDS: right after a welcome, "Bogdan is also skiing here" (a second notification; opens the map on them).
 */
enum class NudgeKind { START, WELCOME, FINISH, FRIENDS }

data class Nudge(val kind: NudgeKind, val resortId: String?, val title: String, val text: String)

data class PresenceDecision(
    val zone: PresenceZone,
    val resort: ResortInfo?,
    val mode: LocationMode,
    val nudge: Nudge?,
    val memory: PresenceMemory,
) {
    /** [zone] for Swift, where `zone` clashes with NSObject's. */
    val place: PresenceZone get() = zone
}

/**
 * Decides, from one location fix, how often to look again and whether to remind the skier to
 * start (or finish) recording. Pure logic; platforms feed it fixes from background location
 * (Android: geofences + periodic work; iOS: significant-change and region monitoring).
 *
 * A start reminder needs all of: at a ski area, skiing hours, not recording, not already reminded
 * or told "not today", and a sign the day has begun: the phone left where it spent the night,
 * is moving, has climbed, or just arrived at the ski area.
 */
class PresencePolicy(
    private val resorts: List<ResortInfo>,
    private val config: Config = Config(),
) {
    /** For Swift, which can't use default arguments. */
    constructor(resorts: List<ResortInfo>) : this(resorts, Config())

    data class Config(
        /** Within this distance (m) of a ski area's box counts as "at the resort". */
        val atResortMargin: Double = 1_500.0,
        /** Within this distance counts as near (a drive away). */
        val nearDistance: Double = 40_000.0,
        val dayStartsHour: Int = 7,
        val lastStartReminderHour: Int = 15,
        /** No "Welcome to …" after this hour (arrivals late at night get it next morning). */
        val lastWelcomeHour: Int = 21,
        /** Back at the same ski area after this many days is a new trip, and a new welcome. */
        val tripGapDays: Int = 14,
        val finishAfterHour: Int = 16,
        /** Leaving the overnight spot by this much means heading out. */
        val leftBase: Double = 300.0,
        val movingSpeed: Double = 2.0,
        val climbed: Double = 80.0,
        /** Still for this long (s) late in the day while recording: offer to finish. */
        val stillForFinish: Double = 25 * 60.0,
        val stillRadius: Double = 150.0,
    )

    /** Metres from [c] to the resort's box (0 inside). */
    fun distanceTo(r: ResortInfo, c: Coordinate): Double {
        val b = r.box
        val lat = c.latitude.coerceIn(b.minLatitude, b.maxLatitude)
        val lon = c.longitude.coerceIn(b.minLongitude, b.maxLongitude)
        return c.distanceTo(Coordinate(lat, lon))
    }

    fun zoneOf(c: Coordinate): Pair<PresenceZone, ResortInfo?> {
        val nearest = resorts.minByOrNull { distanceTo(it, c) } ?: return PresenceZone.FAR to null
        val d = distanceTo(nearest, c)
        return when {
            d <= config.atResortMargin -> PresenceZone.AT_RESORT to nearest
            d <= config.nearDistance -> PresenceZone.NEAR to nearest
            else -> PresenceZone.FAR to null
        }
    }

    /**
     * [localHour] and [localDay] (yyyy-mm-dd) are the skier's local time at [sample]; the platform knows
     * the time zone. [remindersOn] is the user's setting; with it off, only the location mode is decided.
     */
    fun decide(
        sample: PresenceSample,
        memory: PresenceMemory,
        isRecording: Boolean,
        localHour: Int,
        localDay: String,
        speech: Speech = Speech.EN,
        remindersOn: Boolean = true,
    ): PresenceDecision {
        val (zone, resort) = zoneOf(sample.coordinate)
        val prev = memory.last
        var mem = memory.copy(last = sample)
        // The night's spot: the latest fix between midnight and 5 am.
        if (localHour in 0..4) mem = mem.copy(overnight = sample.coordinate, overnightDay = localDay)

        val skiingHours = localHour in config.dayStartsHour until config.finishAfterHour + 2
        val mode = when {
            isRecording -> LocationMode.RECORDING
            zone == PresenceZone.AT_RESORT && skiingHours -> LocationMode.WATCHFUL
            zone != PresenceZone.FAR -> LocationMode.NEAR
            else -> LocationMode.OCCASIONAL
        }

        var nudge: Nudge? = null
        if (remindersOn && isRecording) {
            // Late in the day and not moving (back at the hotel, in the bar): offer to finish.
            val still = prev != null && prev.coordinate.distanceTo(sample.coordinate) <= config.stillRadius
            val since = if (still) (mem.stillSince ?: prev!!.time) else null
            mem = mem.copy(stillSince = since)
            val left = zone == PresenceZone.FAR
            if (localHour >= config.finishAfterHour && mem.finishNudgedDay != localDay &&
                (left || (since != null && sample.time - since >= config.stillForFinish))
            ) {
                nudge = Nudge(NudgeKind.FINISH, resort?.id,
                    speech.t("Still recording your ski day", "Încă se înregistrează ziua de schi"),
                    speech.t("Looks like you've stopped for the day. Finish and save it?",
                        "Se pare că ai terminat pe azi. Închei și salvezi ziua?"))
                mem = mem.copy(finishNudgedDay = localDay)
            }
        } else {
            mem = mem.copy(stillSince = null)
        }

        // "Welcome to Madonna di Campiglio": once per trip (not again within two weeks), at a civil hour.
        val newTrip = resort != null && (mem.welcomedResort != resort.id || daysBetween(mem.welcomedDay, localDay) > config.tripGapDays)
        if (remindersOn && !isRecording && mem.quietDay != localDay && zone == PresenceZone.AT_RESORT && resort != null && newTrip &&
            localHour in config.dayStartsHour..config.lastWelcomeHour) {
            val canStart = localHour < config.lastStartReminderHour
            val title = speech.t("Welcome to ${resort.name}", "Bun venit la ${resort.name}")
            nudge = if (canStart) {
                Nudge(NudgeKind.START, resort.id, title, speech.t(
                    "Have a great day on the slopes. Start recording your runs?",
                    "Să ai o zi grozavă pe pârtie. Pornești înregistrarea?"))
            } else {
                Nudge(NudgeKind.WELCOME, resort.id, title, speech.t(
                    "Tap to get the piste map, huts and your crew ready for the trip.",
                    "Atinge ca să pregătești harta pârtiilor, cabanele și gașca pentru tură."))
            }
            mem = mem.copy(welcomedResort = resort.id, welcomedDay = localDay, nudgedDay = if (canStart) localDay else mem.nudgedDay)
        }

        if (nudge == null && remindersOn && !isRecording && zone == PresenceZone.AT_RESORT && resort != null &&
            localHour in config.dayStartsHour until config.lastStartReminderHour &&
            mem.nudgedDay != localDay && mem.quietDay != localDay
        ) {
            val base = mem.overnight?.takeIf { mem.overnightDay == localDay }
            val leftBase = base != null && base.distanceTo(sample.coordinate) >= config.leftBase
            val moving = (sample.speed ?: 0.0) >= config.movingSpeed
            val climbed = prev != null && sample.altitude != null && prev.altitude != null &&
                sample.altitude - prev.altitude >= config.climbed && sample.time - prev.time < 3 * 3600
            val arrived = prev != null && zoneOf(prev.coordinate).first != PresenceZone.AT_RESORT
            if (leftBase || moving || climbed || arrived) {
                nudge = Nudge(NudgeKind.START, resort.id,
                    speech.t("Skiing at ${resort.name}?", "Schiezi la ${resort.name}?"),
                    speech.t("Start recording your day so your runs, friends and directions work.",
                        "Pornește înregistrarea zilei, ca să ai coborârile, prietenii și indicațiile."))
                mem = mem.copy(nudgedDay = localDay)
            }
        }
        return PresenceDecision(zone, resort, mode, nudge, mem)
    }

    private fun daysBetween(a: String?, b: String): Int =
        a?.let { runCatching { LocalDate.parse(it).daysUntil(LocalDate.parse(b)) }.getOrNull() } ?: Int.MAX_VALUE

    /** "Not skiing today" from the reminder. */
    fun quietToday(memory: PresenceMemory, localDay: String) = memory.copy(quietDay = localDay, nudgedDay = localDay)

    /** Circles for OS region monitoring / geofences: each ski area, and a wider "approaching" ring. */
    fun regions(): List<Region> = resorts.flatMap { r ->
        val c = r.box.center
        val half = max(c.distanceTo(Coordinate(r.box.maxLatitude, c.longitude)),
            c.distanceTo(Coordinate(c.latitude, r.box.maxLongitude)))
        listOf(
            Region("${r.id}:at", r.id, c, half + config.atResortMargin, PresenceZone.AT_RESORT),
            Region("${r.id}:near", r.id, c, half + config.nearDistance, PresenceZone.NEAR),
        )
    }

    data class Region(val id: String, val resortId: String, val center: Coordinate, val radius: Double, val zone: PresenceZone)
}

/**
 * The second arrival notification: "Bogdan is also skiing here" / "Bogdan and Maria are also skiing here" /
 * "Bogdan and 2 friends are also skiing here". Null when nobody is (or we couldn't ask: offline).
 */
fun friendsSkiingNudge(names: List<String>, resort: app.pistio.core.map.ResortInfo?, s: Speech): Nudge? {
    if (names.isEmpty()) return null
    val first = names.first()
    val title = when (names.size) {
        1 -> s.t("$first is also skiing here", "Și $first schiază aici")
        2 -> s.t("$first and ${names[1]} are also skiing here", "Și $first și ${names[1]} schiază aici")
        else -> s.t("$first and ${names.size - 1} friends are also skiing here", "Și $first și încă ${names.size - 1} prieteni schiază aici")
    }
    val where = resort?.name
    val text = if (where != null) s.t("Tap to see where they are at $where.", "Atinge ca să vezi unde sunt la $where.")
        else s.t("Tap to see where they are.", "Atinge ca să vezi unde sunt.")
    return Nudge(NudgeKind.FRIENDS, resort?.id, title, text)
}
