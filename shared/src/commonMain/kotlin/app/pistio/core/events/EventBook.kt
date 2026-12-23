package app.pistio.core.events

import app.pistio.core.i18n.Lang
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * Everything a phone keeps about events, in one piece: the last list, what I saved, what I've seen, and what still has to
 * reach the server. It works with no signal; both apps store it as [toJson] and send [unsent] when they can. It belongs to
 * one account: signing out starts a new one.
 */
@Serializable
data class EventBook(
    val events: List<SkiEvent> = emptyList(),
    val saved: List<SkiEvent> = emptyList(),
    /** When the list last came from the server (epoch s); 0: never, so an empty list doesn't mean there's nothing. */
    val fetchedAt: Double = 0.0,
    val seen: Set<String> = emptySet(),
    /** Saves (true) and removals (false) made on this phone that the server doesn't have yet. */
    val unsent: Map<String, Boolean> = emptyMap(),
    val home: String? = null,
    val homeUnsent: Boolean = false,
    /** The question "Do you live in …?" was answered or put away. */
    val homeAsked: Boolean = false,
) {
    fun toJson(): String = json.encodeToString(serializer(), this)

    /** GET /api/events. Null when it isn't an answer we understand: that's a failed load, not an empty list. */
    fun withFeed(body: String, now: Double): EventBook? = read(body)?.let { fresh ->
        copy(events = fresh, fetchedAt = now, seen = seen.filterTo(HashSet()) { id -> fresh.any { it.id == id } })
    }

    /** GET /api/event-saves; what this phone hasn't sent yet stays as it is here. */
    fun withSaved(body: String): EventBook? = read(body)?.let { theirs ->
        val mine = saved.filter { unsent[it.id] == true }
        copy(saved = (theirs.filter { unsent[it.id] == null } + mine).sortedBy { it.startsAt })
    }

    fun isSaved(id: String): Boolean = saved.any { it.id == id }

    fun toggled(e: SkiEvent): EventBook = isSaved(e.id).let { was ->
        copy(saved = if (was) saved.filter { it.id != e.id } else (saved + e).sortedBy { it.startsAt }, unsent = unsent + (e.id to !was))
    }
    /** The server has this change (unless it was changed back meanwhile). */
    fun sent(id: String, value: Boolean): EventBook = if (unsent[id] == value) copy(unsent = unsent - id) else this

    /** I live in [country] (null: I'd rather not say). */
    fun livingIn(country: String?): EventBook = copy(home = country, homeUnsent = true, homeAsked = true)
    fun homeSent(country: String?): EventBook = if (home == country) copy(homeUnsent = false) else this
    /** What the account says, unless this phone has something newer to tell it. */
    fun withHome(country: String?): EventBook = if (homeUnsent) this else copy(home = country)

    /** The events for me, soonest first: still ahead, and matching. */
    fun forMe(who: Whereabouts, now: Double): List<SkiEvent> =
        events.filter { it.isDiscoverable(now) && it.audience?.matches(who, it.pin) == Match.YES }.sortedBy { it.startsAt }

    /** What I saved, until it's over. */
    fun savedNow(now: Double): List<SkiEvent> = saved.filter { it.phase(now) != EventPhase.ENDED }
    fun hasNew(mine: List<SkiEvent>): Boolean = mine.any { it.id !in seen && !isSaved(it.id) }
    fun seeing(mine: List<SkiEvent>): EventBook = copy(seen = seen + mine.map { it.id })
    fun find(slug: String): SkiEvent? = saved.firstOrNull { it.slug == slug } ?: events.firstOrNull { it.slug == slug }

    /** Some event asks which country I'm in: only then the outlines are read. */
    val needsCountry: Boolean get() = events.any { e -> (e.audience?.any ?: e.audience?.all).orEmpty().any { it.current != null } }
    fun isFresh(now: Double): Boolean = now - fetchedAt in 0.0..FRESH_S

    companion object {
        /** Opening the app again within this time doesn't ask the server again. */
        const val FRESH_S = 30 * 60.0
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

        fun parse(s: String?): EventBook = s?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() } ?: EventBook()

        /** One event that can't be read is left out; the others still show. */
        private fun read(body: String): List<SkiEvent>? = runCatching {
            json.parseToJsonElement(body).jsonObject.getValue("events").jsonArray.mapNotNull { e ->
                runCatching { json.decodeFromJsonElement(SkiEvent.serializer(), e) }.getOrNull()?.takeIf { it.isReadable }
            }
        }.getOrNull()

        /** GET /api/events/<slug>. */
        fun one(body: String): SkiEvent? = runCatching {
            json.decodeFromJsonElement(SkiEvent.serializer(), json.parseToJsonElement(body).jsonObject.getValue("event"))
        }.getOrNull()?.takeIf { it.isReadable }
    }
}

/** A titled part of the list. */
data class EventSection(val title: String, val events: List<SkiEvent>)

/** For the calendar: whole days by date, or two instants. */
data class CalendarEntry(val title: String, val place: String, val notes: String, val allDay: Boolean, val startsAt: Double, val endsAt: Double,
    /** Midnight UTC of the first day, and of the day after the last: how calendars keep whole days. */
    val firstDayUtc: Double, val afterLastDayUtc: Double, val tz: String)

/** Events in words, the same on both phones. Country names come from the phone ([country]: its name for a code). */
class EventWords(private val lang: Lang, private val now: Double, private val zone: TimeZone, private val country: (String) -> String) {
    private val t = lang.texts
    private val months = t.monthNames.split(' ')
    private val weekdays = t.weekdayNames.split(' ')

    private fun local(epoch: Double, z: TimeZone) = Instant.fromEpochSeconds(epoch.toLong()).toLocalDateTime(z)
    private val today: LocalDate = local(now, zone).date

    private fun day(d: LocalDate, year: Boolean) = "${d.dayOfMonth} ${months[d.monthNumber - 1]}" + if (year) " ${d.year}" else ""

    /** "13–20 March", "27 February – 6 March", "Sat 6 February"; the year only when it isn't this one. */
    fun dates(e: SkiEvent): String {
        val a = e.firstDay; val b = e.lastDay
        if (a == b || !e.isMultiDay) return "${weekdays[a.dayOfWeek.ordinal]} ${day(a, a.year != today.year)}"
        val year = b.year != today.year || a.year != b.year
        return if (a.year == b.year && a.month == b.month) "${a.dayOfMonth}–${day(b, year)}" else "${day(a, a.year != b.year)} – ${day(b, year)}"
    }

    /** "19:00–22:00", with "local time" when my clock says something else than the venue's. */
    fun time(e: SkiEvent): String? {
        val start = e.startTime ?: return null
        val at = Instant.fromEpochSeconds(e.startsAt.toLong())
        val hours = if (e.endTime != null) "$start–${e.endTime}" else start
        return if (zone.offsetAt(at) == e.zone.offsetAt(at)) hours else t.eventLocalTime(time = hours)
    }

    /** One line: "Today, 19:00", "13–20 March". */
    fun whenLine(e: SkiEvent): String {
        if (e.phase(now) == EventPhase.POSTPONED) return t.eventNoDateYet
        val first = if (!e.isMultiDay && e.firstDay == local(now, e.zone).date) t.today else dates(e)
        return listOfNotNull(first, time(e)).joinToString(", ")
    }

    fun place(e: SkiEvent): String = listOfNotNull(e.venue, e.locality, e.country.takeIf { it.isNotEmpty() }?.let(country)).filter { it.isNotBlank() }.distinct().joinToString(", ")

    /** Cancelled, postponed, over, on now, sold out or available; null when there's nothing to say. */
    fun label(e: SkiEvent): String? = when (e.phase(now)) {
        EventPhase.CANCELLED -> t.eventCancelled
        EventPhase.POSTPONED -> t.eventPostponed
        EventPhase.ENDED -> t.eventEnded
        else -> if (e.availability == Availability.SOLD_OUT) t.eventSoldOut else if (e.phase(now) == EventPhase.ON_NOW) t.eventOnNow
            else if (e.availability == Availability.AVAILABLE) t.eventAvailable else null
    }

    /** This week, This weekend (Friday to Sunday) and Later, by my calendar; parts with nothing in them are left out. */
    fun sections(events: List<SkiEvent>): List<EventSection> {
        val friday = maxOf(today, today.plus(DayOfWeek.FRIDAY.ordinal - today.dayOfWeek.ordinal, DateTimeUnit.DAY))
        val sunday = today.plus(DayOfWeek.SUNDAY.ordinal - today.dayOfWeek.ordinal, DateTimeUnit.DAY)
        val parts = events.groupBy { if (it.firstDay > sunday) 2 else if (it.firstDay >= friday) 1 else 0 }
        return listOf(t.eventsThisWeek, t.eventsThisWeekend, t.eventsLater).mapIndexedNotNull { i, title -> parts[i]?.let { EventSection(title, it) } }
    }

    fun calendar(e: SkiEvent): CalendarEntry {
        fun utc(d: LocalDate) = d.toEpochDays() * 86_400.0
        // With no end time we don't make one up: the entry is just the start.
        return CalendarEntry(e.title.of(lang), place(e), EventLinks.web(e.slug), !e.hasTime, e.startsAt, if (e.hasTime && e.endTime == null) e.startsAt else e.endsAt,
            utc(e.firstDay), utc(e.lastDay.plus(1, DateTimeUnit.DAY)), e.tz)
    }

    /** What goes out with the link when I share it. */
    fun share(e: SkiEvent): String = "${e.title.of(lang)} · ${whenLine(e)}\n${EventLinks.web(e.slug)}"
}

object EventLinks {
    /** "Add your own event": the public form. Not under /events/, which opens the app itself. */
    const val ADD_YOURS = "https://pistioapp.com/add-event"
    fun web(slug: String): String = "https://pistioapp.com/events/$slug"

    /** The event a link is about: pistioapp.com/events/<slug> or pistio://events/<slug>; null for any other link. */
    fun slug(link: String): String? = Regex("""^(?:https://(?:www\.)?pistioapp\.com/events/|pistio://events/)([a-z0-9-]{1,80})/?(?:[?#].*)?$""").find(link.trim())?.groupValues?.get(1)
}
