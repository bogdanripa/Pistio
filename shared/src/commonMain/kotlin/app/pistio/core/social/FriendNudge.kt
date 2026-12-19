package app.pistio.core.social

import app.pistio.core.i18n.Speech
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Where the "skiing is better with friends" nudge can appear. */
enum class FriendNudgePlace {
    /** A card on the Ski home screen, above Start. */
    HOME,
    /** The empty Friends list. */
    FRIENDS,
    /** Once a ski day has been finished and saved: "Who did you ski with today?". */
    AFTER_DAY,
}

/**
 * What the nudge remembers, on the device only (times in epoch seconds). Nothing personal: counts and times.
 */
@Serializable
data class FriendNudgeState(
    /** The first time the app saw this skier; the first notification is the evening after. */
    val firstSeenAt: Double? = null,
    /** Had at least one friend once: notifications stop for good. */
    val hadFriends: Boolean = false,
    val cardSeenAt: Double? = null,
    val dismissedAt: Double? = null,
    val dismissals: Int = 0,
    /** The last "who did you ski with today?" after a finished day. */
    val afterDayAt: Double? = null,
    val notifiedAt: Double? = null,
    val notifications: Int = 0,
    /** A local notification waiting to go off at this time (the OS holds it). */
    val pendingAt: Double? = null,
) {
    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun decode(s: String?): FriendNudgeState = s?.takeIf { it.isNotBlank() }
            ?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() } ?: FriendNudgeState()
    }
}

/** The words, so both apps say the same thing. */
data class FriendNudgeCopy(val title: String, val text: String)

/**
 * "Skiing is better with friends": when to show the add-friends card, the after-day prompt, and when to
 * schedule the one gentle local notification. Pure logic; the apps persist [FriendNudgeState] and do the UI.
 *
 * Rules:
 * - Never while a ski day is recording, never for demo accounts (guests, the store reviewer).
 * - The home card shows with fewer than [Config.few] friends; dismissed, it comes back after 3, 7, 14, then 30 days.
 * - The empty Friends list always has the friendly empty state (it's the list itself, not an interruption).
 * - After a finished day, at most once every [Config.afterDayGapDays] days (so the first finished day gets it).
 * - Notifications: only while there are no friends and never had any. The first the evening after first use,
 *   then at most one a week, [Config.maxNotifications] in all, and none once the card was dismissed
 *   [Config.quietAfterDismissals] times. Always at [Config.notifyHour] local time, when the skiing is over.
 */
class FriendNudge(private val config: Config, private val zone: TimeZone) {
    /** For Swift, which can't use default arguments. */
    constructor() : this(Config(), TimeZone.currentSystemDefault())

    data class Config(
        /** "Few" friends: the home card shows below this. */
        val few: Int = 2,
        /** Days the home card stays away after the 1st, 2nd, 3rd, 4th+ dismissal. */
        val snoozeDays: List<Int> = listOf(3, 7, 14, 30),
        val afterDayGapDays: Int = 5,
        val notifyHour: Int = 18,
        val notifyMinute: Int = 30,
        val notifyEveryDays: Int = 7,
        val maxNotifications: Int = 4,
        val quietAfterDismissals: Int = 3,
        /** A notification card dismissed this recently pushes the next notification back this many days. */
        val notifyAfterDismissDays: Int = 2,
    )

    /**
     * Call whenever the app looks at the nudge (launch, foreground, friend list changed): remembers the first
     * use and whether there ever were friends, and counts a pending notification whose time has passed as sent.
     */
    fun update(state: FriendNudgeState, friendCount: Int, now: Double): FriendNudgeState {
        var s = state
        if (s.firstSeenAt == null) s = s.copy(firstSeenAt = now)
        if (friendCount > 0 && !s.hadFriends) s = s.copy(hadFriends = true)
        val pending = s.pendingAt
        if (pending != null && pending <= now) s = notified(s, pending)
        return s
    }

    /** When the dismissed home card may come back (null: not snoozed). */
    fun snoozedUntil(state: FriendNudgeState): Double? {
        val at = state.dismissedAt ?: return null
        if (state.dismissals <= 0) return null
        val days = config.snoozeDays[(state.dismissals - 1).coerceAtMost(config.snoozeDays.size - 1)]
        return at + days * DAY
    }

    fun showCard(state: FriendNudgeState, place: FriendNudgePlace, friendCount: Int, recording: Boolean, demo: Boolean, now: Double): Boolean {
        if (demo || recording) return false
        return when (place) {
            FriendNudgePlace.FRIENDS -> friendCount == 0
            FriendNudgePlace.HOME -> friendCount < config.few && (snoozedUntil(state)?.let { now >= it } ?: true)
            FriendNudgePlace.AFTER_DAY -> friendCount < config.few && state.dismissals < config.quietAfterDismissals &&
                (state.afterDayAt?.let { now - it >= config.afterDayGapDays * DAY } ?: true)
        }
    }

    /** The card (or after-day prompt) was on screen. */
    fun shown(state: FriendNudgeState, place: FriendNudgePlace, now: Double): FriendNudgeState =
        if (place == FriendNudgePlace.AFTER_DAY) state.copy(afterDayAt = now) else state.copy(cardSeenAt = now)

    /** The skier closed the card or said "Not now". */
    fun dismissed(state: FriendNudgeState, now: Double): FriendNudgeState =
        state.copy(dismissedAt = now, dismissals = state.dismissals + 1)

    /**
     * When the next local notification should go off (epoch s), or null for none (cancel any pending one).
     * Recording returns null: the apps cancel the pending one when a day starts and ask again once it ends.
     */
    fun nextNotification(state: FriendNudgeState, friendCount: Int, recording: Boolean, demo: Boolean, now: Double): Double? {
        if (demo || recording || friendCount > 0 || state.hadFriends) return null
        if (state.notifications >= config.maxNotifications || state.dismissals >= config.quietAfterDismissals) return null
        val first = state.firstSeenAt ?: return null
        val earliest = maxOf(
            state.notifiedAt?.let { it + config.notifyEveryDays * DAY } ?: (startOfDay(first) + DAY),
            state.dismissedAt?.let { it + config.notifyAfterDismissDays * DAY } ?: 0.0,
            now + 60,
        )
        return eveningAtOrAfter(earliest)
    }

    /** A notification for [at] was handed to the OS. */
    fun scheduled(state: FriendNudgeState, at: Double?): FriendNudgeState = state.copy(pendingAt = at)

    /** A notification went off at [at]. */
    fun notified(state: FriendNudgeState, at: Double): FriendNudgeState =
        state.copy(notifiedAt = at, notifications = state.notifications + 1, pendingAt = null)

    /**
     * For a background job that wakes up at the pending time (Android): post it now? Only if it is due, the
     * skier is still eligible and not recording (then the app asks again after the day).
     */
    fun dueNow(state: FriendNudgeState, friendCount: Int, recording: Boolean, demo: Boolean, now: Double): Boolean {
        val at = state.pendingAt ?: return false
        if (demo || recording || friendCount > 0 || state.hadFriends) return false
        // Woken very late (phone off overnight): not at breakfast, wait for the next evening.
        return now >= at - 60 && now - at < 3 * 3600
    }

    /** The first local [notifyHour]:[notifyMinute] at or after [t]. */
    fun eveningAtOrAfter(t: Double): Double {
        val local = instant(t).toLocalDateTime(zone)
        var day = local.date
        while (true) {
            val at = LocalDateTime(day.year, day.month, day.dayOfMonth, config.notifyHour, config.notifyMinute).toInstant(zone)
            val s = at.toEpochMilliseconds() / 1000.0
            if (s >= t) return s
            day = day.plus(1, DateTimeUnit.DAY)
        }
    }

    private fun startOfDay(t: Double): Double {
        val d = instant(t).toLocalDateTime(zone).date
        return LocalDateTime(d.year, d.month, d.dayOfMonth, 0, 0).toInstant(zone).toEpochMilliseconds() / 1000.0
    }

    private fun instant(t: Double) = Instant.fromEpochMilliseconds((t * 1000).toLong())

    // The words.

    fun cardCopy(friendCount: Int, sp: Speech): FriendNudgeCopy = FriendNudgeCopy(
        sp.t("Skiing is better with friends", "Schiatul e mai frumos cu prietenii"),
        if (friendCount == 0) sp.t(
            "See each other on the map, regroup in one tap, meet for lunch without a single call.",
            "Vă vedeți pe hartă, vă regrupați dintr-o atingere și vă găsiți la masă fără niciun telefon.")
        else sp.t(
            "One friend so far. Add the rest of your crew and see everyone on the map.",
            "Ai un prieten până acum. Adaugă-ți toată gașca și vedeți-vă toți pe hartă."),
    )

    fun afterDayCopy(sp: Speech): FriendNudgeCopy = FriendNudgeCopy(
        sp.t("Who did you ski with today?", "Cu cine ai schiat azi?"),
        sp.t("Add them now and next time you'll see each other on the map. Skiing is better with friends!",
            "Adaugă-i acum și data viitoare vă vedeți pe hartă. Schiatul e mai frumos cu prietenii!"),
    )

    /** The [n]th notification (0-based): a different line each time. */
    fun notificationCopy(n: Int, sp: Speech): FriendNudgeCopy = when (n % 3) {
        0 -> FriendNudgeCopy(
            sp.t("Skiing is better with friends", "Schiatul e mai frumos cu prietenii"),
            sp.t("Add your ski buddies and see each other on the map. Shake phones, show a QR code or send a link.",
                "Adaugă-ți prietenii de schi și vă vedeți pe hartă. Scuturați telefoanele, arată un cod QR sau trimite un link."))
        1 -> FriendNudgeCopy(
            sp.t("Who's on the slopes with you?", "Cine e pe pârtie cu tine?"),
            sp.t("Add a friend and regroup in one tap: no more \"where are you?\" calls.",
                "Adaugă un prieten și vă regrupați dintr-o atingere: gata cu „unde ești?” la telefon."))
        else -> FriendNudgeCopy(
            sp.t("Lunch at the hut?", "Masa la cabană?"),
            sp.t("With friends on Pistio you'll find a place you all reach at the same time.",
                "Cu prietenii pe Pistio găsiți un loc la care ajungeți toți în același timp."))
    }

    companion object {
        const val DAY = 86_400.0
    }
}
