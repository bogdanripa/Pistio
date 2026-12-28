package app.pistio.android.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.pistio.android.AppViewModel
import app.pistio.android.Diag

/**
 * Location, asked only when someone taps something that needs it ("Turn on location", the map's location button), never at
 * launch. [granted]: allowed now, re-read when the app comes back. [blocked]: Android no longer shows its question
 * (refused twice), so [ask] opens Pistio's settings instead. Android only says so once it's asked: after a restart the
 * first tap finds out, and goes on to the settings by itself instead of doing nothing.
 */
class LocationAsk(val granted: Boolean, val blocked: Boolean, val ask: (then: () -> Unit) -> Unit)

@Composable
fun rememberLocationAsk(vm: AppViewModel, from: String): LocationAsk {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(vm.tracker.hasPermission) }
    var blocked by remember { mutableStateOf(false) }
    var then by remember { mutableStateOf<(() -> Unit)?>(null) }
    var askedAt by remember { mutableStateOf(0L) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) granted = vm.tracker.hasPermission }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = vm.tracker.hasPermission
        blocked = !granted && (context as? Activity)?.let {
            !ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.ACCESS_FINE_LOCATION)
        } == true
        Diag.log("permission", "location_result", mapOf("granted" to granted, "blocked" to blocked, "from" to from))
        if (granted) then?.invoke()
        // Refused faster than anyone can answer: no question was shown.
        else if (blocked && SystemClock.elapsedRealtime() - askedAt < 400) openAppSettings(context)
        then = null
    }
    return LocationAsk(granted, blocked) { next ->
        when {
            granted -> next()
            blocked -> openAppSettings(context)
            else -> {
                then = next
                askedAt = SystemClock.elapsedRealtime()
                launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        }
    }
}

/** Notifications may be shown (always true before Android 13). */
fun notificationsAllowed(context: Context): Boolean = Build.VERSION.SDK_INT < 33 ||
    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

/**
 * Asks for notifications at a moment they make sense: an alert switched on, or the first friend or request on the
 * Friends tab. Returns the asking; with [once], at most once ever on this phone. [done] runs after the answer.
 */
@Composable
fun rememberNotificationsAsk(from: String, once: Boolean = false, done: () -> Unit = {}): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        Diag.log("permission", "notifications_result", mapOf("granted" to ok, "from" to from))
        done()
    }
    val prefs = remember { context.getSharedPreferences("permissions", Context.MODE_PRIVATE) }
    return {
        if (Build.VERSION.SDK_INT < 33 || notificationsAllowed(context) || (once && prefs.getBoolean("notificationsAsked", false))) done()
        else {
            prefs.edit().putBoolean("notificationsAsked", true).apply()
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
