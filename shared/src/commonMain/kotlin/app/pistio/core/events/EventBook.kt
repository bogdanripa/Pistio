package app.pistio.core.events

import app.pistio.core.i18n.Lang
import app.pistio.core.map.Fuzzy
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.SkiAreaCatalog
import app.pistio.core.social.Friend
import app.pistio.core.social.FriendsSkiing
import app.pistio.core.social.QuickMessages
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * Everything a phone keeps about events, in one piece: the last list, where I'm going ([saved]), what I've seen, and what still has to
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
    /** Which of my friends are going, by event: their ids, first come first. */
    val friends: Map<String, List<String>> = emptyMap(),
) {
    fun toJson(): String = json.encodeToString(serializer(), this)

    /** GET /api/events. Null when it isn't an answer we understand: that's a failed load, not an empty list. */
    fun withFeed(body: String, now: Double): EventBook? = read(body)?.let { fresh ->
        copy(events = fresh, fetchedAt = now, seen = seen.filterTo(HashSet()) { id -> fresh.any { it.id == id } })
    }

    /** GET /api/event-saves; what this phone hasn't sent yet stays as it is here. */
    fun withSaved(body: String): EventBook? = read(body)?.let { theirs ->
        val mine = saved.filter { unsent[it.id] == true }
        copy(saved = (theirs.filter { unsent[it.id] == null } + mine).sortedBy { it.startsAt }, friends = readFriends(body))
    }

    /** Among my events: I'm going, or I saved it when that was still private. */
    fun isSaved(id: String): Boolean = saved.any { it.id == id }
    /** "I'm going" can be said while there is something to go to, and always taken back. */
    fun canGo(e: SkiEvent, now: Double): Boolean = isSaved(e.id) || e.phase(now).let { it != EventPhase.ENDED && it != EventPhase.CANCELLED }
    /** From the organizer, newest first: only while I'm going. */
    fun messages(id: String): List<EventMessage> = saved.firstOrNull { it.id == id }?.messages.orEmpty()

    /** "I'm going" is on: my friends see it. */
    fun isGoing(id: String): Boolean = saved.any { it.id == id && it.shown }

    /** "I'm going" tapped. One that was only saved becomes one my friends see; it isn't dropped. */
    fun toggled(e: SkiEvent): EventBook = isGoing(e.id).let { was ->
        val others = saved.filter { it.id != e.id }
        copy(saved = if (was) others else (others + e.copy(shown = true, messages = messages(e.id))).sortedBy { it.startsAt }, unsent = unsent + (e.id to !was))
    }
    /** Which of [all] my friends are going to the event with this [id]. */
    fun friendsGoing(id: String, all: List<Friend>): List<Friend> = friends[id].orEmpty().mapNotNull { f -> all.firstOrNull { it.id == f } }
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

    /** Where I'm going, until it's over. */
    fun savedNow(now: Double): List<SkiEvent> = saved.filter { it.phase(now) != EventPhase.ENDED }
    fun unseen(mine: List<SkiEvent>): Int = mine.count { it.id !in seen && !isSaved(it.id) }
    fun hasNew(mine: List<SkiEvent>): Boolean = unseen(mine) > 0
    fun seeing(mine: List<SkiEvent>): EventBook = copy(seen = seen + mine.map { it.id })
    fun find(slug: String): SkiEvent? = saved.firstOrNull { it.slug == slug } ?: events.firstOrNull { it.slug == slug }

    /** Some event asks which country I'm in: only then the outlines are read. */
    val needsCountry: Boolean get() = events.any { e -> (e.audience?.any ?: e.audience?.all).orEmpty().any { it.current != null } }
    /** Some event could still turn out to be for me if the phone knew where I am. */
    fun couldBeNearby(who: Whereabouts, now: Double): Boolean = who.at == null && events.any { it.isDiscoverable(now) && it.audience?.matches(who, it.pin) == Match.UNKNOWN
        && (it.audience.any ?: it.audience.all).orEmpty().any { c -> c.current != null || c.within != null } }

    /** Everything the Events tab shows. [loading], [failed]: the last try to get the list. */
    fun page(who: Whereabouts, words: EventWords, now: Double, loading: Boolean, failed: Boolean): EventsPage {
        val mine = forMe(who, now); val listed = mine.mapTo(HashSet()) { it.id }
        val kept = savedNow(now).filter { it.id !in listed } // the others carry a tick where they are
        val never = fetchedAt == 0.0
        // Never loaded: what went wrong comes first, the question when there is something to show for it.
        val next = nextOf(mine, now)
        return EventsPage(next, words.sections(mine - setOfNotNull(next)), kept, askCountry = home == null && !homeAsked && !never,
            state = if (never && loading) EventsState.LOADING else if (never && failed) EventsState.FAILED else if (never) EventsState.LOADING
                else if (mine.isEmpty()) EventsState.NOTHING else EventsState.LISTED,
            old = failed && !never, nearbyHint = couldBeNearby(who, now), hasNew = hasNew(mine))
    }
    /** Large at the top: what starts next. A festival that's on gives way to its concert tonight, but not to something after it. */
    private fun nextOf(mine: List<SkiEvent>, now: Double): SkiEvent? {
        val on = mine.firstOrNull { it.phase(now) == EventPhase.ON_NOW }
        val ahead = mine.firstOrNull { it.phase(now) == EventPhase.UPCOMING }
        return if (on == null || ahead != null && ahead.startsAt < on.endsAt) ahead else on
    }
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

        private fun readFriends(body: String): Map<String, List<String>> = runCatching {
            json.decodeFromJsonElement(MapSerializer(String.serializer(), ListSerializer(String.serializer())), json.parseToJsonElement(body).jsonObject.getValue("friends"))
        }.getOrDefault(emptyMap())

        /** GET /api/events/<slug>. */
        fun one(body: String): SkiEvent? = runCatching {
            json.decodeFromJsonElement(SkiEvent.serializer(), json.parseToJsonElement(body).jsonObject.getValue("event"))
        }.getOrNull()?.takeIf { it.isReadable }
    }
}

/** A titled part of the list. */
data class EventSection(val title: String, val events: List<SkiEvent>)

/** FAILED only when there has never been a list: later, the last one stays, marked as old. */
enum class EventsState { LOADING, FAILED, NOTHING, LISTED }

/** The Events tab: the next event large, the rest by when they are, and what I saved. */
data class EventsPage(val next: SkiEvent?, val sections: List<EventSection>, val saved: List<SkiEvent>, val askCountry: Boolean, val state: EventsState,
    val old: Boolean, val nearbyHint: Boolean, val hasNew: Boolean)

/**
 * The answer filled in to "Where do you live?": Romania for a phone in Romanian (Moldova when it says so), else the
 * country the phone is in when that's certain, else the one its connection comes from; null when nothing says. The
 * person confirms it or picks another.
 */
fun likelyHome(phoneLanguage: String, countries: List<String>, connection: String?): String? {
    val tag = phoneLanguage.lowercase().split('-', '_')
    if (tag.first() == "ro") return if ("md" in tag) "MD" else "RO"
    return countries.singleOrNull() ?: connection?.takeIf { it in Countries.CODES }
}

/**
 * The ski area an event is at, for its weather and webcams: the one called like its town (the closest to the pin when
 * several are), else the one around its pin. The name goes first because boxes of big areas reach over their neighbours'.
 */
fun SkiAreaCatalog.of(e: SkiEvent): ResortInfo? {
    val pin = e.pin?.coordinate
    fun plain(s: String) = Fuzzy.stripAccents(s).filter { it.isLetterOrDigit() }
    val town = plain(e.locality.orEmpty())
    val named = if (town.isEmpty()) emptyList() else areas.filter { country(it.id) == e.country && plain(it.name) == town }
    return if (pin == null) named.firstOrNull() else named.minByOrNull { distance(it, pin) } ?: near(pin, 2_000.0).firstOrNull()
}

/** For the calendar: whole days by date, or two instants. */
data class CalendarEntry(val title: String, val place: String, val notes: String, val allDay: Boolean, val startsAt: Double, val endsAt: Double,
    /** Midnight UTC of the first day, and of the day after the last: how calendars keep whole days. */
    val firstDayUtc: Double, val afterLastDayUtc: Double, val tz: String)

private fun zoneOf(id: String): TimeZone = runCatching { TimeZone.of(id) }.getOrDefault(TimeZone.UTC)

/** Events in words, the same on both phones. Country names come from the phone ([country]: its name for a code). */
class EventWords(private val lang: Lang, private val now: Double, private val zone: TimeZone, private val country: (String) -> String) {
    /** [zoneId]: the phone's time zone. */
    constructor(lang: Lang, now: Double, zoneId: String, country: (String) -> String) :
        this(lang, now, zoneOf(zoneId), country)

    private val t = lang.texts
    private val months = t.monthNames.split(' ')
    private val weekdays = t.weekdayNames.split(' ')

    private fun local(epoch: Double, z: TimeZone) = Instant.fromEpochSeconds(epoch.toLong()).toLocalDateTime(z)
    private val today: LocalDate = local(now, zone).date

    /** German puts a dot after the day and a comma after the weekday: "Sa, 26. Dezember". */
    private val dot = if (lang == Lang.DE) "." else ""
    private fun weekday(d: LocalDate) = weekdays[d.dayOfWeek.ordinal] + if (lang == Lang.DE) "," else ""
    private fun day(d: LocalDate, year: Boolean) = "${d.dayOfMonth}$dot ${months[d.monthNumber - 1]}" + if (year) " ${d.year}" else ""

    /** "13–20 March", "27 February – 6 March", "Sat 6 February"; the year only when it isn't this one. */
    fun dates(e: SkiEvent): String {
        val a = e.firstDay; val b = e.lastDay
        if (a == b || !e.isMultiDay) return "${weekday(a)} ${day(a, a.year != today.year)}"
        val year = b.year != today.year || a.year != b.year
        return if (a.year == b.year && a.month == b.month) "${a.dayOfMonth}$dot–${day(b, year)}" else "${day(a, a.year != b.year)} – ${day(b, year)}"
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

    /** When a message came, by my clock: "Today, 14:05", "Tue 22 December, 14:05". */
    fun sentAt(m: EventMessage): String = local(m.at, zone).let { d ->
        val clock = "${d.hour.toString().padStart(2, '0')}:${d.minute.toString().padStart(2, '0')}"
        "${if (d.date == today) t.today else "${weekday(d.date)} ${day(d.date, d.year != today.year)}"}, $clock"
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

    /** Over the large event at the top of the list: "Next up", or "On now". */
    fun headline(e: SkiEvent): String = if (e.phase(now) == EventPhase.ON_NOW) t.eventOnNow else t.eventsNext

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

    /** "Ana is going", "5 friends going"; null when none is. */
    fun friendsGoing(who: List<Friend>): String? = when (who.size) {
        0 -> null
        1 -> t.eventFriendGoing(name = FriendsSkiing.firstName(who[0].name))
        else -> t.eventFriendsGoing(who.size)
    }

    fun title(e: SkiEvent): String = e.title.of(lang)
    fun about(e: SkiEvent): String = e.description.of(lang)
    fun price(e: SkiEvent): String? = if (e.free) t.eventFree else e.price

    /** What goes out with the link when I share it. */
    fun share(e: SkiEvent): String = "${e.title.of(lang)} · ${whenLine(e)}\n${EventLinks.web(e.slug)}"

    /** The event as a message to a ski group: what and when in the room a message has, and its link, which the chat opens. */
    fun message(e: SkiEvent): String {
        val link = " " + EventLinks.web(e.slug); val room = QuickMessages.MAX_TEXT - link.length
        val title = e.title.of(lang); val full = "$title · ${dates(e)}"
        val words = if (full.length <= room) full else if (title.length <= room) title else title.take(room - 1).substringBeforeLast(' ') + "…"
        return words + link
    }
}

/** A chat message that is an event: what it says without the link, and which event. */
data class EventInMessage(val words: String, val slug: String)

object EventLinks {
    /** "Add a new community event": where partners sign in and add theirs. Not under /events/, which opens the app itself. */
    const val ADD_YOURS = "https://pistioapp.com/partners/?new"
    fun web(slug: String): String = "https://pistioapp.com/events/$slug"

    /** The event a message ends with, or null for any other message. */
    fun inMessage(text: String): EventInMessage? {
        val link = text.trim().substringAfterLast(' ')
        return slug(link)?.takeIf { link.startsWith("https://") }?.let { EventInMessage(text.trim().removeSuffix(link).trim(), it) }
    }

    /** The event a link is about: pistioapp.com/events/<slug> or pistio://events/<slug>; null for any other link. */
    fun slug(link: String): String? = Regex("""^(?:https://(?:www\.)?pistioapp\.com/events/|pistio://events/)([a-z0-9-]{1,80})/?(?:[?#].*)?$""").find(link.trim())?.groupValues?.get(1)
}
