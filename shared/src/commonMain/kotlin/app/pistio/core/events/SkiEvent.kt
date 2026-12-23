package app.pistio.core.events

import app.pistio.core.Coordinate
import app.pistio.core.i18n.Lang
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A text as staff wrote it in each language. */
@Serializable
data class EventText(val en: String = "", val ro: String = "") {
    fun of(lang: Lang): String = (if (lang == Lang.RO) ro else en).ifBlank { en.ifBlank { ro } }
}

@Serializable
data class EventPin(val lat: Double, val lon: Double) {
    val coordinate: Coordinate get() = Coordinate(lat, lon)
}

/** One message from the organizer to everyone going ([at]: epoch s), as they wrote it. */
@Serializable
data class EventMessage(val id: String, val at: Double, val text: String)

/** Whether one can still go. */
@Serializable
enum class Availability { @SerialName("unknown") UNKNOWN, @SerialName("available") AVAILABLE, @SerialName("soldOut") SOLD_OUT }

/** Where a listing is in its life, for someone looking at it now. */
enum class EventPhase { UPCOMING, ON_NOW, ENDED, POSTPONED, CANCELLED }

/**
 * An event from GET /api/events (server/events.js). Dates and times are the venue's own: "2027-03-13", "19:00". Without a
 * start time it's an all-day event; without an end date it's one day; without an end time it includes its whole last day.
 */
@Serializable
data class SkiEvent(
    val id: String,
    val slug: String,
    val status: String = "published",
    val title: EventText,
    val description: EventText = EventText(),
    val organizer: String = "",
    val category: String = "other",
    val venue: String? = null,
    val locality: String? = null,
    val country: String = "",
    val tz: String,
    val startDate: String,
    val startTime: String? = null,
    val endDate: String? = null,
    val endTime: String? = null,
    val url: String? = null,
    val pin: EventPin? = null,
    val free: Boolean = false,
    val price: String? = null,
    val availability: Availability = Availability.UNKNOWN,
    val cover: String? = null,
    val coverAlt: EventText = EventText(),
    val audience: Audience? = null,
    /** What the organizer wrote to everyone going, newest first: only with the events I'm going to (GET /api/event-saves). */
    val messages: List<EventMessage> = emptyList(),
    /** I tapped "I'm going", so my friends see it. Not so for one I saved before that button was there. */
    val shown: Boolean = false,
) {
    val zone: TimeZone get() = TimeZone.of(tz)
    val firstDay: LocalDate get() = LocalDate.parse(startDate)
    val lastDay: LocalDate get() = endDate?.let(LocalDate::parse) ?: firstDay
    val hasTime: Boolean get() = startTime != null

    val startsAt: Double get() = startTime?.let { at(firstDay, it) } ?: midnight(firstDay)
    val endsAt: Double get() = endTime?.let { at(lastDay, it) } ?: midnight(lastDay.plus(1, DateTimeUnit.DAY))
    /** Offered to its end when it lasts several days; else until it starts or, when nobody said at what hour, through its day. */
    val discoverableUntil: Double get() = if (isMultiDay) endsAt else if (hasTime) startsAt else midnight(firstDay.plus(1, DateTimeUnit.DAY))
    /** Several days, as opposed to one evening that ends after midnight. */
    val isMultiDay: Boolean get() = lastDay != firstDay && !(startTime != null && endTime != null && endsAt - startsAt < 86_400)

    fun phase(now: Double): EventPhase = when {
        status == "cancelled" -> EventPhase.CANCELLED
        status == "postponed" -> EventPhase.POSTPONED
        now >= endsAt -> EventPhase.ENDED
        now >= startsAt -> EventPhase.ON_NOW
        else -> EventPhase.UPCOMING
    }

    fun isDiscoverable(now: Double): Boolean = status == "published" && now < discoverableUntil

    /** Dates, times and zone can be read: anything else is left out of the lists instead of breaking them. */
    internal val isReadable: Boolean get() = runCatching { startsAt; endsAt }.isSuccess

    private fun at(day: LocalDate, time: String): Double =
        LocalDateTime(day, LocalTime.parse(time)).toInstant(zone).epochSeconds.toDouble()
    private fun midnight(day: LocalDate): Double = day.atStartOfDayIn(zone).epochSeconds.toDouble()
}

// --- Who it's for ----------------------------------------------------------------------------------------------------

enum class Match { YES, NO, UNKNOWN }

/** One condition: exactly one of the three. */
@Serializable
data class EventCondition(val home: List<String>? = null, val current: List<String>? = null, val within: Double? = null)

/** Everyone, any of the conditions, or all of them. The same rules as server/eventrules.js. */
@Serializable
data class Audience(val everyone: Boolean = false, val any: List<EventCondition>? = null, val all: List<EventCondition>? = null) {

    /** A rule that can't be read in full (a condition from a newer version, say) is for nobody. */
    fun isValid(pin: EventPin?): Boolean {
        if (listOf(everyone, any != null, all != null).count { it } != 1) return false
        if (everyone) return true
        val list = any ?: all.orEmpty()
        return list.isNotEmpty() && list.all { c ->
            listOfNotNull(c.home, c.current, c.within).size == 1 &&
                (c.home ?: c.current)?.let { codes -> codes.isNotEmpty() && codes.all { it in Countries.CODES } } != false &&
                (c.within == null || pin != null && c.within > 0)
        }
    }

    /** Only YES counts. What isn't known never matches, but another condition of an "any of" still can. */
    fun matches(who: Whereabouts, pin: EventPin?): Match {
        if (!isValid(pin)) return Match.NO
        if (everyone) return Match.YES
        val all = (any ?: this.all.orEmpty()).map { test(it, who, pin) }
        val (wins, loses) = if (any != null) Match.YES to Match.NO else Match.NO to Match.YES
        return if (wins in all) wins else if (Match.UNKNOWN in all) Match.UNKNOWN else loses
    }

    private fun test(c: EventCondition, who: Whereabouts, pin: EventPin?): Match = when {
        c.home != null -> if (who.home == null) Match.UNKNOWN else if (who.home in c.home) Match.YES else Match.NO
        c.current != null -> {
            val inside = who.countries.count { it in c.current }
            if (who.countries.isEmpty()) Match.UNKNOWN else if (inside == who.countries.size) Match.YES else if (inside == 0) Match.NO else Match.UNKNOWN
        }
        else -> {
            val radius = c.within!! * 1000
            val m = who.at?.distanceTo(pin!!.coordinate)
            if (m == null) Match.UNKNOWN
            else if (m + who.accuracyM < radius) Match.YES
            else if (m - who.accuracyM >= radius) Match.NO
            else Match.UNKNOWN
        }
    }
}

/**
 * What the phone knows about its owner for this. [home]: the country they said they live in. [countries]: every country
 * they may be in now, none when that isn't known. It stays on the phone.
 */
data class Whereabouts(val home: String? = null, val countries: List<String> = emptyList(), val at: Coordinate? = null, val accuracyM: Double = 0.0) {
    companion object {
        /** An older position says nothing about now. */
        const val MAX_AGE_S = 15 * 60.0

        /** From the last fix the app already has; [map] is only needed when some event asks for a country. */
        fun of(home: String?, at: Coordinate?, accuracyM: Double?, fixTime: Double, now: Double, map: Countries?): Whereabouts {
            if (at == null || !at.isValid || now - fixTime > MAX_AGE_S) return Whereabouts(home)
            // A fix that doesn't say how good it is counts as a rough one.
            val accuracy = accuracyM?.takeIf { it >= 0 } ?: 5_000.0
            return Whereabouts(home, map?.around(at, accuracy).orEmpty(), at, accuracy)
        }
    }
}
