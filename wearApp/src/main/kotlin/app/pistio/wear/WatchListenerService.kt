package app.pistio.wear

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import app.pistio.core.guidance.Turn
import app.pistio.core.watch.WatchState
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.WearableListenerService

/**
 * Receives state from the phone. On each new instruction the wrist gets a pattern you can feel without
 * looking: two taps for left, three for right, one long for straight on or a lift ahead.
 */
class WatchListenerService : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        events.forEach { PhoneLink.accept(it.dataItem) }
        val s = PhoneLink.state.value
        val prefs = getSharedPreferences("watch", Context.MODE_PRIVATE)
        if (s.announcementId > prefs.getLong("lastAnnouncement", 0) && s.lastAnnouncement != null) {
            prefs.edit().putLong("lastAnnouncement", s.announcementId).apply()
            Haptics.play(this, s.nextTurn, s.arrived || s.lastAnnouncement?.startsWith("You've arrived") == true)
            notify(s)
        } else if (s.announcementId < prefs.getLong("lastAnnouncement", 0)) {
            // Phone app restarted; its counter starts again.
            prefs.edit().putLong("lastAnnouncement", s.announcementId).apply()
        }
    }

    private fun notify(s: WatchState) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("guidance", s.t("Guidance", "Indicații"), NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(false) // our own patterns
        })
        val open = PendingIntent.getActivity(this, 0, Intent(this, WatchActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = android.app.Notification.Builder(this, "guidance")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(s.nextShort ?: "Pistio")
            .setContentText(s.lastAnnouncement)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setLocalOnly(true)
            .build()
        runCatching { nm.notify(1, n) }
    }
}

object Haptics {
    fun play(context: Context, turn: Turn?, arrived: Boolean) {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        } ?: return
        val pattern = when {
            arrived -> longArrayOf(0, 400, 150, 400)
            turn == Turn.LEFT || turn == Turn.KEEP_LEFT -> longArrayOf(0, 90, 120, 90)
            turn == Turn.RIGHT || turn == Turn.KEEP_RIGHT -> longArrayOf(0, 90, 120, 90, 120, 90)
            else -> longArrayOf(0, 350)
        }
        vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
    }
}
