package app.pistio.core.notify

import app.pistio.core.Coordinate
import app.pistio.core.i18n.Lang
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject

/*
 * Notification settings (More › Notifications) and the words for the notices added in build 27. The server
 * honours the switches for every push (GET/PUT /api/notifications); "Need help" always rings.
 */

/** One switch per type, by the server's key. All on by default. */
enum class NotifyType(val key: String) {
    REQUESTS("requests"), FRIEND_DAYS("friendDays"), MESSAGES("messages"), GROUPS("groups"),
    ARRIVAL("arrival"), BRIEFING("briefing"), SEASON("season"), SNOW("snow"),
    /** The switch over the three after it. */
    EVENTS("events"), EVENTS_NEW("eventsNew"), EVENT_REMINDERS("eventReminders"), EVENT_MESSAGES("eventMessages"), UPDATES("updates");

    fun title(lang: Lang): String {
        return when (this) {
            REQUESTS -> lang.texts.friendRequests
            FRIEND_DAYS -> lang.texts.friendsSkiing
            MESSAGES -> lang.texts.quickMessages
            GROUPS -> lang.texts.groups
            ARRIVAL -> lang.texts.arrivingAtASkiArea
            BRIEFING -> lang.texts.n7AmWeather
            SEASON -> lang.texts.seasonOpening
            SNOW -> lang.texts.freshSnow
            EVENTS -> lang.texts.events
            EVENTS_NEW -> lang.texts.eventsNewNotify
            EVENT_REMINDERS -> lang.texts.eventsGoingNotify
            EVENT_MESSAGES -> lang.texts.eventMessagesNotify
            UPDATES -> lang.texts.aNewAppVersion
        }
    }

    fun detail(lang: Lang): String {
        return when (this) {
            REQUESTS -> lang.texts.someoneWantsToBeFriends
            FRIEND_DAYS -> lang.texts.aFriendStartsSkiingWhere
            MESSAGES -> lang.texts.waitForMeYouOk
            GROUPS -> lang.texts.someoneJoinsOrInvitesYou
            ARRIVAL -> lang.texts.welcomeAndWhoIsAlready
            BRIEFING -> lang.texts.todayVsYesterdayOnMornings
            SEASON -> lang.texts.resortsYouveSkiedOnceA
            SNOW -> lang.texts.resortsFromTheLast30
            EVENTS -> lang.texts.eventsNotifyDetail
            EVENTS_NEW -> lang.texts.eventsNewNotifyDetail
            EVENT_REMINDERS -> lang.texts.eventsGoingNotifyDetail
            EVENT_MESSAGES -> lang.texts.eventMessagesNotifyDetail
            UPDATES -> lang.texts.oneNoticePerNewBuild
        }
    }

    /** Shown under another switch, and only while that one is on. */
    val under: NotifyType? get() = if (this == EVENTS_NEW || this == EVENT_REMINDERS || this == EVENT_MESSAGES) EVENTS else null

    companion object {
        fun needHelpNote(lang: Lang) = lang.texts.needHelpAlertsFromFriends
    }
}

/** GET/PUT /api/notifications. Send only the switch that changed: { "snow": false }. */
@Serializable
data class NotifyPrefs(
    val requests: Boolean = true,
    val friendDays: Boolean = true,
    val messages: Boolean = true,
    val groups: Boolean = true,
    val arrival: Boolean = true,
    val season: Boolean = true,
    val snow: Boolean = true,
    val updates: Boolean = true,
    val briefing: Boolean = true,
    val events: Boolean = true,
    val eventsNew: Boolean = true,
    val eventReminders: Boolean = true,
    val eventMessages: Boolean = true,
) {
    fun isOn(t: NotifyType): Boolean = when (t) {
        NotifyType.REQUESTS -> requests; NotifyType.FRIEND_DAYS -> friendDays; NotifyType.MESSAGES -> messages
        NotifyType.GROUPS -> groups; NotifyType.ARRIVAL -> arrival; NotifyType.SEASON -> season
        NotifyType.SNOW -> snow; NotifyType.UPDATES -> updates
        NotifyType.BRIEFING -> briefing
        NotifyType.EVENTS -> events; NotifyType.EVENTS_NEW -> eventsNew; NotifyType.EVENT_REMINDERS -> eventReminders
        NotifyType.EVENT_MESSAGES -> eventMessages
    }

    /** With the switches I flipped that the server hasn't heard yet: the bodies waiting to go, oldest first. */
    fun withWaiting(bodies: List<String>): NotifyPrefs = bodies.fold(this) { p, body ->
        runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull().orEmpty().entries.fold(p) { q, (key, on) ->
            val t = NotifyType.entries.firstOrNull { it.key == key }
            if (t == null) q else q.with(t, (on as? JsonPrimitive)?.booleanOrNull ?: q.isOn(t))
        }
    }

    fun with(t: NotifyType, on: Boolean): NotifyPrefs = when (t) {
        NotifyType.REQUESTS -> copy(requests = on); NotifyType.FRIEND_DAYS -> copy(friendDays = on)
        NotifyType.MESSAGES -> copy(messages = on); NotifyType.GROUPS -> copy(groups = on)
        NotifyType.ARRIVAL -> copy(arrival = on); NotifyType.SEASON -> copy(season = on)
        NotifyType.SNOW -> copy(snow = on); NotifyType.UPDATES -> copy(updates = on)
        NotifyType.BRIEFING -> copy(briefing = on)
        NotifyType.EVENTS -> copy(events = on); NotifyType.EVENTS_NEW -> copy(eventsNew = on)
        NotifyType.EVENT_REMINDERS -> copy(eventReminders = on)
        NotifyType.EVENT_MESSAGES -> copy(eventMessages = on)
    }
}

/** POST /api/arrival answer: friends really skiing at this ski area now. */
@Serializable
data class ArrivalFriend(val id: String, val name: String, val since: Double? = null)

@Serializable
data class ArrivalAnswer(val skiing: List<ArrivalFriend> = emptyList())

/** The second arrival notice, after "Welcome to Sinaia": who is already skiing here. */
object AlsoSkiing {
    /** "Bogdan is also skiing here" / "Bogdan and Filip are also skiing here" / "Bogdan, Filip and 2 more are…"; null if nobody. */
    fun title(names: List<String>, lang: Lang): String? {
        val n = names.distinct()
        if (n.isEmpty()) return null
        val and = lang.texts.listAnd
        val who = when (n.size) {
            1 -> n[0]
            2 -> n[0] + and + n[1]
            else -> n[0] + ", " + n[1] + and + (lang.texts.moreWithN(n.size - 2))
        }
        return if (n.size == 1) (lang.texts.itIsAlsoSkiingHere(who))
        else (lang.texts.areAlsoSkiingHere(who))
    }

    fun body(count: Int, lang: Lang): String = lang.texts.tapToSeeThemOnTheMap(count)
}

/**
 * The fresh-snow push arrives silent (kind=snow, silent=1) with cm, lat, lon, radiusKm, areaName, title, body.
 * The phone shows it only when its last known position is within radiusKm: the server never asks where it is.
 */
object SnowNotice {
    /** A last known position older than this doesn't count (the phone may be anywhere by now). */
    const val MAX_FIX_AGE_S = 3 * 86_400.0

    fun shouldShow(data: Map<String, String>, lastKnown: Coordinate?, lastKnownAt: Double?, now: Double, enabled: Boolean = true): Boolean {
        if (!enabled || data["kind"] != "snow") return false
        val lat = data["lat"]?.toDoubleOrNull() ?: return false
        val lon = data["lon"]?.toDoubleOrNull() ?: return false
        val radiusKm = data["radiusKm"]?.toDoubleOrNull() ?: return false
        if (lastKnown == null || lastKnownAt == null || now - lastKnownAt > MAX_FIX_AGE_S) return false
        return lastKnown.distanceTo(Coordinate(lat, lon)) <= radiusKm * 1000
    }
}
