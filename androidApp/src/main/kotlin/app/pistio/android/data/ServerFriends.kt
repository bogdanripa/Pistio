package app.pistio.android.data

import app.pistio.core.Coordinate
import app.pistio.core.Time
import app.pistio.core.TrackPoint
import app.pistio.core.activity.ActivityKind
import app.pistio.core.map.ResortMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Live locations through the friends server: my position goes up while I record (at most every
 * 10 s), my friends' come down every 15 s while the app is open or I'm recording, and every
 * couple of minutes otherwise. Guests get the demo friends instead.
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
    /** The ski area you're in: friends see you only when they're at the same one (the server compares). */
    private val currentArea: () -> String? = { null },
    /** While the recording is paused, the last fix: re-shared every minute so friends see "paused", not "last seen". */
    private val pausedAt: () -> TrackPoint? = { null },
) : LiveLocationService {
    private val _friends = MutableStateFlow<List<Friend>>(emptyList())
    override val friends: StateFlow<List<Friend>> = _friends.asStateFlow()
    override val isDemo: Boolean get() = isGuest()

    /** Set by the activity: polling is quicker while someone is looking. */
    @Volatile var foreground = false

    private var lastSent = 0.0
    private var pausedSent = false
    private var lastPoll = 0.0

    init {
        scope.launch {
            while (true) {
                val busy = foreground || recording()
                if (!isGuest() && server.hasSession) {
                    if (busy || Time.now() - lastPoll > 120) poll()
                    // Turned sharing off: friends see "location paused" instead of a stale dot.
                    if (!sharing() && !pausedSent) runCatching { server.pauseLocation(); pausedSent = true }
                    if (sharing()) pausedSent = false
                    // Paused: low-power fixes come rarely (only after moving 30 m).
                    pausedAt()?.let { p -> if (Time.now() - lastSent > 60) publish(p, ActivityKind.STOPPED) }
                }
                delay(if (busy) 15_000 else 60_000)
            }
        }
    }

    override fun publish(point: TrackPoint, activity: ActivityKind) {
        if (isGuest() || !server.hasSession || !sharing()) return
        val now = Time.now()
        if (now - lastSent < 10) return
        lastSent = now
        scope.launch {
            runCatching { server.putLocation(point.coordinate, point.altitude, activity, currentWay(), battery(), currentArea()) }
                .onFailure { lastSent = 0.0 }
        }
    }

    override fun refresh(map: ResortMap?) {
        if (isGuest()) {
            demo.refresh(map)
            _friends.value = demo.friends.value
            return
        }
        scope.launch { poll() }
    }

    /** Rides friends share (and mine), fetched in the same loop right after their locations. */
    @Volatile var afterPoll: (suspend () -> Unit)? = null

    private suspend fun poll() {
        pollLocations()
        afterPoll?.let { runCatching { it() } }
    }

    private suspend fun pollLocations() {
        lastPoll = Time.now()
        val list = runCatching { server.locations() }.onFailure { app.pistio.android.Diag.error("friends", "locations_failed", it) }.getOrNull() ?: return
        app.pistio.android.Diag.log("friends", "locations", mapOf("n" to list.size), "debug")
        _friends.value = list.map { l ->
            Friend(
                id = l.id, name = l.name, ability = Ability.INTERMEDIATE,
                position = l.position ?: Coordinate(0.0, 0.0), updatedAt = l.updatedAt,
                activity = l.activity ?: ActivityKind.STOPPED, currentWay = l.way, battery = l.battery,
                sharingPaused = l.paused || l.position == null,
            )
        }
    }
}
