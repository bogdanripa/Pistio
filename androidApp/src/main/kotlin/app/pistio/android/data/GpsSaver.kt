package app.pistio.android.data

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import app.pistio.android.Diag
import app.pistio.android.PistioApplication
import app.pistio.android.R
import app.pistio.core.activity.ProblemNotices
import app.pistio.core.activity.RecordingProblem

/**
 * What on the phone keeps a ski day from being recorded: Battery Saver, which on some phones stops the GPS as soon as the screen is off
 * even for an app that records, or a location that's switched off or limited. Nothing an app does gets around these, so the skier is told,
 * once a day for each, also when it happens in the middle of the day (Bogdan, 29 Dec 2026).
 */
class GpsSaver(private val context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val nm = context.getSystemService(NotificationManager::class.java)
    private val store = context.getSharedPreferences("recording_problems", Context.MODE_PRIVATE)
    private val notices = ProblemNotices(store.getString("told", null)) { store.edit().putString("told", it).apply() }
    /** The one in the shade now. */
    private var shown: RecordingProblem? = null

    val on: Boolean get() = power?.isPowerSaveMode == true

    /** What Battery Saver does to location right now, for the logs. */
    val mode: String get() = when (if (on && Build.VERSION.SDK_INT >= 28) power?.locationPowerSaveMode else PowerManager.LOCATION_MODE_NO_CHANGE) {
        PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF -> "gps_off_with_screen"
        PowerManager.LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF -> "all_off_with_screen"
        PowerManager.LOCATION_MODE_THROTTLE_REQUESTS_WHEN_SCREEN_OFF -> "slow_with_screen_off"
        PowerManager.LOCATION_MODE_FOREGROUND_ONLY -> "foreground_only"
        else -> "no_change"
    }

    /** The day is over: nothing to fix any more. */
    fun clear() { shown = null; nm.cancel(NOTIFICATION) }

    /** Battery Saver is on and will stop the GPS with the screen: asked about before a day starts. */
    val stopsTheDay: Boolean get() = problem() == RecordingProblem.BATTERY_SAVER

    /** They read it before START and went on anyway: no notification about it today. */
    fun knows() = notices.told(RecordingProblem.BATTERY_SAVER, java.time.LocalDate.now().toString())

    /** The setting that keeps this day from being recorded, if any. An app that records counts as in the foreground. */
    private fun problem(): RecordingProblem? {
        fun may(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
        val lm = context.getSystemService(LocationManager::class.java)
        return when {
            !may(Manifest.permission.ACCESS_FINE_LOCATION) ->
                if (may(Manifest.permission.ACCESS_COARSE_LOCATION)) RecordingProblem.LOCATION_ROUGH else RecordingProblem.LOCATION_REFUSED
            lm != null && !LocationManagerCompat.isLocationEnabled(lm) -> RecordingProblem.LOCATION_OFF
            mode != "no_change" && mode != "foreground_only" -> RecordingProblem.BATTERY_SAVER
            else -> null
        }
    }

    /**
     * Called now and then while a day records, when Battery Saver changes, and as Pistio leaves the screen ([leaving]). While Pistio is on
     * the screen the notification waits: right after START nobody reads it (29 Dec 2026), and nothing is lost before the screen goes off.
     */
    @SuppressLint("MissingPermission")
    fun check(leaving: Boolean = false) {
        val problem = problem()
        if (shown != null && shown != problem) { nm.cancel(NOTIFICATION); shown = null }
        if (problem == null || shown == problem) return
        val today = java.time.LocalDate.now().toString()
        if (notices.wasTold(problem, today) || (!leaving && onScreen())) return
        val allowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
        Diag.log("recording", "problem_notice", mapOf("problem" to problem.key, "mode" to mode, "shown" to allowed), "warn")
        notices.told(problem, today)
        if (!allowed) return
        shown = problem
        val texts = (context.applicationContext as PistioApplication).container.speech().texts
        // A channel of its own, so that it always pops up and sounds, whatever the skier chose for reminders.
        nm.createNotificationChannel(Channels.offIcon(Channels.RECORDING_PROBLEM, texts.skiDayRecording, NotificationManager.IMPORTANCE_HIGH))
        val settings = PendingIntent.getActivity(context, 0, when (problem) {
            RecordingProblem.BATTERY_SAVER -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            RecordingProblem.LOCATION_OFF -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(NOTIFICATION, NotificationCompat.Builder(context, Channels.RECORDING_PROBLEM)
            .setSmallIcon(R.drawable.ic_stat_ski)
            .setContentTitle(problem.title(texts)).setContentText(problem.text(texts))
            .setStyle(NotificationCompat.BigTextStyle().bigText(problem.text(texts)))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(settings)
            .addAction(0, texts.openSettings, settings)
            .setAutoCancel(true)
            .build())
    }

    /** An activity of Pistio is on the screen (a recording alone counts as a foreground service). */
    private fun onScreen(): Boolean = ActivityManager.RunningAppProcessInfo().also { ActivityManager.getMyMemoryState(it) }
        .importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND

    private companion object { const val NOTIFICATION = 46 }
}
