package app.pistio.core

import app.pistio.core.account.Account
import app.pistio.core.activity.DaySummary
import app.pistio.core.activity.SkiDay
import app.pistio.core.community.Contribution
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.ResortMap
import app.pistio.core.watch.WatchState
import kotlinx.datetime.Clock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * One storage format for both apps (and the future backend). Non-generic functions so they are
 * easy to call from Swift.
 */
object PistioJson {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        allowSpecialFloatingPointValues = true
    }

    /** GET /api/conditions, and the phone's cached copy. Null when it can't be read. */
    fun decodeConditions(s: String): app.pistio.core.conditions.ResortConditions? =
        runCatching { json.decodeFromString(app.pistio.core.conditions.ResortConditions.serializer(), s) }.getOrNull()

    fun decodeCachedConditions(s: String): app.pistio.core.conditions.CachedConditions? =
        runCatching { json.decodeFromString(app.pistio.core.conditions.CachedConditions.serializer(), s) }.getOrNull()

    fun encodeCachedConditions(c: app.pistio.core.conditions.CachedConditions): String =
        json.encodeToString(app.pistio.core.conditions.CachedConditions.serializer(), c)

    /** GET/PUT /api/notifications; missing keys are on. */
    fun decodeNotificationPrefs(s: String): app.pistio.core.notify.NotifyPrefs? =
        runCatching { json.decodeFromString(app.pistio.core.notify.NotifyPrefs.serializer(), s) }.getOrNull()

    fun encodeNotificationPrefs(p: app.pistio.core.notify.NotifyPrefs): String =
        Json { encodeDefaults = true }.encodeToString(app.pistio.core.notify.NotifyPrefs.serializer(), p)

    /** POST /api/arrival: who is skiing here now ({ skiing: [{ id, name, since }] }). */
    fun decodeArrival(s: String): List<app.pistio.core.notify.ArrivalFriend> =
        runCatching { json.decodeFromString(app.pistio.core.notify.ArrivalAnswer.serializer(), s).skiing }.getOrDefault(emptyList())

    fun encodePresence(m: app.pistio.core.presence.PresenceMemory): String =
        json.encodeToString(app.pistio.core.presence.PresenceMemory.serializer(), m)

    fun encodeStay(m: app.pistio.core.presence.StayMemory): String =
        json.encodeToString(app.pistio.core.presence.StayMemory.serializer(), m)

    fun decodeStay(s: String): app.pistio.core.presence.StayMemory? =
        runCatching { json.decodeFromString(app.pistio.core.presence.StayMemory.serializer(), s) }.getOrNull()

    @Throws(Exception::class)
    fun decodePresence(s: String): app.pistio.core.presence.PresenceMemory =
        json.decodeFromString(app.pistio.core.presence.PresenceMemory.serializer(), s)

    fun encodeNearby(m: app.pistio.core.social.NearbyMemory): String =
        json.encodeToString(app.pistio.core.social.NearbyMemory.serializer(), m)

    @Throws(Exception::class)
    fun decodeNearby(s: String): app.pistio.core.social.NearbyMemory =
        json.decodeFromString(app.pistio.core.social.NearbyMemory.serializer(), s)

    fun encodeProblems(list: List<app.pistio.core.community.ProblemReport>): String =
        json.encodeToString(ListSerializer(app.pistio.core.community.ProblemReport.serializer()), list)

    @Throws(Exception::class)
    fun decodeProblems(s: String): List<app.pistio.core.community.ProblemReport> =
        json.decodeFromString(ListSerializer(app.pistio.core.community.ProblemReport.serializer()), s)

    fun encodeDay(day: SkiDay): String = json.encodeToString(SkiDay.serializer(), day)
    @Throws(Exception::class)
    fun decodeDay(s: String): SkiDay = json.decodeFromString(SkiDay.serializer(), s)

    fun encodeSummaries(list: List<DaySummary>): String = json.encodeToString(ListSerializer(DaySummary.serializer()), list)
    @Throws(Exception::class)
    fun decodeSummaries(s: String): List<DaySummary> = json.decodeFromString(ListSerializer(DaySummary.serializer()), s)

    fun encodeContributions(list: List<Contribution>): String = json.encodeToString(ListSerializer(Contribution.serializer()), list)
    @Throws(Exception::class)
    fun decodeContributions(s: String): List<Contribution> = json.decodeFromString(ListSerializer(Contribution.serializer()), s)

    fun encodePoints(list: List<TrackPoint>): String = json.encodeToString(ListSerializer(TrackPoint.serializer()), list)
    /** A whole track ([encodePoints]), or a recording in progress ([app.pistio.core.activity.TrackLog]). */
    @Throws(Exception::class)
    fun decodePoints(s: String): List<TrackPoint> =
        if (s.trimStart().startsWith("[")) json.decodeFromString(ListSerializer(TrackPoint.serializer()), s) else decodeLines(s)

    /** Each fix on a line of its own, the line break first: what a cut-off write left behind spoils only itself. */
    internal fun encodeLines(list: List<TrackPoint>): String =
        buildString { for (p in list) append('\n').append(json.encodeToString(TrackPoint.serializer(), p)) }

    private fun decodeLines(s: String): List<TrackPoint> {
        val out = mutableListOf<TrackPoint>()
        for (line in s.lineSequence()) {
            if (!line.startsWith("{")) continue
            val p = runCatching { json.decodeFromString(TrackPoint.serializer(), line) }.getOrNull() ?: continue
            if (out.isEmpty() || p.time > out.last().time) out += p
        }
        if (out.isEmpty()) throw kotlinx.serialization.SerializationException("no fixes in the track")
        return out
    }

    fun encodeResorts(list: List<ResortInfo>): String = json.encodeToString(ListSerializer(ResortInfo.serializer()), list)
    @Throws(Exception::class)
    fun decodeResorts(s: String): List<ResortInfo> = json.decodeFromString(ListSerializer(ResortInfo.serializer()), s)

    fun encodeAccount(account: Account): String = json.encodeToString(Account.serializer(), account)
    @Throws(Exception::class)
    fun decodeAccount(s: String): Account = json.decodeFromString(Account.serializer(), s)

    fun encodeWatchState(state: WatchState): String = json.encodeToString(WatchState.serializer(), state)
    @Throws(Exception::class)
    fun decodeWatchState(s: String): WatchState = json.decodeFromString(WatchState.serializer(), s)

    fun encodeAliases(list: List<app.pistio.core.social.Alias>): String =
        json.encodeToString(ListSerializer(app.pistio.core.social.Alias.serializer()), list)
    @Throws(Exception::class)
    fun decodeAliases(s: String): List<app.pistio.core.social.Alias> =
        json.decodeFromString(ListSerializer(app.pistio.core.social.Alias.serializer()), s)

    fun encodeSocial(graph: app.pistio.core.social.SocialGraph): String =
        json.encodeToString(app.pistio.core.social.SocialGraph.serializer(), graph)
    @Throws(Exception::class)
    fun decodeSocial(s: String): app.pistio.core.social.SocialGraph =
        json.decodeFromString(app.pistio.core.social.SocialGraph.serializer(), s)

    /** The friends server's /api/social (and invite accept) answer: friends and groups. */
    fun decodeServerSocial(s: String): app.pistio.core.social.SocialGraph =
        json.decodeFromString(app.pistio.core.social.SocialGraph.serializer(), s)

    /** The friend requests in GET /api/social and in every /api/friend-requests reply: { incoming, outgoing }. */
    fun decodeFriendRequests(s: String): app.pistio.core.social.FriendRequests =
        runCatching { json.decodeFromString(app.pistio.core.social.FriendRequests.serializer(), s) }
            .getOrDefault(app.pistio.core.social.FriendRequests())

    fun encodeFriendRequests(r: app.pistio.core.social.FriendRequests): String =
        json.encodeToString(app.pistio.core.social.FriendRequests.serializer(), r)

    /** Who I blocked (`blocked` in GET /api/social and the answers to blocking), or null when the reply doesn't say. */
    fun decodeBlocked(s: String): List<app.pistio.core.social.RequestPerson>? =
        runCatching { json.decodeFromString(app.pistio.core.social.BlockedPeople.serializer(), s).blocked }.getOrNull()

    /** GET /api/friend-requests/people. */
    fun decodeNearbyPeople(s: String): List<app.pistio.core.social.NearbyPerson> =
        runCatching { json.decodeFromString(app.pistio.core.social.NearbyPeople.serializer(), s).people }.getOrDefault(emptyList())

    /** POST /api/friend-requests. */
    @Throws(Exception::class)
    fun decodeSendRequest(s: String): app.pistio.core.social.SendRequestReply =
        json.decodeFromString(app.pistio.core.social.SendRequestReply.serializer(), s)

    /** GET /api/shares. */
    @Throws(Exception::class)
    fun decodeRideShares(s: String): app.pistio.core.social.RideSharesReply =
        json.decodeFromString(app.pistio.core.social.RideSharesReply.serializer(), s)

    /** POST /api/shares and /api/shares/:id/follow: { share }. */
    @Throws(Exception::class)
    fun decodeRideShare(s: String): app.pistio.core.social.RideShare =
        json.decodeFromString(app.pistio.core.social.RideShareReply.serializer(), s).share

    fun encodeShareDestination(d: app.pistio.core.social.ShareDestination): String =
        json.encodeToString(app.pistio.core.social.ShareDestination.serializer(), d)

    fun encodeRideShareMemory(m: app.pistio.core.social.RideShareMemory): String =
        json.encodeToString(app.pistio.core.social.RideShareMemory.serializer(), m)

    fun decodeRideShareMemory(s: String): app.pistio.core.social.RideShareMemory =
        runCatching { json.decodeFromString(app.pistio.core.social.RideShareMemory.serializer(), s) }.getOrDefault(app.pistio.core.social.RideShareMemory())

    fun encodeMeetUpMemory(m: app.pistio.core.social.MeetUpMemory): String =
        json.encodeToString(app.pistio.core.social.MeetUpMemory.serializer(), m)

    fun decodeMeetUpMemory(s: String): app.pistio.core.social.MeetUpMemory =
        runCatching { json.decodeFromString(app.pistio.core.social.MeetUpMemory.serializer(), s) }.getOrDefault(app.pistio.core.social.MeetUpMemory())

    /** The id of a [ServerApi.createMeetUp] that waited in the queue. */
    fun meetUpId(body: String): String? = runCatching { json.parseToJsonElement(body).jsonObject["id"]?.jsonPrimitive?.content }.getOrNull()
}

/** Current time as epoch seconds (shared clock helper). */
object Time {
    fun now(): Double = Clock.System.now().toEpochMilliseconds() / 1000.0
}
