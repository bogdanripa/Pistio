package app.pistio.android.data

import android.content.SharedPreferences
import app.pistio.core.Coordinate
import app.pistio.core.Time
import app.pistio.core.TrackPoint
import app.pistio.core.activity.ActivityKind
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.ResortMap
import app.pistio.core.net.Backoff
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import app.pistio.core.social.DayPosition
import app.pistio.core.social.FriendLive
import app.pistio.core.social.HeadingTo
import app.pistio.core.social.LiveChannel
import app.pistio.core.social.LiveFix
import app.pistio.core.social.LiveSharing

/**
 * Live locations through the friends server. Built for no signal on the slopes and for the battery:
 *
 * - My position goes through a shared [LiveChannel]: at most every 30 s while moving, every 5 min standing still,
 *   with where I'm heading and my ETA while navigating. Offline, only the latest fix waits, and it goes (with the
 *   time it was taken) as soon as the connection is back.
 * - Friends' positions come down every 15 s while the app is on screen, every minute while recording in the
 *   pocket, every 2 minutes otherwise, and not at all offline. When the server is down or restarting, polls back
 *   off (15 s doubling to 10 min, with jitter) and the failure is logged once per streak.
 * - Nobody to share with (no friend, no group with someone else in it): neither happens. My position isn't sent live
 *   and nobody's is asked for; one position goes per ski day ([DayPosition]), for "you skied near" and the snow and
 *   season notices. A first friend turns both on by themselves.
 * - My position is only ever sent from inside a ski area. When I leave it, the server is told to drop the last one.
 * - Guests get the demo friends instead. Nothing is asked without a session.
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

    /** Signed out: nobody's place stays on the map, and none of mine waits to be sent. */
    fun clear() {
        everyone = emptyList()
        _friends.value = emptyList()
        _loadedAt.value = null
        lastFix = null
        hadAudience = false
        channel.clear()
        day.clear()
    }

    override val isDemo: Boolean get() = isGuest()

    /** When the server last answered (epoch s): [friends] is what it said then. */
    private val _loadedAt = MutableStateFlow<Double?>(null)
    val loadedAt: StateFlow<Double?> = _loadedAt.asStateFlow()

    /** Set by the activity: polling is quicker while someone is looking. */
    @Volatile var foreground = false
        set(v) { field = v; app.pistio.android.Diag.foreground = v }

    /** Someone could see me: a friend, or somebody else in a group of mine. */
    @Volatile var hasAudience: () -> Boolean = { false }
    /** Friends, groups and requests from the server: a first friend may be waiting (see [LiveSharing.FRIEND_CHECK_S]). */
    @Volatile var checkFriends: suspend () -> Unit = {}

    private var pausedSent = false
    private val day = DayPosition(prefs.getString("daySent", null))
    /** My last fix, for a friend who shows up while I'm standing still. */
    private var lastFix: Pair<TrackPoint, ActivityKind>? = null
    private var hadAudience = false
    private var lastFriendCheck = 0.0
    private var leftTriedAt = 0.0
    /** The server has a position of mine at a ski area: to be dropped once I've left. */
    private var placed = prefs.getBoolean("placed", false)
        set(v) { if (v != field) { field = v; prefs.edit().putBoolean("placed", v).apply() } }
    private var lastPoll = 0.0
    private val backoff = Backoff(baseS = 15.0, maxS = 600.0)
    private val channel = LiveChannel(movingIntervalS = 30.0, idleIntervalS = 300.0, sameSpotM = 25.0, maxAgeS = 12 * 3600.0)
    private val sendLock = Mutex()

    init {
        Connectivity.onBackOnline { scope.launch { flush(); if (backoff.ready(Time.now())) poll() } }
        scope.launch {
            while (true) {
                val every = if (foreground) 15.0 else if (recording()) 60.0 else 120.0
                if (!isGuest() && server.hasSession && Connectivity.isOnline) {
                    val audience = hasAudience()
                    if (audience && !hadAudience) {
                        lastPoll = 0.0
                        lastFix?.let { (p, a) -> if (Time.now() - p.time < 600) publish(p, a) }
                    }
                    hadAudience = audience
                    if (Time.now() - lastPoll >= every - 1 && backoff.ready(Time.now())) poll()
                    // On screen, friends are looked for every 20 s anyway (see AppContainer); not while recording in the pocket.
                    if (!audience && !foreground && recording() && Time.now() - lastFriendCheck >= LiveSharing.FRIEND_CHECK_S) {
                        lastFriendCheck = Time.now()
                        runCatching { checkFriends() }
                    }
                    // Turned sharing off: friends see "location paused" instead of a stale dot.
                    if (!sharing() && !pausedSent) { channel.clear(); day.clear(); runCatching { server.pauseLocation(); pausedSent = true } }
                    if (sharing()) pausedSent = false
                    // Paused: low-power fixes come rarely (only after moving 30 m); the channel re-sends every 5 min.
                    pausedAt()?.let { p -> publish(p, ActivityKind.STOPPED) }
                    flush()
                }
                delay(if (foreground) 15_000 else 60_000)
            }
        }
    }

    override fun publish(point: TrackPoint, activity: ActivityKind) {
        if (isGuest()) { demo.publish(point, activity); _friends.value = demo.friends.value; return }
        if (!server.hasSession || !sharing()) return
        lastFix = point to activity
        val area = areaAt(point.coordinate)
        if (area == null) {
            if ((point.horizontalAccuracy ?: 0.0) <= LiveSharing.LEFT_ACCURACY_M) left()
            return
        }
        scope.launch {
            sendLock.withLock {
                if (hasAudience()) channel.offer(liveFix(point, activity, area)) else {
                    channel.clear()
                    if (dayStart() != null) {
                        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date((point.time * 1000).toLong()))
                        if (day.wants(today)) day.offer(liveFix(point, activity, area), today)
                    }
                }
            }
            flush()
        }
    }

    private fun liveFix(point: TrackPoint, activity: ActivityKind, area: ResortInfo): LiveFix {
        val c = point.coordinate
        return LiveFix(c.latitude, c.longitude, point.altitude, activity.name, currentWay(), battery(), area.id,
            point.time, heading(), charging(), dayStart(), area.name)
    }

    /** Out of the ski area: nothing more goes, and the server drops the position it has. */
    private fun left() {
        scope.launch {
            sendLock.withLock {
                channel.clear()
                // A server that can't answer is asked again a minute later, not with every fix.
                if (!placed || !Connectivity.isOnline || Time.now() - leftTriedAt < 60) return@withLock
                leftTriedAt = Time.now()
                if (server.post("/api/location", DayPosition.AWAY_BODY, "PUT") in 200..299) {
                    placed = false
                    app.pistio.android.Diag.log("friends", "location_left_area")
                }
            }
        }
    }

    /**
     * Before "How is it?": the server takes a report only from where I'm skiing now, which it doesn't know when nobody
     * sees me live. One position, for this report.
     */
    suspend fun locateForReport() {
        if (isGuest() || !server.hasSession || !sharing() || hasAudience() || dayStart() == null) return
        val (p, a) = lastFix ?: return
        val area = areaAt(p.coordinate) ?: return
        sendLock.withLock {
            if (server.post("/api/location", LiveChannel.body(liveFix(p, a, area)), "PUT") in 200..299) placed = true
        }
    }

    /**
     * Sends the waiting fix, if the channel says it's time (online, not too soon, not backing off), and the day's one
     * position when that's all there is to send.
     */
    private suspend fun flush() = sendLock.withLock {
        if (isGuest() || !server.hasSession || !sharing()) return@withLock
        day.next(Time.now(), Connectivity.isOnline)?.let { fix ->
            if (day.done(server.post("/api/location", LiveChannel.body(fix), "PUT"), Time.now())) {
                placed = true
                prefs.edit().putString("daySent", day.sentDay).apply()
                app.pistio.android.Diag.log("friends", "day_position_sent")
            }
        }
        if (!hasAudience()) return@withLock
        val fix = channel.next(Time.now(), Connectivity.isOnline) ?: return@withLock
        val status = server.post("/api/location", LiveChannel.body(fix), "PUT")
        if (status in 200..299) {
            val late = Time.now() - fix.at
            channel.sent(fix, Time.now())
            placed = true
            if (late > 120) app.pistio.android.Diag.log("friends", "location_flushed_late", mapOf("lateS" to late.toInt()))
        } else if (channel.failed(fix, status, Time.now())) {
            app.pistio.android.Diag.log("friends", "location_send_failed", mapOf("status" to status), if (status == 0) "debug" else "warn")
        }
    }

    override fun refresh(map: ResortMap?) {
        if (isGuest()) {
            demo.refresh(map)
            _friends.value = demo.friends.value
            return
        }
        if (!server.hasSession || !Connectivity.isOnline || !backoff.ready(Time.now())) return
        scope.launch { poll() }
    }

    /** Rides friends share (and mine), fetched in the same loop right after their locations. */
    @Volatile var afterPoll: (suspend () -> Unit)? = null
    /** The rest of the loop's round, friends or not: slope and lift reports. */
    @Volatile var everyRound: (suspend () -> Unit)? = null

    private suspend fun poll() {
        // Nobody whose place I could see: nothing to ask. (Once more after the last one is gone, to empty the map.)
        if (!hasAudience() && everyone.isEmpty()) {
            lastPoll = Time.now()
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
        lastPoll = Time.now()
        val list = runCatching { server.locations(if (sharing()) here() else null) }.getOrElse { e ->
            val status = PistioServer.status(e)
            // Signed out on the server: the token is gone, so polling stops by itself (see onSessionLost).
            if (Backoff.isSignedOut(status)) return false
            if (backoff.failed(Time.now())) {
                app.pistio.android.Diag.error("friends", "locations_failed", e,
                    mapOf("status" to status, "retryInS" to backoff.waitS(Time.now()).toInt()))
            }
            return false
        }
        backoff.succeeded().takeIf { it > 0 }?.let { app.pistio.android.Diag.log("friends", "locations_recovered", mapOf("failures" to it)) }
        app.pistio.android.Diag.log("friends", "locations", mapOf("n" to list.size), "debug")
        val now = Time.now()
        everyone = list.map { l ->
            Friend(
                id = l.id, name = l.name, ability = Ability.INTERMEDIATE,
                position = l.position ?: Coordinate(0.0, 0.0), updatedAt = l.updatedAt,
                activity = l.activity ?: ActivityKind.STOPPED, currentWay = l.way, battery = l.battery, charging = l.charging,
                sharingPaused = l.paused || l.position == null, skiing = l.skiing,
                heading = l.heading?.takeIf { FriendLive.headingCurrent(it, l.updatedAt, now) },
                stillSince = l.stillSince, isFriend = l.isFriend,
            )
        }
        _friends.value = everyone.filter(shows)
        _loadedAt.value = Time.now()
        return true
    }
}
