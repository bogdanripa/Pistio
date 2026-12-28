package app.pistio.android.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.pistio.android.MainActivity
import app.pistio.android.R
import app.pistio.core.PistioJson
import app.pistio.core.Time
import app.pistio.core.community.ProblemOutbox
import app.pistio.core.community.ProblemReport
import app.pistio.core.i18n.Speech
import app.pistio.core.social.NearbyAlert
import app.pistio.core.social.NearbyFriends
import app.pistio.core.social.NearbyMemory
import app.pistio.core.social.Sighting
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * "George is nearby": a notification and a spoken line, only when George was away for a while
 * (shared [NearbyFriends] decides). Memory survives restarts so reopening the app doesn't re-announce.
 */
class NearbyAnnouncer(private val context: Context, private val speak: (String) -> Unit) {
    private val prefs = context.getSharedPreferences("nearby", Context.MODE_PRIVATE)
    private val detector = NearbyFriends()
    private val _last = MutableStateFlow<NearbyAlert?>(null)
    /** The latest alert, for an in-app banner. */
    val last: StateFlow<NearbyAlert?> = _last.asStateFlow()
    fun dismiss() { _last.value = null }

    /** Signed out: who was near me, and when, goes. */
    fun clear() {
        _last.value = null
        prefs.edit().remove("memory").apply()
    }

    private var memory: NearbyMemory
        get() = prefs.getString("memory", null)?.let { runCatching { PistioJson.decodeNearby(it) }.getOrNull() } ?: NearbyMemory()
        set(v) { prefs.edit().putString("memory", PistioJson.encodeNearby(v)).apply() }

    /** Not chatty: speaks at most once every 10 minutes, never while skiing downhill (the banner and a
     *  notification still show), and several friends at once become one line. */
    private var lastSpoken = 0.0

    fun check(me: app.pistio.core.Coordinate?, friends: List<Sighting>, active: Boolean, skiing: Boolean, speech: Speech) {
        val (alerts, mem) = detector.check(me, friends, memory, Time.now(), active, speech)
        memory = mem
        val now = Time.now()
        if (alerts.isNotEmpty() && !skiing && now - lastSpoken >= 600) {
            lastSpoken = now
            speak(if (alerts.size == 1) alerts[0].spoken
                  else speech.texts.friendsAreNearby(alerts.size))
        }
        alerts.forEach { a ->
            _last.value = a
            notify(a, speech)
        }
    }

    private fun notify(a: NearbyAlert, sp: Speech) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(Channels.offIcon(Channels.NEARBY, sp.texts.friendsNearby, NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = PendingIntent.getActivity(context, 20, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(("nearby-" + a.friendId).hashCode(), NotificationCompat.Builder(context, Channels.NEARBY)
            .setSmallIcon(R.drawable.ic_stat_ski)
            .setContentTitle(a.title).setContentText(a.text)
            .setContentIntent(open).setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .build())
    }
}

/**
 * "Report a problem" and map corrections on their way to the server (Shared [ProblemOutbox]): kept on the phone until
 * it has them, however long that takes.
 */
class ProblemRepository(filesDir: File, private val server: PistioServer, private val scope: CoroutineScope) {
    private val file = File(filesDir, "community/problems.json")
    private val lock = kotlinx.coroutines.sync.Mutex()
    private val outbox = ProblemOutbox(runCatching { file.readText() }.getOrNull())

    init { Connectivity.onBackOnline { flush() } }

    fun submit(r: ProblemReport) {
        scope.launch(Dispatchers.IO) {
            lock.withLock {
                outbox.add(r)
                file.writeWhole(outbox.encode())
                app.pistio.android.Diag.log("problems", "reported",
                    mapOf("kind" to r.kind.name, "waiting" to outbox.size, "online" to Connectivity.isOnline))
            }
            send()
        }
    }

    /** I took [c] back: what's still waiting about it isn't sent, and if it's gone already, the team hears so. */
    fun takeBack(c: app.pistio.core.community.Contribution, client: String) {
        scope.launch(Dispatchers.IO) {
            val unsent = lock.withLock { outbox.takeBack(c.id).also { if (it) file.writeWhole(outbox.encode()) } }
            if (!unsent) submit(ProblemReport.takenBack(c, client, app.pistio.core.Time.now()))
        }
    }

    /** Sends what's waiting, oldest first. After a report, once signed in, and when the connection is back. */
    fun flush() { scope.launch(Dispatchers.IO) { send() } }

    private suspend fun send() = lock.withLock {
        if (!Connectivity.isOnline) return@withLock
        var sent = 0
        while (true) {
            val r = outbox.next() ?: break
            val status = server.post(ProblemOutbox.PATH, ProblemOutbox.body(r))
            if (!outbox.answered(r.id, status)) {
                app.pistio.android.Diag.log("problems", "send_paused", mapOf("status" to status, "waiting" to outbox.size),
                    if (status == 0 || status == 401) "debug" else "warn")
                break
            }
            file.writeWhole(outbox.encode())
            if (status in 200..299) sent++ else app.pistio.android.Diag.log("problems", "refused", mapOf("status" to status), "warn")
        }
        if (sent > 0) app.pistio.android.Diag.log("problems", "sent", mapOf("n" to sent, "waiting" to outbox.size))
    }
}
