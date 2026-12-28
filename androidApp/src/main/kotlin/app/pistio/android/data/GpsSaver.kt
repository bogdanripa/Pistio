package app.pistio.android.data

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.pistio.android.Diag
import app.pistio.android.PistioApplication
import app.pistio.android.R

/**
 * On some phones Battery Saver stops the GPS, or slows it down, as soon as the screen is off, even for an app that records
 * a ski day: no track, so no runs. Nothing an app does gets around it, so the skier is told, once a day's recording.
 */
class GpsSaver(private val context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)
    private var told = false

    val on: Boolean get() = power?.isPowerSaveMode == true

    /** What Battery Saver does to location right now, for the logs. */
    val mode: String get() = when (if (on && Build.VERSION.SDK_INT >= 28) power?.locationPowerSaveMode else PowerManager.LOCATION_MODE_NO_CHANGE) {
        PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF -> "gps_off_with_screen"
        PowerManager.LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF -> "all_off_with_screen"
        PowerManager.LOCATION_MODE_THROTTLE_REQUESTS_WHEN_SCREEN_OFF -> "slow_with_screen_off"
        PowerManager.LOCATION_MODE_FOREGROUND_ONLY -> "foreground_only"
        else -> "no_change"
    }

    /** A new day records: it may be said again. */
    fun reset() { told = false; context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION) }

    /** Called now and then while a day records. Only for what really costs the track; an app that records counts as in the foreground. */
    @SuppressLint("MissingPermission")
    fun check() {
        val mode = mode
        val nm = context.getSystemService(NotificationManager::class.java)
        if (mode == "no_change" || mode == "foreground_only") { if (told) nm.cancel(NOTIFICATION); return }
        if (told) return
        told = true
        val allowed = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        Diag.log("recording", "battery_saver_warning", mapOf("mode" to mode, "shown" to allowed), "warn")
        if (!allowed) return
        val texts = (context.applicationContext as PistioApplication).container.speech().texts
        nm.createNotificationChannel(Channels.offIcon(Channels.SKI_DAY, texts.skiDay, NotificationManager.IMPORTANCE_HIGH))
        val settings = PendingIntent.getActivity(context, 0, Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(NOTIFICATION, NotificationCompat.Builder(context, Channels.SKI_DAY)
            .setSmallIcon(R.drawable.ic_stat_ski)
            .setContentTitle(texts.batterySaverTitle).setContentText(texts.batterySaverText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(texts.batterySaverText))
            .setContentIntent(settings)
            .setAutoCancel(true)
            .build())
    }

    private companion object { const val NOTIFICATION = 46 }
}
