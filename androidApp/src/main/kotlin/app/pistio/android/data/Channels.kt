package app.pistio.android.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import app.pistio.android.Diag

/**
 * The number on the app's icon is what waits in Pistio: unread messages and friend requests, as on iPhone. Android has
 * no call for it: phones count the notifications in the shade, whatever they're about. So every other channel (events,
 * weather, reminders…) says it doesn't count.
 */
object Channels {
    private const val OFF_ICON = "-off-icon"

    const val FRIEND_DAYS = "friend-days$OFF_ICON"
    const val UPDATES = "app-updates$OFF_ICON"
    const val GROUPS = "friend-groups$OFF_ICON"
    const val BRIEFING = "briefing$OFF_ICON"
    const val EVENTS = "events$OFF_ICON"
    const val NEW_FRIENDS = "new-friends$OFF_ICON"
    const val NEARBY = "friends$OFF_ICON"
    const val NUDGE = "friends-nudge$OFF_ICON"
    const val SNOW = "snow$OFF_ICON"
    const val RIDE_SHARES = "ride-shares$OFF_ICON"
    const val SKI_DAY = "reminders$OFF_ICON"
    const val RECORDING = "recording$OFF_ICON"
    /** This one and the meet-ups: never counted, nothing to move. */
    const val RECORDING_PROBLEM = "recording-problem$OFF_ICON"
    const val MEET_UPS = "meet-ups$OFF_ICON"
    const val BURST = "burst$OFF_ICON"

    private val all = listOf(FRIEND_DAYS, UPDATES, GROUPS, BRIEFING, EVENTS, NEW_FRIENDS, NEARBY, NUDGE, SNOW, RIDE_SHARES,
        SKI_DAY, RECORDING, BURST)

    /** One of the channels above, ready for createNotificationChannel. */
    fun offIcon(id: String, name: String, importance: Int) =
        NotificationChannel(id, name, importance).apply { setShowBadge(false) }

    /**
     * Until build 57 these channels counted, and Android never lets an app change that on a channel it has. Each one
     * moves to a new id with what the skier chose for it; the old one goes, and its forgotten notifications with it.
     */
    fun moveOld(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val there = runCatching { nm.notificationChannels.associateBy { it.id } }.getOrDefault(emptyMap())
        for (id in all) {
            val old = there[id.removeSuffix(OFF_ICON)] ?: continue
            runCatching {
                nm.createNotificationChannel(offIcon(id, old.name.toString(), old.importance).apply {
                    setSound(old.sound, old.audioAttributes)
                    enableVibration(old.shouldVibrate())
                })
                // Refused while a recording still shows on it: next time.
                nm.deleteNotificationChannel(old.id)
            }.onFailure { Diag.log("push", "channel_not_moved", mapOf("channel" to id, "error" to it.javaClass.simpleName), "warn") }
        }
    }
}
