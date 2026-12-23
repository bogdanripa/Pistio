package app.pistio.core

import app.pistio.core.events.*
import app.pistio.core.i18n.Lang
import app.pistio.core.social.Friend
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlin.test.*

class EventBookTest {
    private val now = Instant.parse("2026-12-23T10:00:00Z").epochSeconds.toDouble() // a Wednesday
    private fun event(id: String, start: String, extra: String = "") =
        """{"id":"$id","slug":"s-$id","status":"published","title":{"en":"E $id","ro":"R $id"},"country":"FR","tz":"Europe/Paris","startDate":"$start","audience":{"any":[{"home":["RO"]},{"current":["RO"]}]},"new":{"later":1}$extra}"""
    private fun list(vararg e: String) = """{"now":1,"events":[${e.joinToString(",")}]}"""
    private fun words(lang: Lang = Lang.EN, at: Double = now, zone: String = "Europe/Bucharest") = EventWords(lang, at, TimeZone.of(zone)) { if (it == "FR") "France" else it }
    private fun one(id: String, start: String, extra: String = "") = EventBook.one("""{"event":${event(id, start, extra)}}""")!!
    private val home = Whereabouts("RO")

    @Test fun aBrokenAnswerIsNotAnEmptyListAndABrokenEventIsLeftOut() {
        val book = EventBook().withFeed(list(event("a", "2027-01-02")), now)!!
        assertNull(book.withFeed("<html>", now)); assertNull(book.withFeed("{}", now)); assertNull(book.withFeed("""{"error":"x"}""", now))
        assertEquals(listOf("a"), book.withFeed(list(event("a", "2027-01-02"), """{"id":"b"}""", event("c", "never")), now)!!.events.map { it.id })
        assertEquals(0, book.withFeed(list(), now)!!.events.size)
        assertEquals(book, EventBook.parse(book.toJson())); assertEquals(EventBook(), EventBook.parse("junk"))
    }

    @Test fun offlineListLetsEventsGoAsTheyStart() {
        val book = EventBook().withFeed(list(event("b", "2027-01-09"), event("a", "2027-01-02")), now)!!
        assertEquals(listOf("a", "b"), book.forMe(home, now).map { it.id })
        assertEquals(listOf("b"), book.forMe(home, now + 12 * 86400).map { it.id })
        assertTrue(book.forMe(Whereabouts(), now).isEmpty()); assertEquals(2, book.forMe(Whereabouts("DE", listOf("RO")), now).size)
        assertTrue(book.needsCountry); assertTrue(book.isFresh(now + 60)); assertFalse(book.isFresh(now + 3600)); assertFalse(EventBook().isFresh(now))
    }

    @Test fun aConcertTonightComesBeforeTheFestivalItIsPartOf() {
        val festival = event("fest", "2026-12-22", ""","endDate":"2026-12-27""""); val concert = event("concert", "2026-12-23", ""","startTime":"20:00","endTime":"23:00"""")
        fun page(at: Double, vararg e: String) = EventBook().withFeed(list(*e), at)!!.page(home, words(at = at), at, loading = false, failed = false)
        val both = page(now, festival, concert)
        assertEquals("concert", both.next?.id); assertEquals(listOf("fest"), both.sections.flatMap { it.events }.map { it.id })
        assertEquals("Next up", words().headline(both.next!!)); assertEquals("On now", words().label(both.sections[0].events[0]))
        // Nothing left before it ends: the festival itself.
        val alone = page(now, festival, event("later", "2027-02-01"))
        assertEquals("fest", alone.next?.id); assertEquals("On now", words().headline(alone.next!!)); assertEquals("Later", alone.sections.single().title)
        assertEquals("fest", page(now - 5 * 86400, festival, concert).next?.id) // before it begins, it comes first
    }

    @Test fun theOrganizersMessagesAreThereWhileImGoing() {
        val e = one("a", "2027-01-02")
        val told = EventBook().toggled(e).sent("a", true).withSaved(list(event("a", "2027-01-02", ""","shown":true,"messages":[{"id":"2","at":${now - 3600},"text":"Bring skins"},{"id":"1","at":${now - 86400},"text":"Hi"}]""")))!!
        assertEquals(listOf("Bring skins", "Hi"), told.messages("a").map { it.text }); assertEquals(told, EventBook.parse(told.toJson()))
        assertEquals(listOf("Today, 11:00", "Tue 22 December, 12:00"), told.messages("a").map { words().sentAt(it) })
        assertTrue(told.toggled(e).messages("a").isEmpty())
    }

    @Test fun friendsGoingAreNamedOrCountedAndASaveFromBeforeStaysPrivate() {
        val e = one("a", "2027-01-02"); val all = listOf(Friend("1", "Ana Pop", 0.0), Friend("2", "Dan", 0.0), Friend("3", "Eva", 0.0))
        val old = EventBook().withSaved("""{"events":[${event("a", "2027-01-02")}],"friends":{"a":["2","9","1"],"b":["1"]}}""")!!
        assertEquals(listOf("Dan", "Ana Pop"), old.friendsGoing("a", all).map { it.name }); assertTrue(old.friendsGoing("c", all).isEmpty())
        assertEquals("2 friends going", words().friendsGoing(old.friendsGoing("a", all))); assertEquals("Ana is going", words().friendsGoing(old.friendsGoing("b", all))); assertNull(words().friendsGoing(emptyList()))
        assertEquals("2 prieteni merg", words(Lang.RO).friendsGoing(old.friendsGoing("a", all)))
        assertTrue(old.isSaved("a")); assertFalse(old.isGoing("a"))
        val told = old.toggled(e); assertTrue(told.isGoing("a")); assertEquals(mapOf("a" to true), told.unsent); assertFalse(told.toggled(e).isSaved("a"))
        assertTrue(EventBook().withSaved(list(event("a", "2027-01-02")))!!.friends.isEmpty())
    }

    @Test fun imGoingIsOfferedWhileThereIsSomethingToGoTo() {
        val called = one("a", "2027-01-02").copy(status = "cancelled"); val past = one("b", "2026-12-20")
        assertTrue(EventBook().canGo(one("c", "2027-01-02"), now)); assertTrue(EventBook().canGo(called.copy(status = "postponed"), now))
        assertFalse(EventBook().canGo(called, now)); assertFalse(EventBook().canGo(past, now)); assertTrue(EventBook().toggled(called).canGo(called, now))
    }

    @Test fun aFestivalThatHasBegunStaysUntilItsLastDay() {
        val book = EventBook().withFeed(list(event("a", "2026-12-20", ""","endDate":"2026-12-26""""), event("b", "2026-12-20", ""","endDate":"2026-12-22"""")), now)!!
        val page = book.page(home, words(), now, loading = false, failed = false)
        assertEquals("a", page.next?.id); assertTrue(page.sections.isEmpty())
        assertEquals("On now", words().label(page.next!!)); assertEquals("20–26 December", words().whenLine(page.next!!))
        assertTrue(book.forMe(home, now + 4 * 86400).isEmpty())
    }

    @Test fun savesWorkWithNoSignalAndWinOverWhatTheServerStillHas() {
        val a = one("a", "2027-01-02"); val b = one("b", "2027-01-09")
        var book = EventBook().toggled(a).toggled(b).sent("b", true).toggled(b)
        assertEquals(mapOf("a" to true, "b" to false), book.unsent)
        book = book.withSaved(list(event("b", "2027-01-09"), event("c", "2027-02-01")))!!
        assertEquals(listOf("a", "c"), book.saved.map { it.id })
        assertEquals(mapOf("a" to true), book.sent("b", false).unsent); assertEquals(book.unsent, book.sent("a", false).unsent)
        assertEquals(1, book.savedNow(a.endsAt).size)
    }

    @Test fun theDotIsForWhatIHaventSeen() {
        val book = EventBook().withFeed(list(event("a", "2027-01-02")), now)!!; val mine = book.forMe(home, now)
        assertTrue(book.hasNew(mine)); assertFalse(book.seeing(mine).hasNew(mine)); assertFalse(book.toggled(mine[0]).hasNew(mine)); assertFalse(book.hasNew(emptyList()))
    }

    @Test fun homeIsWhatISaidLast() {
        val book = EventBook().livingIn("RO")
        assertEquals("RO", book.withHome(null).home); assertEquals("DE", book.homeSent("RO").withHome("DE").home); assertTrue(book.homeSent("DE").homeUnsent)
    }

    @Test fun anOldFixIsNoFix() {
        val c = Coordinate(45.0, 25.0)
        assertNull(Whereabouts.of("RO", c, 10.0, now - 901, now, null).at); assertEquals(c, Whereabouts.of("RO", c, 10.0, now - 800, now, null).at)
        assertEquals(5000.0, Whereabouts.of(null, c, null, now, now, null).accuracyM)
    }

    @Test fun datesInWords() {
        val w = words()
        assertEquals("13–20 March 2027", w.whenLine(one("a", "2027-03-13", ""","endDate":"2027-03-20"""")))
        assertEquals("30 December 2026 – 2 January 2027", w.whenLine(one("a", "2026-12-30", ""","endDate":"2027-01-02"""")))
        assertEquals("27 februarie – 6 martie", words(Lang.RO, now + 20 * 86400).whenLine(one("a", "2027-02-27", ""","endDate":"2027-03-06"""")))
        assertEquals("Sat 26 December, 19:00–22:00 local\u00a0time", w.whenLine(one("a", "2026-12-26", ""","startTime":"19:00","endTime":"22:00"""")))
        assertEquals("Today, 19:00", words(zone = "Europe/Paris").whenLine(one("a", "2026-12-23", ""","startTime":"19:00"""")))
        assertEquals("Today", w.whenLine(one("a", "2026-12-23")))
        assertEquals("No new date yet", w.whenLine(one("a", "2027-03-13").copy(status = "postponed")))
        assertEquals("Bradul, France", w.place(one("a", "2027-03-13", ""","venue":"Bradul"""")))
    }

    @Test fun whatTheLabelSays() {
        val e = one("a", "2027-01-02", ""","availability":"soldOut"""")
        assertEquals("Sold out", words().label(e)); assertEquals("Cancelled", words().label(e.copy(status = "cancelled")))
        assertEquals("This event has ended", words(at = e.endsAt).label(e)); assertNull(words().label(e.copy(availability = Availability.UNKNOWN)))
        assertEquals("On now", words(at = e.startsAt).label(e.copy(availability = Availability.UNKNOWN)))
    }

    @Test fun weekAndWeekend() {
        val all = listOf("2026-12-24", "2026-12-25", "2026-12-27", "2026-12-28").map { one(it, it) }
        assertEquals(listOf("This week" to 1, "This weekend" to 2, "Later" to 1), words().sections(all).map { it.title to it.events.size })
        val sunday = now + 4 * 86400
        assertEquals(listOf("This weekend" to 1, "Later" to 1), words(at = sunday).sections(all.takeLast(2)).map { it.title to it.events.size })
    }

    @Test fun calendarKeepsWholeDaysWholeAndMakesNoEndUp() {
        val days = words().calendar(one("a", "2027-03-13", ""","endDate":"2027-03-20""""))
        assertTrue(days.allDay); assertEquals("2027-03-13T00:00:00Z", Instant.fromEpochSeconds(days.firstDayUtc.toLong()).toString()); assertEquals("2027-03-21T00:00:00Z", Instant.fromEpochSeconds(days.afterLastDayUtc.toLong()).toString())
        val evening = words().calendar(one("a", "2027-03-13", ""","startTime":"19:00""""))
        assertFalse(evening.allDay); assertEquals(evening.startsAt, evening.endsAt)
    }

    @Test fun links() {
        assertEquals("l3v-2027", EventLinks.slug("https://pistioapp.com/events/l3v-2027?x=1")); assertEquals("a", EventLinks.slug("pistio://events/a"))
        for (l in listOf("https://pistioapp.com/i/abc", "https://evil.com/events/a", "https://pistioapp.com/events/", "pistio://invite/a", "https://pistioapp.com/events/a/b")) assertNull(EventLinks.slug(l), l)
        assertNull(EventLinks.slug(EventLinks.ADD_YOURS))
    }

    @Test fun thePageTellsNothingOnFromNotLoaded() {
        fun page(b: EventBook, loading: Boolean = false, failed: Boolean = false, who: Whereabouts = home) = b.page(who, words(), now, loading, failed)
        assertEquals(EventsState.LOADING, page(EventBook(), loading = true).state); assertEquals(EventsState.FAILED, page(EventBook(), failed = true).state)
        val none = EventBook().withFeed(list(), now)!!
        assertEquals(EventsState.NOTHING, page(none).state); assertFalse(page(none).old)
        val two = none.withFeed(list(event("a", "2027-01-02"), event("b", "2026-12-26")), now)!!
        val p = page(two, failed = true)
        assertEquals("b", p.next?.id); assertEquals(listOf("a"), p.sections.flatMap { it.events }.map { it.id }); assertTrue(p.old); assertTrue(p.hasNew); assertFalse(p.nearbyHint)
        assertTrue(p.askCountry); assertFalse(page(two.livingIn(null)).askCountry)
        // A saved one shows once: with its bookmark where it's listed, under Saved only when it isn't.
        val saved = two.toggled(one("a", "2027-01-02")).toggled(one("z", "2027-01-09"))
        assertEquals(listOf("z"), page(saved).saved.map { it.id })
        assertTrue(page(two, who = Whereabouts("DE")).nearbyHint); assertEquals(EventsState.NOTHING, page(two, who = Whereabouts("DE")).state)
    }

    @Test fun theCountryFilledIn() {
        assertEquals("RO", likelyHome("ro-RO", listOf("AT"), "AT")); assertEquals("RO", likelyHome("ro", emptyList(), null)); assertEquals("MD", likelyHome("ro_MD", emptyList(), null))
        assertEquals("AT", likelyHome("en-GB", listOf("AT"), "DE")); assertEquals("DE", likelyHome("en", listOf("AT", "CH"), "DE"))
        assertNull(likelyHome("en-US", emptyList(), null)); assertNull(likelyHome("en-US", emptyList(), "T1"))
    }

    @Test fun anEventInAChat() {
        val e = one("a", "2027-03-13", ""","endDate":"2027-03-20"""")
        assertEquals("E a · 13–20 March 2027 https://pistioapp.com/events/s-a", words().message(e))
        assertEquals(EventInMessage("E a · 13–20 March 2027", "s-a"), EventLinks.inMessage(words().message(e)))
        val long = e.copy(slug = "s".repeat(67), title = EventText("The longest name an event could ever have been given by anyone at all"))
        assertTrue(words().message(long).length <= 140); assertEquals(long.slug, EventLinks.inMessage(words().message(long))?.slug)
        assertNull(EventLinks.inMessage("see you at 5")); assertNull(EventLinks.inMessage("https://example.com/events/a")); assertEquals("", EventLinks.inMessage("https://pistioapp.com/events/a")?.words)
    }
}
