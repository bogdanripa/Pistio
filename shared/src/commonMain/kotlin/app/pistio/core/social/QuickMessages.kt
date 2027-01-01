package app.pistio.core.social

import app.pistio.core.Coordinate
import app.pistio.core.Geo
import app.pistio.core.TrackPoint
import app.pistio.core.activity.ActivityKind
import app.pistio.core.events.EventLinks
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay
import app.pistio.core.map.PointOfInterest
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import app.pistio.core.routing.Route
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Messages between friends (server/messages.js). One-tap ones are a code plus, sometimes, a place, a pin or an ETA,
 * so the other phone shows them in its own language and they fit a push. [TEXT] is a typed one, shown as written.
 */
enum class QuickCode(val wire: String, val isPrompt: Boolean) {
    YOU_OK("you_ok", true),
    LUNCH("lunch", true),
    HAD_LUNCH("had_lunch", true),
    WHICH_LIFT("which_lift", true),
    ETA("eta", true),
    ON_MY_WAY("on_my_way", true),
    APRES("apres", true),
    MEET_AT("meet_at", true),
    WAIT_FOR_ME("wait_for_me", true),
    ILL_WAIT("ill_wait", true),
    WHERE("where", true),
    IM_OK("im_ok", false),
    NEED_HELP("need_help", false),
    YES("yes", false),
    NOT_YET("not_yet", false),
    NOT_NOW("not_now", false),
    ETA_MIN("eta_min", false),
    OK_WAITING("ok_waiting", false),
    GO_AHEAD("go_ahead", false),
    SEE_YOU("see_you", false),
    ON_LIFT("on_lift", false),
    HERE("here", false),
    OK("ok", false),
    /** "Write your own": the words are in [QuickMessage.text]. Never a button of its own. */
    TEXT("text", false);

    /** Rings even mid-run (every other message is silent while the friend skis). */
    val urgent: Boolean get() = this == NEED_HELP

    companion object {
        fun of(wire: String?): QuickCode? = entries.firstOrNull { it.wire == wire }
    }
}

/** How a place is said: "at the bottom of Fortini", "at the top of Fortini", "at Cabana", "on 53 Lupului". */
object QuickPlaceKind {
    const val HUT = "hut"
    const val LIFT_BOTTOM = "lift_bottom"
    const val LIFT_TOP = "lift_top"
    const val WAY = "way"
}

/** How far a message of mine has got: its checkmarks. In a group, how far with everyone. */
enum class Receipt { SENT, DELIVERED, READ }

/**
 * One message. [state] lives on this phone only: "pending" (waiting for a connection), "sent", "delivered", "read",
 * "failed", "refused" (words the server won't pass on).
 */
@Serializable
data class QuickMessage(
    val id: String,
    val fromId: String,
    val toId: String = "",
    val code: String,
    val place: String? = null,
    val placeKind: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val etaMin: Int? = null,
    val replyTo: String? = null,
    /** When it was tapped (epoch s). */
    val at: Double,
    val state: String? = null,
    /** What someone typed ([QuickCode.TEXT] only). */
    val text: String? = null,
    /** Written to this group ([toId] is empty then). */
    val groupId: String? = null,
    /** When the server got it, by its clock: what "read up to" compares with. Null until the server has it. */
    val createdAt: Double? = null,
) {
    val quickCode: QuickCode? get() = QuickCode.of(code)
    val pin: Coordinate? get() = if (lat != null && lon != null) Coordinate(lat, lon).takeIf { it.isValid } else null
    val isPending: Boolean get() = state == PENDING
    val isFailed: Boolean get() = state == FAILED || state == REFUSED
    val isTyped: Boolean get() = code == QuickCode.TEXT.wire

    /** The meet-up this line stands for, in its group's chat ([MeetUps.chatMessage]). */
    val meetUpId: String? get() = id.takeIf { groupId != null && it.startsWith(MeetUps.MESSAGE_PREFIX) }?.removePrefix(MeetUps.MESSAGE_PREFIX)

    /** Its checkmarks, when it's mine; null while it waits for signal or when it wasn't sent. */
    val receipt: Receipt? get() = when (state) {
        PENDING, FAILED, REFUSED -> null
        DELIVERED -> Receipt.DELIVERED
        READ -> Receipt.READ
        else -> Receipt.SENT
    }
    fun other(meId: String): String = if (fromId == meId) toId else fromId

    /** The same, written to a group instead of one person. */
    fun toGroup(id: String): QuickMessage = copy(toId = "", groupId = id)

    /** The conversation it belongs to ([ChatKey]). */
    fun chat(meId: String): String = groupId?.let { ChatKey.group(it) } ?: ChatKey.person(other(meId))

    companion object {
        const val PENDING = "pending"
        const val SENT = "sent"
        const val DELIVERED = "delivered"
        const val READ = "read"
        const val FAILED = "failed"
        const val REFUSED = "refused"
    }
}

/** A place to name in a message, with its pin. */
data class QuickSpot(val name: String, val kind: String, val lat: Double, val lon: Double) {
    val coordinate: Coordinate get() = Coordinate(lat, lon)
}

/** One button: what it says, and the message it sends. */
data class QuickSuggestion(
    val code: QuickCode,
    val label: String,
    val spot: QuickSpot? = null,
    val etaMin: Int? = null,
    val replyTo: String? = null,
    /** A reply to their last message (drawn first, a little stronger). */
    val isReply: Boolean = false,
) {
    fun message(id: String, fromId: String, toId: String, now: Double): QuickMessage = QuickMessage(
        id = id, fromId = fromId, toId = toId, code = code.wire,
        place = spot?.name?.takeIf { it.isNotBlank() }, placeKind = spot?.takeIf { it.name.isNotBlank() }?.kind,
        lat = spot?.lat, lon = spot?.lon, etaMin = etaMin, replyTo = replyTo, at = now, state = QuickMessage.PENDING,
    )
}

/** The friend, as the live-locations poll last saw them. */
data class QuickFriendNow(
    val position: Coordinate?,
    val activity: ActivityKind?,
    /** Their position is recent and they're sharing it. */
    val fresh: Boolean,
    /** Seconds they've stood on the same spot (server `stillSince`), null when moving or unknown. */
    val stillForS: Double?,
    val heading: HeadingTo?,
)

/** Me, now. */
data class QuickMeNow(
    val position: Coordinate?,
    val activity: ActivityKind?,
    /** Seconds I've stood on the same spot ([QuickMessages.stillFor]), null when moving or unknown. */
    val stillForS: Double?,
    /** The route I'm following, if any. */
    val route: Route?,
    /** That route goes to this friend ("Take me to Sergiu"). */
    val navigatingToFriend: Boolean,
    /** How long to get to them (the sheet's route, or the navigation's remaining time), s. */
    val etaToFriendS: Double?,
    /** Where I'm navigating to (for "ETA?" → "In ~6 min"). */
    val heading: HeadingTo?,
)

/** What [QuickMessages] worked out about the two of us (exposed for tests and for drawing the pin). */
data class QuickFacts(
    val friendStoppedOnSlope: Boolean,
    val friendNearHut: QuickSpot?,
    val friendLift: MapWay?,
    val friendAheadOnMyRoute: Boolean,
    /** The bottom of the next lift on my route, when the friend is at it. */
    val friendAtMyNextLift: QuickSpot?,
    /** They're above me on the mountain (behind, on the way down). */
    val friendBehindMe: Boolean,
    val meStopped: Boolean,
    /** The closest named lift end or hut to me (where "I'll wait for you"), and to them. */
    val mySpot: QuickSpot?,
    val friendSpot: QuickSpot?,
    /** A good place to meet: the lift end or hut closest to halfway between us. */
    val meetSpot: QuickSpot?,
    val minuteOfDay: Int,
)

/**
 * "When tapping a friend, contextual messages, one tap away each." Which 3–4 to offer, what each one says in
 * either language, and the replies the other phone offers. Pure logic; the apps draw the buttons and the thread.
 *
 * Prompts, most relevant first (each at most once, not one I sent in the last [REPEAT_S]):
 *  - they've stood on a slope for [STILL_S] (not at a hut, not on a lift) → "You OK? 🙂"
 *  - I'm navigating to them → "On my way · ~6 min"
 *  - they're ahead on my route, or at the bottom of the lift I'm heading to, or (no route) stopped below me while I
 *    ski down → "Wait for me (at the bottom of X)"
 *  - I've stopped and they're above me (still coming down) → "I'll wait for you (at X)"
 *  - lunch time ([LUNCH_FROM]–[LUNCH_TO]): at a hut → "Lunch at Cabana?", later on → "Had lunch?", else "Lunch?"
 *  - on a lift → "Meet at the top of X?" when the lift is known, else "Which lift?"
 *  - heading somewhere → "ETA?"
 *  - late afternoon (from [APRES_FROM]) → "Après?"
 *  - "Meet at <the lift or hut halfway>?" with its pin; "Where are you?" when their position is old or hidden.
 *
 * Replies: when their last message is a question less than [REPLY_WINDOW_S] old and I haven't answered, its replies
 * come first ("You OK?" → "I'm OK 👍", "Need help", "📍 here"; "ETA?" → "In ~6 min", …), topped up with prompts.
 */
object QuickMessages {
    const val MAX = 4
    /** Longest typed message (server/messages.js MAX_TEXT). */
    const val MAX_TEXT = 140
    const val STILL_S = 120.0
    const val ME_STILL_S = 45.0
    const val REPLY_WINDOW_S = 30 * 60.0
    const val REPEAT_S = 10 * 60.0
    const val LUNCH_FROM = 11 * 60 + 30
    const val LUNCH_TO = 14 * 60
    const val HAD_LUNCH_FROM = 12 * 60 + 45
    const val APRES_FROM = 15 * 60 + 30
    const val APRES_TO = 20 * 60
    private const val HUT_M = 120.0
    private const val SPOT_M = 200.0
    private const val MEET_M = 1500.0
    private const val ON_ROUTE_M = 60.0
    private const val AT_LIFT_M = 80.0
    private const val BEHIND_M = 40.0
    private const val SAME_SPOT_M = 25.0

    /** Messages kept on the phone (the server keeps 14 days too). */
    const val KEEP_S = 14 * 86_400.0

    // The words.

    private fun at(place: String?, kind: String?, sp: Speech): String {
        if (place == null) return ""
        return when (kind) {
            QuickPlaceKind.LIFT_BOTTOM -> sp.texts.atTheBottomOf(place)
            QuickPlaceKind.LIFT_TOP -> sp.texts.atTheTopOf(place)
            QuickPlaceKind.WAY -> sp.texts.onPart(place)
            else -> sp.texts.atPart(place).let { if (repeatsWord(it, place)) " $place" else it }
        }
    }

    /** " la La ceaunu' crăpat": the place's name already starts with the word put before it (same rule as server/messages.js). */
    internal fun repeatsWord(part: String, place: String): Boolean {
        val word = part.substringBefore(place).trim()
        return word.isNotEmpty() && word.any { it.isLetter() } && place.trim().lowercase().startsWith(word.lowercase() + " ")
    }

    /** What a message says (same words as server/messages.js messageText, which the push uses). */
    fun text(code: QuickCode, place: String?, placeKind: String?, etaMin: Int?, sp: Speech): String = when (code) {
        QuickCode.YOU_OK -> sp.texts.youOk
        QuickCode.LUNCH -> if (place != null) sp.texts.lunch(at(place, placeKind, sp)) else sp.texts.lunchQuestion
        QuickCode.HAD_LUNCH -> sp.texts.hadLunch
        QuickCode.WHICH_LIFT -> sp.texts.whichLift
        QuickCode.ETA -> sp.texts.eta
        QuickCode.ON_MY_WAY -> sp.texts.onMyWay + (etaMin?.let { " · ~$it min" } ?: "")
        QuickCode.APRES -> sp.texts.aprS
        QuickCode.MEET_AT -> if (place != null) sp.texts.meet(at(place, placeKind, sp)) else sp.texts.meetUpQuestion
        QuickCode.WAIT_FOR_ME -> sp.texts.waitForMe + at(place, placeKind, sp)
        QuickCode.ILL_WAIT -> sp.texts.illWaitForYou + at(place, placeKind, sp)
        QuickCode.WHERE -> sp.texts.whereAreYou
        QuickCode.IM_OK -> sp.texts.imOk
        QuickCode.NEED_HELP -> sp.texts.needHelp
        QuickCode.YES -> sp.texts.yesLabel
        QuickCode.NOT_YET -> sp.texts.notYet
        QuickCode.NOT_NOW -> sp.texts.notNow
        QuickCode.ETA_MIN -> etaMin?.let { sp.texts.inMin(it) } ?: sp.texts.soon
        QuickCode.OK_WAITING -> sp.texts.okWaiting
        QuickCode.GO_AHEAD -> sp.texts.goAheadDontWait
        QuickCode.SEE_YOU -> sp.texts.seeYouThere
        QuickCode.ON_LIFT -> if (place != null) sp.texts.onWithPlace(place) else sp.texts.onADragLift
        QuickCode.HERE -> if (place != null) sp.texts.im(at(place, placeKind, sp)) else sp.texts.heresWhereIAm
        QuickCode.OK -> "OK 👍"
        QuickCode.TEXT -> sp.texts.messageTitle
    }

    fun text(m: QuickMessage, sp: Speech): String = when {
        // An event says what and when; its link is behind the tap.
        m.isTyped -> m.text?.let(EventLinks::inMessage)?.words?.ifEmpty { null } ?: m.text.orEmpty()
        // Not a question: everyone is being guided there. (Apps from before this show "Meet at Rifugio Graffer?".)
        m.meetUpId != null && m.place != null -> sp.texts.meetingPointIs(m.place)
        m.groupId != null -> m.quickCode?.let { groupText(it, m.place, m.placeKind, m.etaMin, sp) } ?: ""
        else -> m.quickCode?.let { text(it, m.place, m.placeKind, m.etaMin, sp) } ?: ""
    }

    /** The same words said to several people: Romanian has its own forms (server/messages.js groupText). */
    fun groupText(code: QuickCode, place: String?, placeKind: String?, etaMin: Int?, sp: Speech): String {
        val one = text(code, place, placeKind, etaMin, sp)
        return when (code) {
            QuickCode.YOU_OK -> sp.texts.youOkTitle
            QuickCode.HAD_LUNCH -> sp.texts.hadLunchQuestion
            QuickCode.WHICH_LIFT -> sp.texts.whichLiftQuestion
            QuickCode.ETA -> sp.texts.etaCaps
            QuickCode.WHERE -> sp.texts.whereAreYouQuestion
            QuickCode.GO_AHEAD -> sp.texts.goAheadDontWaitTitle
            QuickCode.ON_MY_WAY -> sp.texts.onMyWayTitle + (etaMin?.let { " · ~$it min" } ?: "")
            QuickCode.WAIT_FOR_ME -> sp.texts.waitForMeTitle + at(place, placeKind, sp)
            QuickCode.ILL_WAIT -> sp.texts.illWaitForYouTitle + at(place, placeKind, sp)
            else -> one
        }
    }

    /** Under a message of mine: "Waiting for signal" / "Not sent". Null once it's sent. */
    fun stateLine(m: QuickMessage, sp: Speech): String? = when (m.state) {
        QuickMessage.PENDING -> sp.texts.sendsWhenTheresSignal
        QuickMessage.FAILED -> sp.texts.notSent
        QuickMessage.REFUSED -> sp.texts.notSentKeepItFriendly
        else -> null
    }

    /** The checkmarks, for screen readers. */
    fun receiptWord(r: Receipt, sp: Speech): String = when (r) {
        Receipt.SENT -> sp.texts.messageSent
        Receipt.DELIVERED -> sp.texts.messageDelivered
        Receipt.READ -> sp.texts.messageRead
    }

    /**
     * While a chat is open and something of mine in it isn't read yet: ask the server after this many seconds, each
     * wait longer than the last, then stop (about 15 minutes). A new message starts over. Nothing runs with the chat closed.
     */
    val RECEIPT_WAITS_S: List<Int> = listOf(1, 3, 8, 15, 30, 60, 120, 240, 480)

    /** POST /api/message-receipts body: a push brought this one. */
    fun receivedBody(id: String): String = json.encodeToString(JsonObject.serializer(), buildJsonObject {
        put("ids", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive(id))))
    })

    fun sectionTitle(sp: Speech): String = sp.texts.quickMessage

    /** The notification channel name (Android). */
    fun channelName(sp: Speech, urgent: Boolean): String =
        if (urgent) sp.texts.friendsAskingForHelp else sp.texts.messagesFromFriends

    // The context.

    /**
     * Test hook (tools/replay only): a replayed day's clock minus the wall clock, so "Lunch?" follows the replayed
     * day's time of day rather than the Mac's. Always 0 otherwise.
     */
    var replayClockShiftS: Double = 0.0

    private fun minuteOfDay(now: Double, zone: TimeZone): Int {
        val t = Instant.fromEpochMilliseconds(((now + replayClockShiftS) * 1000).toLong()).toLocalDateTime(zone)
        return t.hour * 60 + t.minute
    }

    /** "Fortini" for a lift, "53 Lupului" for a slope: names that read the same in any language. */
    fun placeName(way: MapWay): String =
        (if (way.isLift) way.name ?: way.ref else listOfNotNull(way.refBesideName, way.name).joinToString(" ").ifEmpty { null }) ?: way.displayName

    private fun huts(map: ResortMap): List<PointOfInterest> =
        map.pointsOfInterest.filter { (it.kind == PointOfInterest.Kind.RESTAURANT || it.kind == PointOfInterest.Kind.BAR) && it.name != null }

    /** Named lift ends and huts, the places people meet at. */
    fun spots(map: ResortMap): List<QuickSpot> {
        val lifts = map.ways.values.filter { it.isLift && it.isNamed && !it.closedForGood && it.geometry.size >= 2 }.flatMap { w ->
            val n = placeName(w)
            listOf(
                QuickSpot(n, QuickPlaceKind.LIFT_BOTTOM, w.geometry.first().latitude, w.geometry.first().longitude),
                QuickSpot(n, QuickPlaceKind.LIFT_TOP, w.geometry.last().latitude, w.geometry.last().longitude),
            )
        }
        return lifts + huts(map).map { QuickSpot(it.name!!, QuickPlaceKind.HUT, it.coordinate.latitude, it.coordinate.longitude) }
    }

    private fun nearest(spots: List<QuickSpot>, to: Coordinate, within: Double): QuickSpot? =
        spots.map { it to it.coordinate.distanceTo(to) }.filter { it.second <= within }.minByOrNull { it.second }?.first

    private fun height(map: ResortMap, c: Coordinate): Double? {
        val n = map.nearestNode(c) ?: return null
        if (map.nodes[n].distanceTo(c) > 300) return null
        return map.elevation.relativeHeight(n)
    }

    /** Index of the route point closest to [c]. */
    private fun indexOn(route: Route, c: Coordinate): Int =
        route.geometry.indices.minByOrNull { route.geometry[it].distanceTo(c) } ?: 0

    fun facts(map: ResortMap?, me: QuickMeNow, friend: QuickFriendNow, now: Double, zone: TimeZone): QuickFacts {
        val fp = friend.position?.takeIf { friend.fresh && it.isValid }
        val mp = me.position?.takeIf { it.isValid }
        val spots = map?.let { spots(it) }.orEmpty()
        val hut = fp?.let { p -> nearest(spots.filter { it.kind == QuickPlaceKind.HUT }, p, HUT_M) }
        val lift = if (fp != null && map != null && friend.activity == ActivityKind.LIFT)
            map.nearestWay(fp, 60.0)?.takeIf { it.isLift && it.isNamed } else null
        val still = fp != null && friend.activity != ActivityKind.LIFT && (friend.stillForS ?: 0.0) >= STILL_S

        var ahead = false
        var atNextLift: QuickSpot? = null
        val route = me.route
        if (route != null && fp != null && mp != null && route.geometry.size >= 2 && !me.navigatingToFriend) {
            val mine = indexOn(route, mp)
            if (fp.distanceTo(mp) > AT_LIFT_M) {
                for (i in max(mine, 0) until route.geometry.size - 1) {
                    if (Geo.distanceToSegment(fp, route.geometry[i], route.geometry[i + 1]) <= ON_ROUTE_M) { ahead = true; break }
                }
            }
            val next = route.steps.firstOrNull { it.type == WayType.LIFT && !it.riding && it.startIndex >= mine }
            if (next != null) {
                val bottom = route.geometry[next.startIndex.coerceIn(0, route.geometry.lastIndex)]
                if (fp.distanceTo(bottom) <= AT_LIFT_M) {
                    val name = map?.ways?.get(next.wayId)?.let { placeName(it) } ?: next.title
                    atNextLift = QuickSpot(name, QuickPlaceKind.LIFT_BOTTOM, bottom.latitude, bottom.longitude)
                }
            }
        }
        val drop = if (map != null && fp != null && mp != null && fp.distanceTo(mp) in 30.0..4000.0) {
            val hf = height(map, fp); val hm = height(map, mp)
            if (hf != null && hm != null) hf - hm else null
        } else null
        val behind = drop != null && drop >= BEHIND_M
        // No route: skiing down towards them while they've stopped below me is "ahead" too.
        val belowWaiting = route == null && drop != null && drop <= -BEHIND_M && me.activity == ActivityKind.SKIING &&
            friend.activity == ActivityKind.STOPPED
        val meStopped = mp != null && (me.stillForS ?: 0.0) >= ME_STILL_S && me.activity != ActivityKind.LIFT
        val mid = when {
            fp != null && mp != null -> Coordinate((fp.latitude + mp.latitude) / 2, (fp.longitude + mp.longitude) / 2)
            else -> fp ?: mp
        }
        return QuickFacts(
            friendStoppedOnSlope = still && hut == null,
            friendNearHut = hut,
            friendLift = lift,
            friendAheadOnMyRoute = ahead || atNextLift != null || belowWaiting,
            friendAtMyNextLift = atNextLift,
            friendBehindMe = behind,
            meStopped = meStopped,
            mySpot = mp?.let { nearest(spots, it, SPOT_M) },
            friendSpot = fp?.let { nearest(spots, it, SPOT_M) },
            meetSpot = mid?.let { nearest(spots, it, MEET_M) },
            minuteOfDay = minuteOfDay(now, zone),
        )
    }

    private fun minutes(s: Double?): Int? = s?.takeIf { it >= 0 }?.let { max(1, (it / 60).roundToInt()) }

    /** My ETA as an answer: to where I'm navigating when I am, otherwise to them. */
    private fun myEta(me: QuickMeNow, now: Double): Int? =
        me.heading?.etaAt?.let { minutes(it - now) } ?: minutes(me.etaToFriendS)

    /** "📍 here": my place, or the slope I'm on, with my pin. */
    private fun here(me: QuickMeNow, facts: QuickFacts, map: ResortMap?): QuickSpot? {
        val p = me.position?.takeIf { it.isValid } ?: return null
        facts.mySpot?.let { return it.copy(lat = p.latitude, lon = p.longitude) }
        val way = map?.nearestWay(p, 50.0)
        return way?.let { QuickSpot(placeName(it), QuickPlaceKind.WAY, p.latitude, p.longitude) }
            ?: QuickSpot("", QuickPlaceKind.WAY, p.latitude, p.longitude)
    }

    /** What they last wrote that I haven't answered, if it's recent: a question, "Need help", or something typed. */
    fun pendingQuestion(thread: List<QuickMessage>, meId: String, now: Double): QuickMessage? {
        val last = thread.maxByOrNull { it.at } ?: return null
        if (last.fromId == meId || now - last.at > REPLY_WINDOW_S) return null
        val c = last.quickCode ?: return null
        return last.takeIf { c.isPrompt || c == QuickCode.NEED_HELP || c == QuickCode.TEXT }
    }

    /** The buttons to show: replies to their open question first, then prompts; at most [MAX]. */
    fun suggest(
        map: ResortMap?, me: QuickMeNow, friend: QuickFriendNow, thread: List<QuickMessage>, meId: String,
        now: Double, zone: TimeZone, sp: Speech,
    ): List<QuickSuggestion> {
        val f = facts(map, me, friend, now, zone)
        val out = mutableListOf<QuickSuggestion>()
        fun add(code: QuickCode, spot: QuickSpot? = null, eta: Int? = null, replyTo: String? = null) {
            if (out.size >= MAX || out.any { it.code == code }) return
            val place = spot?.name?.takeIf { it.isNotBlank() }
            out += QuickSuggestion(code, text(code, place, spot?.kind, eta, sp), spot, eta, replyTo, isReply = replyTo != null)
        }

        pendingQuestion(thread, meId, now)?.let { q ->
            val eta = myEta(me, now)
            val here = here(me, f, map)
            val r = q.id
            when (q.quickCode) {
                QuickCode.YOU_OK -> { add(QuickCode.IM_OK, replyTo = r); add(QuickCode.NEED_HELP, here, replyTo = r); here?.let { add(QuickCode.HERE, it, replyTo = r) } }
                QuickCode.LUNCH -> { add(QuickCode.YES, replyTo = r); add(QuickCode.NOT_NOW, replyTo = r); eta?.let { add(QuickCode.ETA_MIN, eta = it, replyTo = r) } }
                QuickCode.HAD_LUNCH -> { add(QuickCode.YES, replyTo = r); add(QuickCode.NOT_YET, replyTo = r) }
                QuickCode.WHICH_LIFT, QuickCode.WHERE -> {
                    val lift = me.position?.takeIf { me.activity == ActivityKind.LIFT }?.let { p -> map?.nearestWay(p, 60.0)?.takeIf { it.isLift && it.isNamed } }
                    val p = me.position
                    if (lift != null && p != null) add(QuickCode.ON_LIFT, QuickSpot(placeName(lift), QuickPlaceKind.WAY, p.latitude, p.longitude), replyTo = r)
                    here?.let { add(QuickCode.HERE, it, replyTo = r) }
                }
                QuickCode.ETA -> { add(QuickCode.ETA_MIN, eta = eta, replyTo = r); add(QuickCode.ON_MY_WAY, eta = eta, replyTo = r); here?.let { add(QuickCode.HERE, it, replyTo = r) } }
                QuickCode.ON_MY_WAY -> { add(QuickCode.OK_WAITING, replyTo = r); add(QuickCode.GO_AHEAD, replyTo = r) }
                QuickCode.APRES -> { add(QuickCode.YES, replyTo = r); add(QuickCode.NOT_NOW, replyTo = r) }
                QuickCode.MEET_AT -> { add(QuickCode.SEE_YOU, replyTo = r); eta?.let { add(QuickCode.ETA_MIN, eta = it, replyTo = r) }; add(QuickCode.NOT_NOW, replyTo = r) }
                QuickCode.WAIT_FOR_ME -> { add(QuickCode.OK_WAITING, f.mySpot, replyTo = r); add(QuickCode.GO_AHEAD, replyTo = r) }
                QuickCode.ILL_WAIT -> { add(QuickCode.ON_MY_WAY, eta = eta, replyTo = r); add(QuickCode.GO_AHEAD, replyTo = r) }
                QuickCode.NEED_HELP -> { add(QuickCode.ON_MY_WAY, eta = eta, replyTo = r); add(QuickCode.OK, replyTo = r) }
                // Anything typed: we can't know what it asks, so only what fits most of it.
                QuickCode.TEXT -> { add(QuickCode.OK, replyTo = r); add(QuickCode.NOT_NOW, replyTo = r) }
                else -> {}
            }
        }

        val recent = thread.filter { it.fromId == meId && now - it.at < REPEAT_S }.mapNotNull { it.quickCode }.toSet()
        fun prompt(code: QuickCode, spot: QuickSpot? = null, eta: Int? = null) { if (code !in recent) add(code, spot, eta) }

        val m = f.minuteOfDay
        if (f.friendStoppedOnSlope) prompt(QuickCode.YOU_OK)
        if (me.navigatingToFriend) prompt(QuickCode.ON_MY_WAY, eta = minutes(me.etaToFriendS))
        if (f.friendAheadOnMyRoute) prompt(QuickCode.WAIT_FOR_ME, f.friendAtMyNextLift ?: f.friendSpot)
        if (f.meStopped && f.friendBehindMe) prompt(QuickCode.ILL_WAIT, f.mySpot)
        if (m in LUNCH_FROM until LUNCH_TO) {
            when {
                f.friendNearHut != null -> prompt(QuickCode.LUNCH, f.friendNearHut)
                m >= HAD_LUNCH_FROM -> prompt(QuickCode.HAD_LUNCH)
                else -> prompt(QuickCode.LUNCH)
            }
        }
        if (friend.fresh && friend.activity == ActivityKind.LIFT) {
            val l = f.friendLift
            if (l != null) prompt(QuickCode.MEET_AT, QuickSpot(placeName(l), QuickPlaceKind.LIFT_TOP, l.geometry.last().latitude, l.geometry.last().longitude))
            else prompt(QuickCode.WHICH_LIFT)
        }
        if (friend.heading != null && !me.navigatingToFriend) prompt(QuickCode.ETA)
        if (m in APRES_FROM until APRES_TO) prompt(QuickCode.APRES)
        if (!friend.fresh) prompt(QuickCode.WHERE)
        f.meetSpot?.let { prompt(QuickCode.MEET_AT, it) }
        prompt(QuickCode.WHERE)
        prompt(QuickCode.ON_MY_WAY, eta = minutes(me.etaToFriendS))
        return out
    }

    /**
     * The buttons in a group: replies to the last thing someone else wrote, then what's worth telling everyone
     * (lunch at lunch time, "Wait for me", "On my way", "Where are you?"). Nobody's position is looked at.
     */
    fun suggestGroup(
        map: ResortMap?, me: QuickMeNow, thread: List<QuickMessage>, meId: String, now: Double, zone: TimeZone, sp: Speech,
    ): List<QuickSuggestion> {
        val nobody = QuickFriendNow(null, null, false, null, null)
        val replies = suggest(map, me, nobody, thread, meId, now, zone, sp).filter { it.isReply }
        val recent = thread.filter { it.fromId == meId && now - it.at < REPEAT_S }.mapNotNull { it.quickCode }.toSet()
        val m = minuteOfDay(now, zone)
        val prompts = listOfNotNull(
            QuickCode.HAD_LUNCH.takeIf { m in HAD_LUNCH_FROM until LUNCH_TO } ?: QuickCode.LUNCH.takeIf { m in LUNCH_FROM until LUNCH_TO },
            QuickCode.APRES.takeIf { m in APRES_FROM until APRES_TO },
            QuickCode.WAIT_FOR_ME, QuickCode.ON_MY_WAY, QuickCode.WHERE, QuickCode.MEET_AT,
        ).filter { it !in recent }.map { QuickSuggestion(it, "") }
        return (replies + prompts).distinctBy { it.code }.take(MAX)
            .map { it.copy(label = groupText(it.code, it.spot?.name?.takeIf { n -> n.isNotBlank() }, it.spot?.kind, it.etaMin, sp)) }
    }

    /** For Swift (see [suggest]). */
    fun suggestGroup(map: ResortMap?, me: QuickMeNow, thread: List<QuickMessage>, meId: String, now: Double, sp: Speech): List<QuickSuggestion> =
        suggestGroup(map, me, thread, meId, now, TimeZone.currentSystemDefault(), sp)

    /** For Swift, which can't use kotlinx TimeZone easily: the phone's time zone. */
    fun suggest(map: ResortMap?, me: QuickMeNow, friend: QuickFriendNow, thread: List<QuickMessage>, meId: String, now: Double, sp: Speech): List<QuickSuggestion> =
        suggest(map, me, friend, thread, meId, now, TimeZone.currentSystemDefault(), sp)

    /** How long I've stood on the same spot, from my latest track points (oldest first); null when moving. */
    fun stillFor(recent: List<TrackPoint>, now: Double): Double? {
        val last = recent.lastOrNull() ?: return null
        if (now - last.time > 120) return null
        var since = last.time
        for (i in recent.indices.reversed()) {
            if (recent[i].coordinate.distanceTo(last.coordinate) > SAME_SPOT_M) break
            since = recent[i].time
        }
        val s = now - since
        return s.takeIf { it >= 1 }
    }

    // Sending and receiving.

    fun newId(): String = "m" + (1..3).joinToString("") { Random.nextLong().toULong().toString(36) }.take(24)

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    /** What fits in the box: [MAX_TEXT] long, one line, never half an emoji. */
    fun limit(text: String): String {
        val s = text.replace('\n', ' ')
        return if (s.length <= MAX_TEXT) s else s.take(MAX_TEXT).let { if (it.last().isHighSurrogate()) it.dropLast(1) else it }
    }

    /** What I typed, as a message to [toId]: one line, nothing around it. Null when there's nothing to send. */
    fun typed(text: String, id: String, fromId: String, toId: String, now: Double): QuickMessage? {
        val s = limit(text).trim().replace(Regex("\\s+"), " ")
        if (s.isEmpty()) return null
        return QuickMessage(id = id, fromId = fromId, toId = toId, code = QuickCode.TEXT.wire, at = now, state = QuickMessage.PENDING, text = s)
    }

    /** POST /api/messages body (POST /api/group-messages for a group's). */
    fun body(m: QuickMessage): String = json.encodeToString(JsonObject.serializer(), buildJsonObject {
        put("id", m.id)
        if (m.groupId != null) put("groupId", m.groupId) else put("toId", m.toId)
        put("code", m.code)
        m.place?.takeIf { it.isNotBlank() }?.let { put("place", it) }
        m.placeKind?.let { put("placeKind", it) }
        m.lat?.let { put("lat", it) }
        m.lon?.let { put("lon", it) }
        m.etaMin?.let { put("etaMin", it) }
        m.replyTo?.let { put("replyTo", it) }
        m.text?.let { put("text", it) }
        put("at", m.at)
    })

    /** The id inside a queued POST /api/messages body (to mark it sent or failed). */
    fun idOf(body: String): String? = runCatching {
        json.decodeFromString(JsonObject.serializer(), body)["id"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
    }.getOrNull()

    @Serializable
    private data class Reply(val messages: List<QuickMessage> = emptyList(), val texts: List<QuickMessage> = emptyList(),
        val groupMessages: List<QuickMessage> = emptyList())

    /** The `messages` (one-tap), `texts` (typed) and `groupMessages` of GET /api/social. */
    fun decodeServer(s: String?): List<QuickMessage> =
        s?.let { runCatching { json.decodeFromString(Reply.serializer(), it).let { r -> r.messages + r.texts + r.groupMessages } }.getOrNull() }.orEmpty()

    /** A `friend_message` or `group_message` push's data (all strings), or null when it's neither. */
    fun fromPush(data: Map<String, String>): QuickMessage? {
        val group = data["kind"] == "group_message"
        if (!group && data["kind"] != "friend_message") return null
        val id = data["id"] ?: return null
        val from = data["fromId"] ?: return null
        val to = if (group) "" else data["toId"] ?: return null
        val groupId = if (group) data["groupId"] ?: return null else null
        val code = data["code"]?.takeIf { QuickCode.of(it) != null } ?: return null
        val text = data["text"]?.takeIf { it.isNotBlank() }
        if (code == QuickCode.TEXT.wire && text == null) return null
        return QuickMessage(id, from, to, code, data["place"], data["placeKind"], data["lat"]?.toDoubleOrNull(), data["lon"]?.toDoubleOrNull(),
            data["etaMin"]?.toDoubleOrNull()?.toInt(), data["replyTo"], data["at"]?.toDoubleOrNull() ?: 0.0, QuickMessage.SENT, text,
            groupId, data["createdAt"]?.toDoubleOrNull())
    }
}

/**
 * The messages on this phone, one-to-one and in groups: mine waiting for a connection (sent through the app's
 * UploadQueue, kind [KIND] or [GROUP_KIND]) and everything the server or a push brought. Also up to where I've read
 * each chat, so the red numbers are right without asking the server. Saved with [encode]; not thread-safe.
 */
class QuickInbox {
    private val list = mutableListOf<QuickMessage>()
    /** [ChatKey] to the [QuickMessage.createdAt] I've read up to. */
    private val reads = mutableMapOf<String, Double>()
    /** Nothing from before this counts as unread (the server's `unreadFrom`); null until the first sync. */
    private var unreadFrom: Double? = null

    val all: List<QuickMessage> get() = list.toList()

    /** The conversation with [friendId], oldest first, the last [limit]. */
    fun thread(friendId: String, meId: String, limit: Int = 30): List<QuickMessage> =
        list.filter { it.groupId == null && it.other(meId) == friendId }.sortedBy { it.at }.takeLast(limit)

    /** What was written in the group, oldest first, the last [limit]. */
    fun groupThread(groupId: String, limit: Int = 100): List<QuickMessage> =
        list.filter { it.groupId == groupId }.sortedBy { it.at }.takeLast(limit)

    /** A message I just tapped (pending until the server has it). */
    fun add(m: QuickMessage) { list.removeAll { it.id == m.id }; list += m }

    /** From a push: kept unless we have it already. */
    fun received(m: QuickMessage): Boolean {
        if (list.any { it.id == m.id }) return false
        list += m.copy(state = QuickMessage.SENT)
        return true
    }

    /** The server has it. (It may have been delivered already, when that answer took a while.) */
    fun sent(id: String) { if ((list.firstOrNull { it.id == id }?.receipt ?: Receipt.SENT) == Receipt.SENT) mark(id, QuickMessage.SENT) }
    fun failed(id: String) = mark(id, QuickMessage.FAILED)

    /** The server answered [status] and will never take it: 422 is "not these words". */
    fun failed(id: String, status: Int) = mark(id, if (status == 422) QuickMessage.REFUSED else QuickMessage.FAILED)

    /** I blocked [friendId]: the conversation goes from this phone, and what they wrote in groups. */
    fun forget(friendId: String, meId: String) { list.removeAll { if (it.groupId == null) it.other(meId) == friendId else it.fromId == friendId } }

    /** The group's messages and how far I'd read go from this phone (the demo group, before it's filled again). */
    fun forgetGroup(groupId: String) { list.removeAll { it.groupId == groupId }; reads.remove(ChatKey.group(groupId)) }

    private fun mark(id: String, state: String) {
        val i = list.indexOfFirst { it.id == id }
        if (i >= 0) list[i] = list[i].copy(state = state)
    }

    // Checkmarks.

    /** Something I wrote in [chat] lately (the server's answer covers three days) that isn't read yet. */
    fun awaitsReceipt(chat: String, meId: String, now: Double): Boolean =
        list.any { it.fromId == meId && now - it.at < RECEIPTS_S && it.receipt != Receipt.READ && !it.isFailed && it.chat(meId) == chat }

    /** The server's `receipts` ([raw] GET /api/message-receipts or /api/social). They only go up. Returns how many changed. */
    fun receipts(raw: String): Int {
        val marks = runCatching { json.decodeFromString(Marks.serializer(), raw) }.getOrNull()?.receipts.orEmpty()
        var n = 0
        list.indices.forEach { i ->
            val to = when (marks[list[i].id]) { "delivered" -> Receipt.DELIVERED; "read" -> Receipt.READ; else -> return@forEach }
            if ((list[i].receipt ?: Receipt.SENT) >= to) return@forEach
            list[i] = list[i].copy(state = if (to == Receipt.READ) QuickMessage.READ else QuickMessage.DELIVERED)
            n++
        }
        return n
    }

    // Unread.

    private fun stamp(m: QuickMessage): Double = m.createdAt ?: m.at

    private fun isUnread(m: QuickMessage, meId: String): Boolean {
        val from = unreadFrom ?: return false
        return m.fromId != meId && stamp(m) > max(from, reads[m.chat(meId)] ?: 0.0)
    }

    /** [ChatKey] to how many messages I haven't seen; chats with none aren't in it. */
    fun unread(meId: String): Map<String, Int> = list.filter { isUnread(it, meId) }.groupingBy { it.chat(meId) }.eachCount()

    /** The first message of [chat] I haven't seen ("3 new" goes above it). */
    fun firstUnread(chat: String, meId: String): String? =
        list.filter { it.chat(meId) == chat && isUnread(it, meId) }.minByOrNull { it.at }?.id

    /** I'm looking at [chat]: nothing in it is unread. Returns up to where, for the server, or null when nothing was. */
    fun read(chat: String, meId: String): Double? {
        val upTo = list.filter { it.chat(meId) == chat && isUnread(it, meId) }.maxOfOrNull { stamp(it) } ?: return null
        reads[chat] = upTo
        return upTo
    }

    // The server's side.

    /**
     * What the server said ([raw] GET /api/social): the truth for the last 3 days, and what I've read on another phone.
     * Mine still waiting stay; what's older than [QuickMessages.KEEP_S] goes, and so do the conversations with
     * someone who's no longer a friend and in groups I'm no longer in.
     */
    fun merge(raw: String, friendIds: Set<String>, groupIds: Set<String>, meId: String, now: Double) {
        runCatching { json.decodeFromString(Marks.serializer(), raw) }.getOrNull()?.let { m ->
            m.unreadFrom?.let { unreadFrom = it }
            m.reads.forEach { (chat, at) -> reads[chat] = max(at, reads[chat] ?: 0.0) }
        }
        merge(QuickMessages.decodeServer(raw), friendIds, meId, now, groupIds)
        receipts(raw)
    }

    fun merge(server: List<QuickMessage>, friendIds: Set<String>, meId: String, now: Double, groupIds: Set<String> = emptySet()) {
        val byId = server.associateBy { it.id }
        val kept = list.filter { it.id !in byId }
        // The checkmarks known so far stay.
        val marked = list.filter { (it.receipt ?: Receipt.SENT) > Receipt.SENT }.associate { it.id to it.state }
        list.clear()
        list += kept + server.map { it.copy(state = marked[it.id] ?: QuickMessage.SENT) }
        prune(friendIds, meId, now, groupIds)
    }

    fun prune(friendIds: Set<String>, meId: String, now: Double, groupIds: Set<String> = emptySet()) {
        list.removeAll { now - it.at > QuickMessages.KEEP_S || if (it.groupId != null) it.groupId !in groupIds else it.other(meId) !in friendIds }
        if (list.size > MAX) { val drop = list.sortedBy { it.at }.take(list.size - MAX).map { it.id }.toSet(); list.removeAll { it.id in drop } }
        reads.entries.removeAll { now - it.value > QuickMessages.KEEP_S }
    }

    fun encode(): String = json.encodeToString(Saved.serializer(), Saved(list.toList(), reads.toMap(), unreadFrom))

    /** What [encode] wrote, or the plain list of messages older versions saved. */
    fun load(s: String?) {
        if (s.isNullOrBlank()) return
        val saved = runCatching { json.decodeFromString(Saved.serializer(), s) }.getOrNull()
            ?: runCatching { Saved(json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(QuickMessage.serializer()), s)) }.getOrNull() ?: return
        list.clear(); list += saved.messages
        reads.clear(); reads += saved.reads
        unreadFrom = saved.unreadFrom
    }

    @Serializable
    private data class Saved(val messages: List<QuickMessage>, val reads: Map<String, Double> = emptyMap(), val unreadFrom: Double? = null)

    @Serializable
    private data class Marks(val reads: Map<String, Double> = emptyMap(), val unreadFrom: Double? = null, val receipts: Map<String, String> = emptyMap())

    companion object {
        /** UploadQueue kinds: POST /api/messages, /api/group-messages, /api/chat-reads and /api/message-receipts. */
        const val KIND = "messages"
        const val GROUP_KIND = "group-messages"
        const val READ_KIND = "chat-reads"
        const val RECEIVED_KIND = "message-receipts"
        /** How far back the server says how messages did. */
        private const val RECEIPTS_S = 3 * 86_400.0
        /** Everything the account wrote or read that may still wait to be sent. */
        val KINDS = setOf(KIND, GROUP_KIND, READ_KIND, RECEIVED_KIND)
        const val MAX = 1000
        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    }
}
