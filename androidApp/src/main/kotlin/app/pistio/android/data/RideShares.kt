package app.pistio.android.data

import android.content.Context
import app.pistio.core.guidance.ActiveRoute
import app.pistio.android.Diag
import app.pistio.android.MainActivity
import app.pistio.android.Navigator
import app.pistio.android.R
import app.pistio.core.PistioJson
import app.pistio.core.Time
import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortMap
import app.pistio.core.net.Backoff
import app.pistio.core.routing.RouteProgress
import app.pistio.core.routing.Router
import app.pistio.core.social.RideShare
import app.pistio.core.social.RideShareMemory
import app.pistio.core.social.RideShareView
import app.pistio.core.social.RideShares
import app.pistio.core.social.RideSharesReply
import app.pistio.core.social.ShareDestination
import app.pistio.core.social.SharePerson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Share a ride: while navigating, "Share ride" tells friends live at this ski area where I'm heading;
 * they get one card ("Bogdan is heading to Rifugio Graffer · Follow?") and at most one quiet
 * notification. Following routes them there their own way. My share ends when I arrive, stop or head
 * elsewhere (or after 30 min on the server). Polled in the live-locations loop, never on its own.
 */
class RideShareController(
    private val context: Context,
    private val server: PistioServer,
    private val scope: CoroutineScope,
    private val navigator: Navigator,
    private val mapState: StateFlow<Pair<ResortMap, Router>?>,
    private val speech: () -> Speech,
    private val isGuest: () -> Boolean,
    private val recording: () -> Boolean,
) {
    private val prefs = context.getSharedPreferences("ride-shares", Context.MODE_PRIVATE)
    private var memory: RideShareMemory = PistioJson.decodeRideShareMemory(prefs.getString("memory", null) ?: "{}")
        set(v) { field = v; prefs.edit().putString("memory", PistioJson.encodeRideShareMemory(v)).apply() }

    private val _view = MutableStateFlow(RideShareView(memory = memory))
    val view: StateFlow<RideShareView> = _view.asStateFlow()

    private var followingId: String? = null
    private var followedAt = 0.0
    private var lastReply = RideSharesReply()
    /** Server down or restarting: skip polls for a while and log once per streak. */
    private val backoff = Backoff(baseS = 15.0, maxS = 600.0)

    /** Meet-ups come in the same answer ([MeetUpController]). */
    var onMeetUps: ((List<app.pistio.core.social.MeetUp>) -> Unit)? = null

    /** Signed in with a server session (guests and the demo have nothing to share with), or the debug fake. */
    val canShare: Boolean get() = (!isGuest() && server.hasSession) || DebugShare.on(context)

    init {
        scope.launch { navigator.active.collect { onRoute(it) } }
    }

    /** Signed out: friends' rides (and mine) go. */
    fun clear() {
        followingId = null
        lastReply = RideSharesReply()
        memory = RideShareMemory()
        _view.value = RideShareView()
    }

    /** Called right after friends' locations are fetched. */
    suspend fun poll() {
        if (isGuest() || !server.hasSession) { apply(RideSharesReply()); return }
        if (!backoff.ready(Time.now())) return
        val reply = runCatching { server.shares() }.getOrElse { e ->
            val status = PistioServer.status(e)
            if (!Backoff.isSignedOut(status) && backoff.failed(Time.now())) {
                Diag.error("share", "poll_failed", e, mapOf("status" to status, "retryInS" to backoff.waitS(Time.now()).toInt()))
            }
            return
        }
        backoff.succeeded().takeIf { n -> n > 0 }?.let { n -> Diag.log("share", "poll_recovered", mapOf("failures" to n)) }
        withContext(Dispatchers.Main.immediate) { onMeetUps?.invoke(reply.meetUps) }
        apply(reply)
    }

    private fun apply(reply: RideSharesReply) {
        lastReply = reply
        val now = Time.now()
        val withDebug = DebugShare.share(context, mapState.value?.first, now)?.let { fake ->
            reply.copy(shares = reply.shares.filter { it.id != fake.id } + fake.copy(following = fake.id == followingId))
        } ?: reply
        val v = RideShares.view(withDebug, memory, now, followingId, _view.value.following)
        followingId = v.following?.id
        memory = v.memory
        _view.value = v
        v.notify.forEach { notifyOnce(it) }
    }

    /** "Share ride" on the nav card. */
    fun share() {
        val a = navigator.active.value ?: return
        val map = mapState.value?.first ?: return
        val at = map.nodes.getOrNull(a.route.destinationNode) ?: return
        val dest = ShareDestination(at.latitude, at.longitude, a.title)
        if (isGuest() || !server.hasSession) {
            // Debug fake only: a local share with two made-up followers, so the nav card can be seen.
            if (DebugShare.on(context)) _view.value = _view.value.copy(mine = RideShares.local(SharePerson("me", "Me"), dest, Time.now())
                .copy(followers = listOf(SharePerson("debug-ana", "Ana"), SharePerson("debug-mihai", "Mihai"))))
            return
        }
        scope.launch {
            runCatching { server.createShare(dest, map.id) }
                .onSuccess { s ->
                    Diag.log("share", "create", mapOf("id" to s.id))
                    _view.value = _view.value.copy(mine = s)
                    navigator.reply(speech().texts.sharedWithFriendsHereThey)
                }
                .onFailure {
                    Diag.error("share", "create_failed", it)
                    navigator.reply(speech().texts.couldntShareTheRideCheck)
                }
        }
    }

    /** "Stop sharing" on the nav card, or my route ended. */
    fun endMine(reason: String = "stopped") {
        val mine = _view.value.mine ?: return
        _view.value = _view.value.copy(mine = null)
        Diag.log("share", "end", mapOf("id" to mine.id, "reason" to reason))
        if (!RideShares.isLocal(mine.id)) scope.launch { runCatching { server.endShare(mine.id) } }
    }

    /** "Follow" on the card: my own route there, with my own preferences and ETA. */
    fun follow(s: RideShare) {
        if (navigator.navigateTo(s.destination.coordinate, s.destination.name, announce = false, then = { followed(s) })) followed(s)
    }

    private fun followed(s: RideShare) {
        followingId = s.id
        followedAt = Time.now()
        Diag.log("share", "follow", mapOf("id" to s.id))
        _view.value = _view.value.copy(offer = null, following = s.copy(following = true))
        if (!RideShares.isLocal(s.id)) scope.launch {
            runCatching { server.followShare(s.id) }.onFailure { Diag.error("share", "follow_failed", it) }
        }
    }

    /** "Not now" on the card: this share's card doesn't come back. */
    fun dismiss(s: RideShare) {
        memory = RideShares.dismiss(memory, s.id)
        _view.value = _view.value.copy(offer = null, memory = memory)
    }

    private fun unfollow() {
        val id = followingId ?: return
        followingId = null
        _view.value = _view.value.copy(following = null)
        if (!RideShares.isLocal(id)) scope.launch { runCatching { server.unfollowShare(id) } }
    }

    /** My route changed: end my share when I arrive, stop or head elsewhere; closing my route stops following. */
    private fun onRoute(a: ActiveRoute?) {
        val now = Time.now()
        _view.value.mine?.let { mine ->
            val arrived = a?.state == RouteProgress.State.ARRIVED
            if (RideShares.shouldEnd(mine, a?.title, arrived, now)) endMine(if (arrived) "arrived" else if (a == null) "stopped" else "elsewhere")
        }
        val f = _view.value.following
        if (f != null && now - followedAt > 2 && (a == null || a.title != f.destination.name)) unfollow()
    }

    /** One quiet notification per share, ever: no sound while recording, never spoken. */
    private fun notifyOnce(s: RideShare) {
        if (RideShares.isLocal(s.id)) return
        if (android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val sp = speech()
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(Channels.offIcon(Channels.RIDE_SHARES,
                sp.texts.sharedRides, android.app.NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = android.app.PendingIntent.getActivity(context, 22,
            android.content.Intent(context, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP),
            android.app.PendingIntent.FLAG_IMMUTABLE)
        nm.notify(("share-" + s.id).hashCode(),
            androidx.core.app.NotificationCompat.Builder(context, Channels.RIDE_SHARES)
                .setSmallIcon(R.drawable.ic_stat_ski)
                .setContentTitle(RideShares.notificationTitle(s, sp)).setContentText(RideShares.notificationText(sp))
                .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true)
                .setCategory(androidx.core.app.NotificationCompat.CATEGORY_SOCIAL)
                .setTimeoutAfter(((s.endsAt - Time.now()).coerceAtLeast(60.0) * 1000).toLong())
                .setSilent(recording())
                .build())
    }

    /** Debug fake: re-applies the last reply so the made-up share appears without waiting for a poll. */
    fun refreshLocal() = apply(lastReply)
}

/**
 * Screenshots without a second phone, debug builds only: `adb shell setprop debug.pistio.fakeshare 1` makes a
 * made-up friend share a ride to a hut on the open map. Its id is local ([RideShares.isLocal]): following,
 * dismissing or ending it never reaches the server, and release builds ignore the switch.
 */
object DebugShare {
    fun on(context: Context): Boolean = app.pistio.android.BuildConfig.DEBUG && runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
            .invoke(null, "debug.pistio.fakeshare") as String == "1"
    }.getOrDefault(false)

    fun share(context: Context, map: ResortMap?, now: Double): RideShare? {
        if (map == null || !on(context)) return null
        val hut = map.pointsOfInterest.firstOrNull { it.name?.contains("Graffer", ignoreCase = true) == true }
            ?: map.pointsOfInterest.firstOrNull { it.name != null } ?: return null
        return RideShares.local(SharePerson("debug-friend", "Bogdan"), ShareDestination(hut.coordinate.latitude, hut.coordinate.longitude,
            hut.name ?: hut.displayName, "poi", hut.id), now)
    }
}
