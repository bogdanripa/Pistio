package app.pistio.android.data

import android.content.SharedPreferences
import app.pistio.android.Diag
import app.pistio.core.Coordinate
import app.pistio.core.Time
import app.pistio.core.TrackPoint
import app.pistio.core.activity.ActivityKind
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.ResortMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import app.pistio.core.social.HeadingTo
import app.pistio.core.social.LiveChannel
import app.pistio.core.social.LiveFix
import app.pistio.core.social.LiveFriends
import app.pistio.core.social.LiveSharing

/**
 * Live locations through the friends server: my position to friends, theirs to the map. What goes when, and when to
 * ask, is decided in the shared [LiveFriends], the same for the iPhone; here are the calls and the phone's side of it.
 * Guests get the demo friends instead. Nothing is asked without a session. Main thread.
 */
class ServerFriendsService(
    private val server: PistioServer,
    private val scope: CoroutineScope,
    private val demo: DemoFriendsService,
    private val isGuest: () -> Boolean,
    /** "Share my live location" is on. */
    private val sharing: () -> Boolean,
    private val recording: () -> Boolean,
    private val currentWay: () -> String?,
    private val battery: () -> Int?,
    /** Plugged in right now, when the phone can tell. */
    private val charging: () -> Boolean? = { null },
    /**
     * The ski area this place is in (null: none), not one I'm exploring from elsewhere. Friends see you only when
     * they're at the same one (the server compares).
     */
    private val areaAt: (Coordinate) -> ResortInfo? = { null },
    /** Remembers across launches the last ski day whose position went, and whether the server has one of mine. */
    private val prefs: SharedPreferences,
    /** When today's recording started (null when not recording a real day). */
    private val dayStart: () -> Double? = { null },
    /** While the recording is paused, the last fix: re-shared every 5 min so friends see "paused", not "last seen". */
    private val pausedAt: () -> TrackPoint? = { null },
    /**
     * Where I am now and the ski area I'm in, when the app knows (null while recording, browsing another area, or
     * away). Lets the poll find friends already skiing before my own day starts.
     */
    private val here: () -> Pair<Coordinate, String?>? = { null },
    /** Where I'm navigating to, with my ETA, for friends who tap my icon. */
    private val heading: () -> HeadingTo? = { null },
) : LiveLocationService {
    private val _friends = MutableStateFlow<List<Friend>>(emptyList())
    override val friends: StateFlow<List<Friend>> = _friends.asStateFlow()
    /** Everyone the server sent (friends and group-mates at my ski area); [friends] is who the mode shows. */
    private var everyone: List<Friend> = emptyList()
    /** Friends mode or group mode (see SkiMode). */
    @Volatile var shows: (Friend) -> Boolean = { it.isFriend }

    /** The mode changed: show who it says, from the last answer (no call). */
    fun refilter() { if (!isGuest()) _friends.value = everyone.filter(shows) }

    /** Ad pictures only ([DemoSwitch.reel]): these people on the map. Memory only, nobody is asked. */
    @androidx.annotation.VisibleForTesting
    fun showForPictures(people: List<Friend>) {
        if (!DemoSwitch.reel) return
        everyone = people
        _friends.value = people
        _loadedAt.value = Time.now()
    }

    /** Signed out: nobody's place stays on the map, and none of mine waits to be sent. */
    fun clear() {
        everyone = emptyList()
        _friends.value = emptyList()
        _loadedAt.value = null
        live.clear()
    }

    override val isDemo: Boolean get() = isGuest()

    /** When the server last answered (epoch s): [friends] is what it said then. */
    private val _loadedAt = MutableStateFlow<Double?>(null)
    val loadedAt: StateFlow<Double?> = _loadedAt.asStateFlow()

    /** Set by the activity: polling is quicker while someone is looking. */
    @Volatile var foreground = false
        set(v) { field = v; Diag.foreground = v }

    /** Someone could see me: a friend, or somebody else in a group of mine. */
    @Volatile var hasAudience: () -> Boolean = { false }
    /** Friends, groups and requests from the server: a first friend may be waiting (see [LiveSharing.FRIEND_CHECK_S]). */
    @Volatile var checkFriends: suspend () -> Unit = {}

    private val live = LiveFriends(prefs.getString("daySent", null), prefs.getBoolean("placed", false)) { day, placed ->
        prefs.edit().putString("daySent", day).putBoolean("placed", placed).apply()
    }

    private fun now() = LiveFriends.Now(Time.now(), Connectivity.isOnline, !isGuest() && server.hasSession, sharing(),
        hasAudience(), recording(), foreground, dayStart())

    init {
        Connectivity.onBackOnline { scope.launch { flush(); if (live.mayPoll(now())) poll() } }
        scope.launch {
            while (true) {
                val round = live.round(now())
                if (round.again) live.lastPoint?.let { publish(it, live.lastActivity) }
                if (round.poll) poll()
                if (round.checkFriends) runCatching { checkFriends() }
                // Paused: low-power fixes come rarely (only after moving 30 m); friends are told again every 5 min.
                pausedAt()?.let { p -> publish(p, ActivityKind.STOPPED) }
                flush()
                delay((LiveFriends.tickS(foreground) * 1000).toLong())
            }
        }
    }

    override fun publish(point: TrackPoint, activity: ActivityKind) {
        if (isGuest()) { demo.publish(point, activity); if (!DemoSwitch.reel) _friends.value = demo.friends.value; return }
        if (!server.hasSession || !sharing()) return
        val area = areaAt(point.coordinate)
        live.publish(point, activity, area != null, now()) { liveFix(point, activity, area!!) }
        scope.launch { flush() }
    }

    private fun liveFix(point: TrackPoint, activity: ActivityKind, area: ResortInfo): LiveFix {
        val c = point.coordinate
        return LiveFix(c.latitude, c.longitude, point.altitude, activity.name, currentWay(), battery(), area.id,
            point.time, heading(), charging(), dayStart(), area.name)
    }

    /**
     * Before "How is it?": the server takes a report only from where I'm skiing now, which it doesn't know when nobody
     * sees me live. One position, for this report.
     */
    suspend fun locateForReport() {
        if (!live.wantsReport(now())) return
        val p = live.lastPoint ?: return
        val area = areaAt(p.coordinate) ?: return
        live.reported(server.post("/api/location", LiveChannel.body(liveFix(p, live.lastActivity, area)), "PUT"))
    }

    /** Where I am, for "How is it?". Null when the server wouldn't take it: not skiing now, or not sharing my place. */
    fun reportFrom(): TrackPoint? = live.reportFrom(now())

    /** Sends what's due, one after the other. */
    private suspend fun flush() {
        while (true) {
            val send = live.next(now()) ?: return
            val status = server.post("/api/location", send.body, "PUT")
            live.answered(send, status, Time.now())?.let(::log)
            if (status !in 200..299) return
        }
    }

    private fun log(l: LiveFriends.Log) = Diag.log("friends", l.event, l.data, l.level)

    override fun refresh(map: ResortMap?) {
        if (isGuest()) {
            demo.refresh(map)
            if (!DemoSwitch.reel) _friends.value = demo.friends.value
            return
        }
        if (live.mayPoll(now())) scope.launch { poll() }
    }

    /** Rides friends share (and mine), fetched in the same loop right after their locations. */
    @Volatile var afterPoll: (suspend () -> Unit)? = null
    /** The rest of the loop's round, friends or not: slope and lift reports. */
    @Volatile var everyRound: (suspend () -> Unit)? = null

    private suspend fun poll() {
        // Nobody whose place I could see: nothing to ask. (Once more after the last one is gone, to empty the map.)
        if (!hasAudience() && everyone.isEmpty()) {
            live.polling(Time.now())
            everyRound?.let { runCatching { it() } }
            return
        }
        // Same server: when it can't answer for locations, shares wait for the next round too.
        if (pollLocations()) {
            afterPoll?.let { runCatching { it() } }
            everyRound?.let { runCatching { it() } }
        }
    }

    /** True when the server answered. */
    private suspend fun pollLocations(): Boolean {
        if (!server.hasSession) return false
        live.polling(Time.now())
        val checksIn = live.checksIn(now())
        val list = runCatching { server.locations(if (sharing()) here() else null, checksIn) }.getOrElse { e ->
            val status = PistioServer.status(e)
            if (live.pollFailed(status, Time.now())) {
                Diag.error("friends", "locations_failed", e,
                    mapOf("status" to status, "retryInS" to live.backoff.waitS(Time.now()).toInt()))
            }
            return false
        }
        live.polled()?.let(::log)
        if (checksIn) live.checkedIn(Time.now())?.let(::log)
        // Signed out while it was on its way.
        if (!server.hasSession) return false
        Diag.log("friends", "locations", mapOf("n" to list.size), "debug")
        val now = Time.now()
        everyone = list.map { l ->
            Friend(
                id = l.id, name = l.name, ability = Ability.INTERMEDIATE,
                position = l.position ?: Coordinate(0.0, 0.0), updatedAt = l.updatedAt, seenAt = l.seenAt,
                activity = l.kind, currentWay = l.way, battery = l.battery, charging = l.charging,
                sharingPaused = l.sharingPaused, skiing = l.skiing,
                heading = l.headingAt(now),
                stillSince = l.stillSince, isFriend = l.isFriend,
            )
        }
        _friends.value = everyone.filter(shows)
        _loadedAt.value = Time.now()
        return true
    }
}
