package app.pistio.core.live

import app.pistio.core.community.LiveReportStyle
import app.pistio.core.i18n.Speech
import app.pistio.core.map.DayHours
import app.pistio.core.map.MapWay
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject

/** What a resort says about one slope or lift. */
enum class BoardStatus(val key: String) { OPEN("open"), CLOSED("closed"), HOLD("hold"), SCHEDULED("scheduled") }

/** One line of a resort's status page. [ways]: its pieces on our map, none when it couldn't be matched. */
data class BoardItem(
    val id: String,
    val name: String,
    val isLift: Boolean,
    /** Null: the resort doesn't say. */
    val status: BoardStatus?,
    val ways: List<String>,
    /** Closed for routes until then (epoch s), unless the resort says otherwise before. */
    val closedUntil: Double?,
    /** Closed by its hours only: it opens then (minutes after midnight). */
    val opens: Int?,
    /** Open because a skier just rode it (epoch s), whatever the resort last said. */
    val riddenAt: Double?,
)

/** Opening hours the resort's status page goes by, good through [until]. [lifts]: way ids with hours of their own. */
data class BoardHours(val area: DayHours, val lifts: Map<String, DayHours>, val until: LocalDate)

/**
 * What the resort itself says is open (GET /api/live, server/live.js), or a third party when the resort's own page is
 * closed to us. The phone keeps the last answer, so it also has to say when that has become too old to go by.
 * Times are epoch seconds.
 */
class LiveBoard internal constructor(
    val area: String,
    /** Whose word it is when it isn't the resort's own. */
    val thirdParty: String?,
    /** The page it's read from, for people to open: always https. */
    val page: String?,
    /** When the source last changed it; null: it doesn't say. */
    val updatedAt: Double?,
    /** When we read it. */
    val checkedAt: Double,
    private val stale: Boolean,
    /** When the server gave this answer. */
    private val saidAt: Double,
    private val zone: TimeZone,
    val items: List<BoardItem>,
    val hours: BoardHours?,
) {
    /** What to show for [item] at [now]; null: not known, or said too long ago. */
    fun status(item: BoardItem, now: Double): BoardStatus? {
        if (isClosed(item, now)) return if (item.status == BoardStatus.HOLD) BoardStatus.HOLD else BoardStatus.CLOSED
        if (item.opens != null) return if (now < nextOpening(item.opens)) BoardStatus.CLOSED else null
        if (stale || now - checkedAt > GOOD_FOR || !sameDay(now)) return null
        val open = item.status == BoardStatus.OPEN
        // The server had the hours when it answered; since then the lift may have closed.
        if (open && item.riddenAt == null && hours != null && hoursOf(item).let { minutes(saidAt) < it.closes && minutes(now) >= it.closes }) return null
        return item.status
    }

    /** Closed today for routes and the map, not just for the night. */
    fun isClosed(item: BoardItem, now: Double): Boolean = item.closedUntil != null && now < item.closedUntil

    /** The slopes and lifts to go round and to draw as closed: all of the resort's lines about them say so. */
    fun closedWays(now: Double): Set<String> =
        byWay.filterValues { lines -> lines.all { isClosed(it, now) } }.keys

    fun of(way: MapWay): List<BoardItem> = byWay[way.id].orEmpty()

    private val byWay: Map<String, List<BoardItem>> by lazy {
        val out = mutableMapOf<String, MutableList<BoardItem>>()
        for (i in items) for (w in i.ways) out.getOrPut(w) { mutableListOf() } += i
        out
    }

    /**
     * How many slopes or lifts are open, of how many. Null when nothing is known about any of them now, or when more are
     * not known than open: "0/8 running" would say that nothing runs.
     */
    fun count(lifts: Boolean, now: Double): Pair<Int, Int>? {
        val of = items.filter { it.isLift == lifts }
        val known = of.mapNotNull { status(it, now) }
        val open = known.count { it == BoardStatus.OPEN }
        return if (known.isEmpty() || of.size - known.size > open) null else open to of.size
    }

    /** How many slopes or lifts the resort lists, open or not. */
    fun total(lifts: Boolean): Int = items.count { it.isLift == lifts }

    /** Anything still worth showing at [now]. */
    fun saysSomething(now: Double): Boolean = items.any { status(it, now) != null }

    /** "Open", "Closed · opens at 08:30": what the card and the list say about [item]. */
    fun words(item: BoardItem, now: Double, sp: Speech): String? = when (status(item, now)) {
        null -> null
        BoardStatus.OPEN -> sp.texts.boardOpen
        BoardStatus.HOLD -> sp.texts.boardOnHold
        BoardStatus.SCHEDULED -> sp.texts.boardOpensLater
        BoardStatus.CLOSED -> if (item.opens != null && !isClosed(item, now)) sp.texts.boardClosedOpensAt(DayHours.clock(item.opens)) else sp.texts.boardClosed
    }

    /** The one line that speaks for [way]: an open one when there is one. */
    private fun lineFor(way: MapWay, now: Double): BoardItem? =
        of(way).filter { status(it, now) != null }.minByOrNull { status(it, now)!!.ordinal }

    /** For [way]'s card; null when the resort says nothing about it now. */
    fun card(way: MapWay, now: Double, sp: Speech): BoardCard? {
        val item = lineFor(way, now) ?: return null
        val rode = item.riddenAt
        return BoardCard(status(item, now)!!, words(item, now, sp)!!,
            if (rode != null) sp.texts.boardRidden(LiveReportStyle.age(now - rode, sp)) else source(now, sp))
    }

    /**
     * Every lift, or every slope, for the resort page, each group in the resort's own order. The smaller group comes first,
     * as it's the one people look for: the one open slope of 21, or the three closed lifts of 46. What isn't known is last.
     */
    fun rows(lifts: Boolean, now: Double, sp: Speech): List<BoardRow> {
        val rows = items.filter { it.isLift == lifts }.map { BoardRow(it.id, it.name, status(it, now), words(it, now, sp) ?: sp.texts.boardNotKnown, it.ways.firstOrNull()) }
        val open = rows.count { it.status == BoardStatus.OPEN }
        val order = if (open <= rows.count { it.status != null } - open) OPEN_FIRST else NOT_OPEN_FIRST
        return rows.sortedBy { order.indexOf(it.status) }
    }

    /** Whose word it is and how old, for the skier to judge. Always says when the age isn't known. */
    fun source(now: Double, sp: Speech): String {
        val who = thirdParty ?: sp.texts.boardTheResort
        return if (updatedAt != null) sp.texts.boardSaysUpdated(who = who, age = LiveReportStyle.age(now - updatedAt, sp))
        else sp.texts.boardSaysChecked(who = who, age = LiveReportStyle.age(now - checkedAt, sp))
    }

    /** What the link to [page] says: "infoalpin.ro". */
    val pageName: String? = page?.removePrefix("https://")?.takeWhile { it !in "/?#" }?.removePrefix("www.")

    private fun local(t: Double) = Instant.fromEpochMilliseconds((t * 1000).toLong()).toLocalDateTime(zone)
    private fun minutes(t: Double) = local(t).let { it.hour * 60 + it.minute }
    private fun sameDay(now: Double) = local(now).date == local(checkedAt).date
    private fun hoursOf(item: BoardItem): DayHours = item.ways.firstNotNullOfOrNull { hours?.lifts?.get(it) } ?: hours!!.area
    /** The first time after the answer that it's [minutes] after midnight there. */
    private fun nextOpening(minutes: Int): Double {
        val at = minutes(saidAt)
        return saidAt + (if (minutes > at) minutes - at else minutes - at + 24 * 60) * 60.0
    }

    companion object {
        private val NOT_OPEN_FIRST = listOf(BoardStatus.CLOSED, BoardStatus.HOLD, BoardStatus.SCHEDULED, BoardStatus.OPEN, null)
        private val OPEN_FIRST = listOf(BoardStatus.OPEN, BoardStatus.SCHEDULED, BoardStatus.HOLD, BoardStatus.CLOSED, null)
        /** A plain web address: no sign-in part or port, which could make it look like another site's. */
        private val WEB_PAGE = Regex("""https://[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+([/?#]\S*)?""")
        /** An answer older than this says nothing about now (s). */
        const val GOOD_FOR = 3 * 3600.0

        /** The server's answer, or null when there's no status for this ski area (or it can't be read). */
        fun parse(body: String): LiveBoard? = runCatching {
            val o = Json.parseToJsonElement(body).jsonObject
            val s = o["status"] as? JsonObject ?: return null
            val items = (s["items"] as JsonArray).mapNotNull { e ->
                val i = e as? JsonObject ?: return@mapNotNull null
                val said = i.text("status")
                BoardItem(i.text("id") ?: return@mapNotNull null, i.text("name") ?: return@mapNotNull null, i.text("kind") == "lift",
                    BoardStatus.entries.firstOrNull { it.key == said }, (i["ways"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
                    i.number("closedUntil"), i.text("opens")?.let(::clock), i.number("riddenAt"))
            }
            LiveBoard(o.text("area") ?: return null, s.text("thirdParty"),
                s.text("source")?.takeIf { WEB_PAGE.matches(it) }, s.number("updatedAt"), s.number("checkedAt") ?: return null,
                (s["stale"] as? JsonPrimitive)?.booleanOrNull == true, o.number("now") ?: return null,
                s.text("tz")?.let { runCatching { TimeZone.of(it) }.getOrNull() } ?: TimeZone.currentSystemDefault(),
                items, (s["hours"] as? JsonObject)?.let { hours(it, items) })
        }.getOrNull()

        private fun hours(o: JsonObject, items: List<BoardItem>): BoardHours? {
            val own = (o["lifts"] as? JsonObject).orEmpty()
            return BoardHours(o.text("area")?.let(::span) ?: return null,
                items.filter { it.isLift }.flatMap { i -> own.text(i.id)?.let(::span)?.let { h -> i.ways.map { it to h } }.orEmpty() }.toMap(),
                runCatching { LocalDate.parse(o.text("until").orEmpty()) }.getOrNull() ?: return null)
        }

        private fun Map<String, kotlinx.serialization.json.JsonElement>.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
        private fun Map<String, kotlinx.serialization.json.JsonElement>.number(key: String) = (get(key) as? JsonPrimitive)?.doubleOrNull
        private fun clock(s: String): Int? = Regex("""(\d\d):(\d\d)""").matchEntire(s)?.destructured?.let { (h, m) -> h.toInt() * 60 + m.toInt() }
        private fun span(s: String): DayHours? {
            val (a, b) = s.split('-').takeIf { it.size == 2 } ?: return null
            return DayHours(clock(a) ?: return null, clock(b) ?: return null).takeIf { it.opens < it.closes }
        }
    }
}

/** What a slope's or lift's card says: "Open", and under it whose word that is and how old. */
data class BoardCard(val status: BoardStatus, val title: String, val source: String)

/** One line of the resort page's list. [status] null: not known. [way]: its (first) piece on our map, what a tap on the line opens; null: not on it. */
data class BoardRow(val id: String, val name: String, val status: BoardStatus?, val words: String, val way: String?)

/**
 * The last answer about one ski area, kept on the phone, and when to ask again. [at]: when it came.
 * [here]: I'm at that ski area now; only then does asking let the server start reading the resort's page.
 */
class LiveBoardCache(val area: String, val body: String, val at: Double) {
    val board: LiveBoard? by lazy { LiveBoard.parse(body) }

    /** The server can read this resort's page, but has nothing recent yet: worth asking again soon. */
    private val awaited: Boolean by lazy {
        val reads = runCatching { (Json.parseToJsonElement(body).jsonObject["read"] as? JsonPrimitive)?.booleanOrNull }.getOrNull() == true
        reads && (board?.let { at - it.checkedAt > OLD } ?: true)
    }

    companion object {
        /** The server reads a page every 15 to 30 minutes, so asking more often brings nothing new. */
        const val EVERY = 600.0
        private const val OLD = 35 * 60.0

        /** Time to ask about [area]. [looking]: the app is on screen or guiding; else it's a phone in a pocket. */
        fun due(last: LiveBoardCache?, area: String, here: Boolean, looking: Boolean, now: Double): Boolean {
            if (last == null || last.area != area) return true
            // Just under, so that a round that comes every two or ten minutes isn't missed by a second.
            return now - last.at >= (if (here && looking && last.awaited) 110.0 else EVERY - 10)
        }
    }
}
