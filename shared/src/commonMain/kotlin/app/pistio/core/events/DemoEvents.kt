package app.pistio.core.events

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

/** Made-up events for screenshots and UI tests (debug builds, `demoEvents`): never asked from or sent to the server. */
object DemoEvents {
    /** [scene]: "list" (default), "none" (nothing for me) "loading" or "failed" (never loaded: an empty book). */
    fun book(scene: String, now: Double): EventBook {
        if (scene == "failed" || scene == "loading") return EventBook()
        if (scene == "none") return EventBook(fetchedAt = now, homeAsked = true, home = "RO")
        val today = Instant.fromEpochSeconds(now.toLong()).toLocalDateTime(TimeZone.UTC).date
        fun day(n: Int) = today.plus(n, DateTimeUnit.DAY).toString()
        fun event(id: String, en: String, ro: String, from: Int, to: Int? = null, venue: String? = null, town: String, country: String, tz: String, time: String? = null, end: String? = null) =
            SkiEvent(id = id, slug = "demo-$id", title = EventText(en, ro), startDate = day(from), endDate = to?.let(::day), startTime = time, endTime = end, venue = venue, locality = town, country = country, tz = tz,
                organizer = "Demo Ski Club", audience = Audience(everyone = true),
                description = EventText("Two runs under the lights, open to everyone who can ski a red slope.\n\nNumbers from 17:00 at the bottom of the gondola.", "Două manșe la nocturnă, pentru oricine schiază pe roșu.\n\nNumerele se iau de la 17:00, jos la gondolă."))
        val messages = listOf(EventMessage("m2", now - 3_600, "The first evening moves to the mountain bar at the top of the gondola. Bring a warm jacket!"), EventMessage("m1", now - 2 * 86_400, "Welcome, everyone! Lift passes are waiting at the hotel."))
        // A festival that's on, for everyone back home, and one evening of it, for people at the resort.
        val festival = event("festival", "Winter festival", "Festivalul iernii", -2, 4, town = "Sinaia", country = "RO", tz = "Europe/Bucharest").copy(free = true)
        val concert = event("concert", "Concert on the slope", "Concert pe pârtie", 2, venue = "Cota 1400", town = "Sinaia", country = "RO", tz = "Europe/Bucharest", time = "20:00").copy(free = true)
        val race = event("race", "Night race", "Cursă de noapte", 1, venue = "Carp", town = "Sinaia", country = "RO", tz = "Europe/Bucharest", time = "19:00", end = "22:00")
            .copy(price = "50 lei", url = "https://example.com/night-race", pin = EventPin(45.357, 25.52), availability = Availability.AVAILABLE,
                cover = "https://pistioapp.com/assets/banner.jpg", coverAlt = EventText("A slope under rocky peaks", "O pârtie sub vârfuri de stâncă"))
        val week = event("week", "Snow week with an extraordinarily long name", "Săptămână de schi cu un nume extraordinar de lung", 12, 19, town = "Les Deux Alpes", country = "FR", tz = "Europe/Paris")
            .copy(messages = messages)
        val party = event("party", "Closing party", "Petrecere de final de sezon", 40, venue = "Mountain bar", town = "Livigno", country = "IT", tz = "Europe/Rome", time = "16:00").copy(free = true, availability = Availability.SOLD_OUT)
        val camp = event("camp", "Freeride camp", "Tabără de freeride", 20, 22, town = "Val Thorens", country = "FR", tz = "Europe/Paris").copy(status = "cancelled")
        return EventBook(events = listOf(festival, race, concert, week, party), saved = listOf(festival.copy(messages = messages, shown = true), week.copy(shown = true), camp), fetchedAt = now,
            friends = mapOf("race" to listOf("demo-ana", "demo-mihai"), "festival" to listOf("demo-ana"), "week" to listOf("demo-mihai", "demo-ana")))
    }
}
