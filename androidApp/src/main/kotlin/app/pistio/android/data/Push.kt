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
import app.pistio.core.social.ChatKey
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
    /** A friend's meet-up arrived: fetch it now. */
    /** A friend set a meeting point; true: for a group, so its chat has it too. */
    private val onMeetUp: (Boolean) -> Unit = {},
    /** A quick message arrived: into its thread (returns it, or null when the push isn't one). */
    private val onMessage: (Map<String, String>) -> app.pistio.core.social.QuickMessage? = { null },
    /** Where this phone was last seen (fresh-snow pushes show only within their radius). */
    private val lastPlace: () -> Pair<app.pistio.core.Coordinate, Double>? = { null },
    /** The chat on screen ([app.pistio.core.social.ChatKey]): its messages show there, no notification. */
    private val visibleChat: () -> String? = { null },
    /** How many messages of a chat I haven't seen: the number on its notification, and so on the app's icon. */
    private val unread: (String) -> Int = { 0 },
    /** This phone still counts itself at that ski area (the 7 AM briefing shows only then). */
    private val stayingAt: (String?) -> Boolean = { false },
    /** An account is on this phone: friends' notifications are only for it. */
    private val signedIn: () -> Boolean = { true },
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

    /** The token the server has for this phone, or null. */
    val token: String? get() = prefs.getString("token", null)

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

    /** Signed out: the next sign-in registers this phone again. Returns the token the server had. */
    fun forget(): String? {
        val t = token
        asked = false
        prefs.edit().remove("sent").remove("token").apply()
        return t
    }

    fun tokenChanged(token: String) {
        if (!server.hasSession || isReview()) return
        // Battery: sent once per token, account and language, not on every sync.
        val key = "${userId()}|${speech().lang.tag}|$token|${AppUpdate.BUILD}|${java.util.TimeZone.getDefault().id}"
        if (prefs.getString("sent", null) == key) return
        scope.launch {
            runCatching { server.putPushToken(token, speech().lang.tag, AppUpdate.BUILD, AppUpdate.channel(context)) }
                .onSuccess { prefs.edit().putString("sent", key).putString("token", token).apply(); Diag.log("push", "registered") }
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
            nm.createNotificationChannel(Channels.offIcon(DAY_CHANNEL, sp.texts.friendsSkiing, NotificationManager.IMPORTANCE_DEFAULT))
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

    /**
     * "Sergiu: You OK? 🙂": the server's words (in my language). Silent mid-run (the server says quiet), except
     * "Need help", which rings on its own channel. Tap: their sheet, with the conversation; for a group's message
     * ("Dolomites crew", "Ioana: Lunch?") the group's chat.
     */
    private fun message(data: Map<String, String>, sp: app.pistio.core.i18n.Speech) {
        val m = onMessage(data) ?: return
        val urgent = data["urgent"] == "1"
        val chat = m.groupId?.let { ChatKey.group(it) } ?: ChatKey.person(m.fromId)
        if (visibleChat() == chat && !urgent) return
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) return
        val title = data["title"] ?: data["name"] ?: return
        val body = data["body"].orEmpty()
        val channel = if (urgent) HELP_CHANNEL else MESSAGE_CHANNEL
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            // High: a banner over whatever is on screen, like on iPhone (setSilent below keeps it down mid-run). The old
            // channel had none, and Android never raises a channel: what someone turned down or off there carries over.
            val old = if (urgent) null else nm.getNotificationChannel(OLD_MESSAGE_CHANNEL)?.importance
            nm.createNotificationChannel(NotificationChannel(channel, app.pistio.core.social.QuickMessages.channelName(sp, urgent),
                old?.takeIf { it < NotificationManager.IMPORTANCE_DEFAULT } ?: NotificationManager.IMPORTANCE_HIGH))
            if (old != null) nm.deleteNotificationChannel(OLD_MESSAGE_CHANNEL)
        }
        val open = PendingIntent.getActivity(context, chat.hashCode(),
            Intent(context, MainActivity::class.java).putExtra(if (m.groupId != null) EXTRA_GROUP_ID else EXTRA_FRIEND_ID, m.groupId ?: m.fromId).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // One per chat, tagged with it so it goes when the chat is read ([messagesRead]).
        nm.notify(chat, MESSAGE_ID,
            NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_stat_ski)
                .setContentTitle(title).setContentText(body)
                .setNumber(unread(chat).coerceAtLeast(1))
                // A typed message can be longer than one line.
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(open).setAutoCancel(true)
                .setCategory(if (urgent) NotificationCompat.CATEGORY_CALL else NotificationCompat.CATEGORY_MESSAGE)
                .setPriority(if (urgent) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_HIGH)
                .setSilent(!urgent && (recording() || data["quiet"] == "1"))
                .build())
    }

    /** Notifications of chats I've read since go, and with them their part of the number on the app's icon. */
    fun messagesRead(stillUnread: Set<String>) {
        val nm = context.getSystemService(NotificationManager::class.java)
        runCatching { nm.activeNotifications.filter { it.id == MESSAGE_ID && it.tag != null && it.tag !in stillUnread }.forEach { nm.cancel(it.tag, it.id) } }
    }

    /** What Pistio put in the shade, without the header Android adds over a few of them (taking that away could take them all). */
    private fun ours(nm: NotificationManager) =
        nm.activeNotifications.filter { it.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY == 0 }

    /** Requests answered in the app, or taken back: their notifications go. [waiting]: what the server said when asked at [asked] (ms). */
    fun requestsAnswered(waiting: Set<String>, asked: Long) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val keep = waiting.map { "friend-$it".hashCode() }.toSet()
        runCatching { ours(nm).filter { it.notification.channelId == CHANNEL && it.postTime < asked && it.id !in keep }.forEach { nm.cancel(it.tag, it.id) } }
    }

    /** What the shade holds as the app opens, so a number on the icon can be explained from the logs. Kinds only, no words. */
    fun logShade() {
        val nm = context.getSystemService(NotificationManager::class.java)
        val kinds = runCatching { ours(nm).mapNotNull { it.notification.channelId } }.getOrDefault(emptyList())
        if (kinds.isNotEmpty()) Diag.log("push", "in_shade", mapOf("n" to kinds.size, "channels" to kinds.sorted().joinToString(" ")))
    }

    /** "New Pistio version": tap opens where it's installed from (Google Play or the website's APK). */
    private fun update(data: Map<String, String>) {
        val title = data["title"] ?: return
        val url = if (AppUpdate.channel(context) == "play") "https://play.google.com/store/apps/details?id=app.pistio.android"
            else data["url"] ?: return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(Channels.offIcon(UPDATE_CHANNEL, speech().texts.appUpdates, NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(context, 33, Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify("app-update".hashCode(),
            NotificationCompat.Builder(context, UPDATE_CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_ski)
                .setContentTitle(title).setContentText(data["body"].orEmpty())
                .setContentIntent(open).setAutoCancel(true)
                .setSilent(true)
                .build())
    }

    /** "Good morning, Madonna di Campiglio! ☀️": the server's words. Tap: the resort page, today next to yesterday. */
    private fun briefing(data: Map<String, String>) {
        val title = data["title"] ?: return
        val body = data["body"].orEmpty()
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(Channels.offIcon(BRIEFING_CHANNEL, speech().texts.n7AmWeather, NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(FreshSnow.EXTRA_RESORT, true).putExtra(EXTRA_BRIEFING, true).putExtra(FreshSnow.EXTRA_AREA, data["areaName"])
            .apply {
                data["lat"]?.toDoubleOrNull()?.let { putExtra(FreshSnow.EXTRA_LAT, it) }
                data["lon"]?.toDoubleOrNull()?.let { putExtra(FreshSnow.EXTRA_LON, it) }
            }
        nm.notify("briefing".hashCode(), NotificationCompat.Builder(context, BRIEFING_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_ski)
            .setContentTitle(title).setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(PendingIntent.getActivity(context, 34, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true)
            .setSilent(recording())
            .build())
        Diag.log("briefing", "shown", mapOf("area" to data["area"]))
    }

    /** "George joined the Madonna group using the group link": the server's words, quiet while skiing. */
    private fun group(data: Map<String, String>) {
        val sp = speech()
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(Channels.offIcon(GROUP_CHANNEL, sp.texts.groups, NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = PendingIntent.getActivity(context, 33,
            Intent(context, MainActivity::class.java).putExtra(EXTRA_FRIENDS, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val body = data["body"].orEmpty()
        nm.notify(("group-" + data["groupId"].orEmpty()).hashCode(),
            NotificationCompat.Builder(context, GROUP_CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_ski)
                .setContentTitle(data["title"].orEmpty()).setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(open).setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                .setSilent(recording() || data["quiet"] == "1")
                .build())
    }

    /** A new event, a reminder of one I'm going to, a change to it or the organizer's message: the server's words. Tap: its page, or the list. */
    private fun event(data: Map<String, String>) {
        val title = data["title"] ?: return
        val body = data["body"].orEmpty()
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(Channels.offIcon(EVENT_CHANNEL, speech().texts.events, NotificationManager.IMPORTANCE_DEFAULT))
        val id = ("event-" + data["what"] + data["slug"]).hashCode()
        val open = PendingIntent.getActivity(context, id,
            Intent(context, MainActivity::class.java).putExtra(EXTRA_EVENT, data["slug"].orEmpty()).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(id, NotificationCompat.Builder(context, EVENT_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_ski)
            .setContentTitle(title).setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open).setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setSilent(recording())
            .build())
    }

    /** A friend set a meeting point: the server's words. Tap: the Ski screen, where its card has "Take me there". */
    private fun meetUp(data: Map<String, String>) {
        val title = data["title"] ?: return
        val body = data["body"].orEmpty()
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(Channels.offIcon(Channels.MEET_UPS, speech().texts.meetUp, NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(context, 34,
            Intent(context, MainActivity::class.java).putExtra(EXTRA_MEET_UP, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify("meet-up".hashCode(), NotificationCompat.Builder(context, Channels.MEET_UPS)
            .setSmallIcon(R.drawable.ic_stat_ski)
            .setContentTitle(title).setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open).setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setTimeoutAfter((app.pistio.core.social.MeetUps.LASTS_S * 1000).toLong())
            .setSilent(data["quiet"] == "1")
            .build())
    }

    fun received(data: Map<String, String>) {
        val kind = data["kind"] ?: return
        if (kind == "update") {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return
            update(data); return
        }
        // Fresh snow (silent; shown only when we're near) and season openings (a normal notice): the resort's page.
        if (kind == "snow" || kind == "season") {
            Diag.log("push", "received", mapOf("kind" to kind))
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return
            if (kind == "snow") lastPlace().let { FreshSnow.received(context, data, it?.first, it?.second) }
            else FreshSnow.show(context, data["title"].orEmpty(), data["body"].orEmpty(), data["lat"]?.toDoubleOrNull(),
                data["lon"]?.toDoubleOrNull(), 32, data["areaName"] ?: data["area"])
            return
        }
        if (kind == "briefing") {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return
            // Left since (the server may not have heard yet): nothing.
            if (stayingAt(data["area"])) briefing(data) else Diag.log("briefing", "skipped", mapOf("area" to data["area"]))
            return
        }
        // Signed out without signal: the server may not have heard yet.
        if (!signedIn()) return
        if (kind == "event") {
            Diag.log("push", "received", mapOf("kind" to kind))
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return
            event(data); return
        }
        if (kind == "meet_up") {
            Diag.log("push", "received", mapOf("kind" to kind))
            onMeetUp(data["groupId"] != null)
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return
            meetUp(data); return
        }
        if (kind == "group") {
            Diag.log("push", "received", mapOf("kind" to kind))
            onFriendPush()
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return
            group(data); return
        }
        if (kind == "group_message") {
            Diag.log("push", "received", mapOf("kind" to kind))
            message(data, speech()); return
        }
        if (!kind.startsWith("friend_")) return
        Diag.log("push", "received", mapOf("kind" to kind))
        // A message carries itself: nothing to fetch.
        if (kind == "friend_message") { message(data, speech()); return }
        onFriendPush()
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) return
        val sp = speech()
        if (kind == "friend_day") { friendDay(data, sp); return }
        val name = data["name"].orEmpty()
        val title = FriendRequestPrompt.pushTitle(kind, name, sp.lang)
        // Only a request waits for an answer, so only it counts on the icon.
        val channel = if (kind == "friend_accepted") Channels.NEW_FRIENDS else CHANNEL
        val body = if (kind == "friend_accepted") sp.texts.youreFriendsOnPistioNowYoull
        else sp.texts.openPistioToAcceptSkiing
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                if (kind == "friend_accepted") Channels.offIcon(channel, sp.texts.aNewFriends, NotificationManager.IMPORTANCE_DEFAULT)
                else NotificationChannel(channel, sp.texts.friendRequests, NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = PendingIntent.getActivity(context, 31,
            Intent(context, MainActivity::class.java).putExtra(EXTRA_FRIENDS, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(("friend-" + (data["requestId"] ?: name)).hashCode(),
            NotificationCompat.Builder(context, channel)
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
        const val DAY_CHANNEL = Channels.FRIEND_DAYS
        const val UPDATE_CHANNEL = Channels.UPDATES
        const val GROUP_CHANNEL = Channels.GROUPS
        const val BRIEFING_CHANNEL = Channels.BRIEFING
        const val EVENT_CHANNEL = Channels.EVENTS
        /** Opens this event, or the list when it's empty. */
        const val EXTRA_EVENT = "app.pistio.EVENT"
        const val EXTRA_BRIEFING = "app.pistio.BRIEFING"
        const val EXTRA_FRIENDS = "app.pistio.FRIENDS"
        /** The Ski screen, for a friend's meet-up. */
        const val EXTRA_MEET_UP = "app.pistio.MEET_UP"
        const val MESSAGE_CHANNEL = "chat-messages"
        /** Until build 44: sound, but no banner. */
        const val OLD_MESSAGE_CHANNEL = "friend-messages"
        const val HELP_CHANNEL = "friend-help"
        /** Opens this friend's sheet (a tapped message). */
        const val EXTRA_FRIEND_ID = "app.pistio.FRIEND_ID"
        /** Opens this group's chat. */
        const val EXTRA_GROUP_ID = "app.pistio.GROUP_ID"
        /** Message notifications: this id, tagged with the chat. */
        const val MESSAGE_ID = 40
    }
}

/** Receives FCM tokens and messages; everything else is [PushRegistrar]. */
class PistioMessagingService : FirebaseMessagingService() {
    private val push get() = (application as PistioApplication).container.push

    override fun onNewToken(token: String) = push.tokenChanged(token)

    override fun onMessageReceived(message: RemoteMessage) = push.received(message.data)
}
