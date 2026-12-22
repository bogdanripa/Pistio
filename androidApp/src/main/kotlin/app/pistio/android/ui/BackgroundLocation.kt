package app.pistio.android.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.DownhillSkiing
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.Diag
import app.pistio.core.i18n.Speech

/** "Allow all the time" granted now: re-read whenever the screen comes back (the user may have been to Settings). */
@Composable
fun rememberBackgroundGranted(vm: AppViewModel): Boolean {
    val presence = vm.container.presence
    var granted by remember { mutableStateOf(presence.hasBackgroundPermission) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                val now = presence.hasBackgroundPermission
                if (now != granted) {
                    Diag.log("permission", "background_changed", mapOf("granted" to now))
                    presence.refresh("permission")
                }
                granted = now
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    return granted
}

/**
 * The prominent disclosure Google Play asks for before "Allow all the time": what is collected, why, and that it
 * runs with the app closed. Continue asks Android (foreground location first if needed, then background, which on
 * Android 11+ is the "Allow all the time" choice in Settings). Declining keeps everything else working.
 */
@Composable
fun BackgroundLocationDisclosure(vm: AppViewModel, from: String, onDone: (granted: Boolean) -> Unit) {
    TrackScreen("background_disclosure", from)
    val sp = vm.container.speech()
    val context = LocalContext.current
    val presence = vm.container.presence
    var refused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        Diag.log("permission", "background_disclosure", mapOf("event" to "shown", "from" to from))
    }
    fun finish() {
        val ok = presence.hasBackgroundPermission
        Diag.log("permission", "background_result", mapOf("granted" to ok, "from" to from, "sdk" to Build.VERSION.SDK_INT))
        presence.refresh("permission")
        if (ok) onDone(true) else refused = true
    }
    // "Welcome to Sinaia" and "Started your ski day" are notifications: asked for here, with what they're for.
    val askNotifications = rememberNotificationsAsk("background_disclosure") { finish() }
    val askBackground = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (presence.hasBackgroundPermission) askNotifications() else finish()
    }
    val askForeground = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        val fine = r[Manifest.permission.ACCESS_FINE_LOCATION] == true || r[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        Diag.log("permission", "location_result", mapOf("granted" to fine, "from" to "background_disclosure"))
        if (fine && Build.VERSION.SDK_INT >= 29) askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) else finish()
    }
    // Back in the app from Settings: done if it was granted there.
    val granted = rememberBackgroundGranted(vm)
    LaunchedEffect(granted) { if (granted && refused) onDone(true) }

    Dialog(onDismissRequest = {
        Diag.log("permission", "background_disclosure", mapOf("event" to "dismissed", "from" to from))
        onDone(false)
    }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color.White) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(12.dp))
                Box(Modifier.size(96.dp).background(Brand.glow, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.LocationOn, null, Modifier.size(52.dp), tint = Color.White)
                }
                Text(sp.t("Background location", "Locația în fundal"), style = MaterialTheme.typography.labelLarge,
                    color = Brand.Blue, fontWeight = FontWeight.Black)
                Text(sp.t("Start your ski day automatically", "Pornește ziua de schi automat"), style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold, color = Brand.Navy, textAlign = TextAlign.Center)
                // Google Play's prominent-disclosure wording: what, why, and "even when the app is closed or not in use".
                Text(sp.t(
                    "Pistio collects location data to detect when you arrive at a ski area and to auto-start your ski day, even when the app is closed or not in use.",
                    "Pistio colectează date despre locație ca să detecteze când ajungi într-o zonă de schi și să pornească automat ziua de schi, chiar și când aplicația este închisă sau nu este folosită."),
                    style = MaterialTheme.typography.bodyLarge, color = Brand.Navy, textAlign = TextAlign.Center)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Point(Icons.Filled.DownhillSkiing, sp.t("\"Welcome to Sinaia\" when you arrive, and your day starts on your first lift.",
                        "„Bun venit la Sinaia” când ajungi, iar ziua pornește la primul teleschi."))
                    Point(Icons.Filled.BatteryChargingFull, sp.t("Battery first: no GPS away from ski areas, a rough check a few times a day.",
                        "Bateria contează: fără GPS departe de pârtii, o verificare aproximativă de câteva ori pe zi."))
                    Point(Icons.Filled.Undo, sp.t("Not skiing? Undo from the notification. Turn it off any time in More > Notifications.",
                        "Nu schiezi? Anulează din notificare. Oprești oricând din Mai mult > Notificări."))
                }
                if (refused) {
                    Text(sp.t("To turn it on, choose \"Allow all the time\" for Location in Pistio's settings.",
                        "Ca s-o pornești, alege „Permite tot timpul” la Locație în setările Pistio."),
                        color = Brand.Signal, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                    Button(onClick = {
                        Diag.log("permission", "background_settings_opened", mapOf("from" to from))
                        openAppSettings(context)
                    }, Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Brand.Blue)) {
                        Icon(Icons.Filled.Settings, null); Spacer(Modifier.width(8.dp)); Text(sp.t("Open settings", "Deschide setările"), fontWeight = FontWeight.Bold)
                    }
                } else {
                    Button(onClick = {
                        Diag.log("permission", "background_disclosure", mapOf("event" to "accepted", "from" to from))
                        val fg = vm.tracker.hasPermission
                        when {
                            !fg -> askForeground.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                            Build.VERSION.SDK_INT >= 29 -> askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                            else -> finish()
                        }
                    }, Modifier.fillMaxWidth().height(52.dp), colors = ButtonDefaults.buttonColors(containerColor = Brand.Blue)) {
                        Text(sp.t("Continue", "Continuă"), fontWeight = FontWeight.Bold)
                    }
                }
                TextButton(onClick = {
                    Diag.log("permission", "background_disclosure", mapOf("event" to "declined", "from" to from))
                    onDone(false)
                }) { Text(sp.t("No thanks", "Nu, mulțumesc")) }
            }
        }
    }
}

@Composable
private fun Point(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Brand.Blue, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF3D4656))
    }
}

fun openAppSettings(context: Context) {
    runCatching {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/**
 * Once, at a calm moment (signed in, location already allowed, not skiing): the disclosure, so automatic start can
 * work. Never again after an answer; More > Notifications offers it any time after that.
 */
@Composable
fun BackgroundLocationOnce(vm: AppViewModel) {
    if (Build.VERSION.SDK_INT < 29) return
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("presence", Context.MODE_PRIVATE) }
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val granted = rememberBackgroundGranted(vm)
    var asked by remember { mutableStateOf(prefs.getBoolean("disclosureAsked", false)) }
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(asked, granted, rec.isRecording, rec.lastPoint != null, settings.autoStartDay) {
        // A few seconds after a fix: the map is up and the foreground prompt is long gone.
        if (asked || granted || rec.isRecording || !settings.autoStartDay || !vm.tracker.hasPermission || rec.lastPoint == null) return@LaunchedEffect
        kotlinx.coroutines.delay(4_000)
        if (!vm.tracker.state.value.isRecording) { show = true; asked = true; prefs.edit().putBoolean("disclosureAsked", true).apply() }
    }
    if (show) BackgroundLocationDisclosure(vm, "first_run") { show = false }
}

/** More > Notifications: "Start my ski day automatically", and the way to "Allow all the time" when it's missing. */
@Composable
fun AutoStartSetting(vm: AppViewModel, sp: Speech) {
    val s by vm.settings.state.collectAsStateWithLifecycle()
    val granted = rememberBackgroundGranted(vm)
    var disclose by remember { mutableStateOf(false) }
    SectionTitle(sp.t("Ski day", "Ziua de schi"))
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(sp.t("Start my ski day automatically", "Pornește ziua de schi automat"), fontWeight = FontWeight.SemiBold)
            Text(sp.t("On your first lift, with Undo. Pauses and stops by itself.", "La primul teleschi, cu Anulează. Se oprește singură pe pauză și la final."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.Switch(s.autoStartDay, { on ->
            Diag.log("ui", "tap", mapOf("control" to "setting_auto_start", "value" to on))
            vm.settings.update { it.copy(autoStartDay = on) }
            if (on && !granted) disclose = true
            vm.container.presence.refresh("setting")
        }, Modifier.testTag("toggle:auto_start"))
    }
    if (s.autoStartDay && !granted) {
        TextButton(onClick = { Diag.log("ui", "tap", mapOf("control" to "allow_all_the_time")); disclose = true }) {
            Text(sp.t("Needs location \"Allow all the time\"", "Are nevoie de locație „Permite tot timpul”"))
        }
    }
    if (disclose) BackgroundLocationDisclosure(vm, "settings") { disclose = false }
}
