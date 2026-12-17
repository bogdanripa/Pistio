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
                  else speech.t("${alerts.size} friends are nearby.", "${alerts.size} prieteni sunt în apropiere."))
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
            nm.createNotificationChannel(NotificationChannel("friends", sp.t("Friends nearby", "Prieteni în apropiere"), NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = PendingIntent.getActivity(context, 20, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(("nearby-" + a.friendId).hashCode(), NotificationCompat.Builder(context, "friends")
            .setSmallIcon(R.drawable.ic_stat_ski)
            .setContentTitle(a.title).setContentText(a.text)
            .setContentIntent(open).setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .build())
    }
}

/** "Report a problem" outbox: kept on the phone until the backend accepts reports. */
class ProblemRepository(filesDir: File, private val scope: CoroutineScope) {
    private val file = File(filesDir, "community/problems.json").apply { parentFile?.mkdirs() }
    private val _all = MutableStateFlow(runCatching { PistioJson.decodeProblems(file.readText()) }.getOrDefault(emptyList()))
    val all: StateFlow<List<ProblemReport>> = _all.asStateFlow()

    fun submit(r: ProblemReport) {
        _all.value = _all.value + r
        val json = PistioJson.encodeProblems(_all.value)
        scope.launch(Dispatchers.IO) { file.writeText(json) }
    }
}
