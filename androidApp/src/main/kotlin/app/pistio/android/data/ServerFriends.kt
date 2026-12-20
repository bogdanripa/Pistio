package app.pistio.android.data

import app.pistio.core.Coordinate
import app.pistio.core.Time
import app.pistio.core.TrackPoint
import app.pistio.core.activity.ActivityKind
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
import app.pistio.core.social.FriendLive
import app.pistio.core.social.HeadingTo
import app.pistio.core.social.LiveChannel
import app.pistio.core.social.LiveFix

/**
 * Live locations through the friends server. Built for no signal on the slopes and for the battery:
 *
 * - My position goes through a shared [LiveChannel]: at most every 30 s while moving, every 5 min standing still,
 *   with where I'm heading and my ETA while navigating. Offline, only the latest fix waits, and it goes (with the
 *   time it was taken) as soon as the connection is back.
 * - Friends' positions come down every 15 s while the app is on screen, every minute while recording in the
 *   pocket, every 2 minutes otherwise, and not at all offline. When the server is down or restarting, polls back
 *   off (15 s doubling to 10 min, with jitter) and the failure is logged once per streak.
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
    /** The ski area you're in: friends see you only when they're at the same one (the server compares). */
    private val currentArea: () -> String? = { null },
    private val currentAreaName: () -> String? = { null },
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
    override val isDemo: Boolean get() = isGuest()

    /** When the server last answered (epoch s): [friends] is what it said then. */
    private val _loadedAt = MutableStateFlow<Double?>(null)
    val loadedAt: StateFlow<Double?> = _loadedAt.asStateFlow()

    /** Set by the activity: polling is quicker while someone is looking. */
    @Volatile var foreground = false
        set(v) { field = v; app.pistio.android.Diag.foreground = v }

    private var pausedSent = false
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
                    if (Time.now() - lastPoll >= every - 1 && backoff.ready(Time.now())) poll()
                    // Turned sharing off: friends see "location paused" instead of a stale dot.
                    if (!sharing() && !pausedSent) { channel.clear(); runCatching { server.pauseLocation(); pausedSent = true } }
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
        val c = point.coordinate
        scope.launch {
            sendLock.withLock {
                channel.offer(LiveFix(c.latitude, c.longitude, point.altitude, activity.name, currentWay(), battery(), currentArea(),
                    point.time, heading(), charging(), dayStart(), currentAreaName()))
            }
            flush()
        }
    }

    /** Sends the waiting fix, if the channel says it's time (online, not too soon, not backing off). */
    private suspend fun flush() = sendLock.withLock {
        if (isGuest() || !server.hasSession || !sharing()) return@withLock
        val fix = channel.next(Time.now(), Connectivity.isOnline) ?: return@withLock
        val status = server.post("/api/location", LiveChannel.body(fix), "PUT")
        if (status in 200..299) {
            val late = Time.now() - fix.at
            channel.sent(fix, Time.now())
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

    private suspend fun poll() {
        // Same server: when it can't answer for locations, shares wait for the next round too.
        if (pollLocations()) afterPoll?.let { runCatching { it() } }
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
