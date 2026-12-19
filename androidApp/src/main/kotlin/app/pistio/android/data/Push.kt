package app.pistio.android.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.pistio.android.BuildConfig
import app.pistio.android.Diag
import app.pistio.android.MainActivity
import app.pistio.android.PistioApplication
import app.pistio.android.R
import app.pistio.core.i18n.Speech
import app.pistio.core.social.FriendRequestPrompt
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Friend requests while Pistio is closed, through Firebase Cloud Messaging. Off until the build has a
 * Firebase project (androidApp/google-services.json, read into BuildConfig at build time) and the server
 * has a service account; without them requests still show the next time the app opens.
 */
class PushRegistrar(
    private val context: Context,
    private val server: PistioServer,
    private val scope: CoroutineScope,
    private val speech: () -> Speech,
    private val recording: () -> Boolean,
    private val isReview: () -> Boolean,
    private val userId: () -> String,
    /** A push arrived: fetch requests now (the in-app prompt shows them). */
    private val onFriendPush: () -> Unit,
) {
    val configured: Boolean get() = BuildConfig.FIREBASE_APP_ID.isNotEmpty()
    private val prefs = context.getSharedPreferences("push", Context.MODE_PRIVATE)
    /** Asked Firebase for the token in this process already (register() runs with every sync). */
    @Volatile private var asked = false

    private fun firebase(): FirebaseApp? {
        if (!configured) return null
        return runCatching { FirebaseApp.getInstance() }.getOrNull() ?: runCatching {
            FirebaseApp.initializeApp(context, FirebaseOptions.Builder()
                .setApplicationId(BuildConfig.FIREBASE_APP_ID).setApiKey(BuildConfig.FIREBASE_API_KEY)
                .setProjectId(BuildConfig.FIREBASE_PROJECT_ID).setGcmSenderId(BuildConfig.FIREBASE_SENDER_ID).build())
        }.getOrNull()
    }

    /** After a server session exists: hands this phone's token to the server (store reviewers: never). */
    fun register() {
        if (asked || !server.hasSession || isReview() || firebase() == null) return
        asked = true
        scope.launch {
            runCatching { FirebaseMessaging.getInstance().token.await() }
                .onSuccess { tokenChanged(it) }
                .onFailure { Diag.log("push", "no_token", mapOf("error" to it.javaClass.simpleName), "warn") }
        }
    }

    fun tokenChanged(token: String) {
        if (!server.hasSession || isReview()) return
        // Battery: sent once per token, account and language, not on every sync.
        val key = "${userId()}|${speech().lang.tag}|$token"
        if (prefs.getString("sent", null) == key) return
        scope.launch {
            runCatching { server.putPushToken(token, speech().lang.tag) }
                .onSuccess { prefs.edit().putString("sent", key).apply(); Diag.log("push", "registered") }
                .onFailure { Diag.log("push", "register_failed", mapOf("status" to PistioServer.status(it)), "warn") }
        }
    }

    /** A data message from the server: { kind: friend_request | friend_accepted, name, title, body, quiet }. */
    /** "Filip started skiing at Madonna": the server's words (in my language); quiet while I ski; tap opens the map. */
    private fun friendDay(data: Map<String, String>, sp: app.pistio.core.i18n.Speech) {
        val title = data["title"] ?: return
        val body = data["body"].orEmpty()
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(DAY_CHANNEL, sp.t("Friends skiing", "Prieteni pe pârtie"), NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = PendingIntent.getActivity(context, 32,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify("friend-day".hashCode(),
            NotificationCompat.Builder(context, DAY_CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_ski)
                .setContentTitle(title).setContentText(body)
                .setContentIntent(open).setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                .setSilent(recording() || data["quiet"] == "1")
                .build())
    }

    fun received(data: Map<String, String>) {
        val kind = data["kind"] ?: return
        if (!kind.startsWith("friend_")) return
        Diag.log("push", "received", mapOf("kind" to kind))
        onFriendPush()
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) return
        val sp = speech()
        if (kind == "friend_day") { friendDay(data, sp); return }
        val name = data["name"].orEmpty()
        val title = FriendRequestPrompt.pushTitle(kind, name, sp.lang)
        val body = if (kind == "friend_accepted") sp.t("You're friends on Pistio now: you'll see each other on the map.",
            "Acum sunteți prieteni pe Pistio. Vă vedeți pe hartă.")
        else sp.t("Open Pistio to accept. Skiing is better with friends.", "Deschide Pistio ca să accepți. Schiul e mai frumos cu prietenii.")
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, sp.t("Friend requests", "Cereri de prietenie"), NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = PendingIntent.getActivity(context, 31,
            Intent(context, MainActivity::class.java).putExtra(EXTRA_FRIENDS, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(("friend-" + (data["requestId"] ?: name)).hashCode(),
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_ski)
                .setContentTitle(title).setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(open).setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                // Not chatty while skiing: it lands silently, no sound, no voice.
                .setSilent(recording() || data["quiet"] == "1")
                .build())
    }

    companion object {
        const val CHANNEL = "friend-requests"
        const val DAY_CHANNEL = "friend-days"
        const val EXTRA_FRIENDS = "app.pistio.FRIENDS"
    }
}

/** Receives FCM tokens and messages; everything else is [PushRegistrar]. */
class PistioMessagingService : FirebaseMessagingService() {
    private val push get() = (application as PistioApplication).container.push

    override fun onNewToken(token: String) = push.tokenChanged(token)

    override fun onMessageReceived(message: RemoteMessage) = push.received(message.data)
}
