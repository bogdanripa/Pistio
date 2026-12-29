package app.pistio.android.ui

import androidx.compose.foundation.layout.PaddingValues
import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.Diag
import app.pistio.android.Tab
import app.pistio.android.Usage
import app.pistio.core.i18n.Speech
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.location.Priority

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
fun BackgroundLocationDisclosure(vm: AppViewModel, from: String, onAccept: () -> Unit = {}, onNo: () -> Unit = {}, onDone: (granted: Boolean) -> Unit) {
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
    // "Open settings" asks Android again: its page has the choice itself. The app's own settings are three taps away from
    // it, so they're only for when Android no longer asks (it answers at once, with nothing shown).
    var askedAgainAt by remember { mutableStateOf(0L) }
    val askBackground = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        val unasked = askedAgainAt > 0 && android.os.SystemClock.elapsedRealtime() - askedAgainAt < 700
        askedAgainAt = 0
        if (unasked && !presence.hasBackgroundPermission) {
            Diag.log("permission", "background_settings_opened", mapOf("from" to from))
            openAppSettings(context)
        } else if (presence.hasBackgroundPermission) askNotifications() else finish()
    }
    val askForeground = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        val fine = r[Manifest.permission.ACCESS_FINE_LOCATION] == true || r[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        Diag.log("permission", "location_result", mapOf("granted" to fine, "from" to "background_disclosure"))
        if (fine && Build.VERSION.SDK_INT >= 29) askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) else finish()
    }
    // Back in the app from Settings: done if it was granted there.
    val granted = rememberBackgroundGranted(vm)
    LaunchedEffect(granted) { if (granted && refused) onDone(true) }

    FullScreenDialog(onDismissRequest = {
        Diag.log("permission", "background_disclosure", mapOf("event" to "dismissed", "from" to from))
        onDone(false)
    }) {
        Surface(Modifier.fillMaxSize(), color = Look.paper) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp).padding(bottom = DialogFoot),
                verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(12.dp))
                Box(Modifier.size(96.dp).background(Brand.glow, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.LocationOn, null, Modifier.size(52.dp), tint = Color.White)
                }
                Text(sp.texts.backgroundLocation, style = MaterialTheme.typography.labelLarge,
                    color = Look.link, fontWeight = FontWeight.Black)
                Text(sp.texts.startYourSkiDayAutomatically, style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold, color = Look.ink, textAlign = TextAlign.Center)
                // Google Play's prominent-disclosure wording: what, why, and "even when the app is closed or not in use".
                Text(sp.texts.pistioCollectsLocationDataTo,
                    style = MaterialTheme.typography.bodyLarge, color = Look.ink, textAlign = TextAlign.Center)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Point(Icons.Filled.DownhillSkiing, sp.texts.welcomeToSinaiaWhenYou)
                    Point(Icons.Filled.BatteryChargingFull, sp.texts.batteryFirstNoGpsAway)
                    Point(Icons.Filled.Undo, sp.texts.notSkiingUndoFromThe)
                }
                if (refused) {
                    Text(sp.texts.toTurnItOnChoose,
                        color = Brand.Signal, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                    Button(onClick = {
                        Usage.tap("background_location_settings", mapOf("from" to from))
                        // Without foreground location Android wouldn't ask for this one.
                        if (Build.VERSION.SDK_INT >= 29 && vm.tracker.hasPermission) {
                            askedAgainAt = android.os.SystemClock.elapsedRealtime()
                            askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                        } else {
                            Diag.log("permission", "background_settings_opened", mapOf("from" to from))
                            openAppSettings(context)
                        }
                    }, Modifier.fillMaxWidth(), colors = Look.blueButton()) {
                        Icon(Icons.Filled.Settings, null); Spacer(Modifier.width(8.dp)); Text(sp.texts.openSettings, fontWeight = FontWeight.Bold)
                    }
                } else {
                    // Android 11+ opens a page of its own, where nothing says which choice this needs.
                    if (Build.VERSION.SDK_INT >= 30) Text(sp.texts.nextChooseAllowAllTheTime, style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold, color = Look.ink, textAlign = TextAlign.Center)
                    Button(onClick = {
                        Usage.tap("background_location_continue", mapOf("from" to from))
                        Diag.log("permission", "background_disclosure", mapOf("event" to "accepted", "from" to from))
                        onAccept()
                        val fg = vm.tracker.hasPermission
                        when {
                            !fg -> askForeground.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                            Build.VERSION.SDK_INT >= 29 -> askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                            else -> finish()
                        }
                    }, Modifier.fillMaxWidth().height(52.dp), colors = Look.blueButton()) {
                        Text(sp.texts.continueLabel, fontWeight = FontWeight.Bold)
                    }
                }
                TextButton(onClick = {
                    Usage.tap("background_location_no_thanks", mapOf("from" to from))
                    Diag.log("permission", "background_disclosure", mapOf("event" to "declined", "from" to from))
                    onNo()
                    onDone(false)
                }) { Text(sp.texts.noThanks) }
            }
        }
    }
}

@Composable
private fun Point(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Look.link, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Look.pair(Color(0xFF3D4656), Look.OnNavy))
    }
}

fun openAppSettings(context: Context) {
    runCatching {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/**
 * Once, at a calm moment (signed in, location already allowed, not skiing, the Ski tab in front): the disclosure, so
 * automatic start can work. Someone who presses START right after allowing location gets it when that day is over.
 * Never again after "No thanks"; More > Notifications offers it any time after that. "Continue" that didn't end in
 * "Allow all the time" is asked once more, another day: they wanted it, and Android's page is easy to get wrong. Only an
 * answer counts: shown to a phone already back in the pocket, it would otherwise never be seen.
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
    var accepted by remember { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    val tab by vm.tab.collectAsStateWithLifecycle()
    val explore by vm.showExplore.collectAsStateWithLifecycle()
    val page by vm.resortPage.collectAsStateWithLifecycle()
    val afterDay by vm.container.friendNudge.afterDay.collectAsStateWithLifecycle()
    // Not over the day just finished (the Logbook opens it), a resort's page or another question.
    val calm = tab == Tab.SKI && !explore && page == null && !afterDay
    // Said yes the first time, and it still isn't on: when (epoch ms), else 0. Gone with the second question.
    var yesAt by remember { mutableStateOf(prefs.getLong("disclosureYesAt", 0L)) }
    val answered = { asked = true; prefs.edit().putBoolean("disclosureAsked", true).apply() }
    val saidYes = {
        yesAt = if (asked) 0L else System.currentTimeMillis()
        prefs.edit().putLong("disclosureYesAt", yesAt).apply()
        answered()
    }
    val saidNo = { yesAt = 0L; prefs.edit().remove("disclosureYesAt").apply(); answered() }
    fun waiting() = !asked || yesAt > 0 && System.currentTimeMillis() - yesAt > 12 * 3600_000L
    LaunchedEffect(asked, granted, rec.isRecording, rec.lastPoint != null, settings.autoStartDay, calm) {
        // A few seconds after a fix: the map is up and the foreground prompt is long gone.
        if (!waiting() || granted || rec.isRecording || !settings.autoStartDay || !calm || !vm.tracker.hasPermission || rec.lastPoint == null) return@LaunchedEffect
        // Four seconds on screen: leaving the app starts them again.
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            kotlinx.coroutines.delay(4_000)
            if (!vm.tracker.state.value.isRecording && waiting()) show = true
        }
    }
    if (show) BackgroundLocationDisclosure(vm, "first_run", onAccept = { accepted = true; saidYes() }, onNo = { accepted = false }) { ok ->
        // Never said yes, or "No thanks" after it: that's a no.
        if (ok || !accepted) saidNo()
        accepted = false
        show = false
    }
}

/** Google Location Accuracy is off: why that matters, and Android's own question to turn it on. Gone once it's on. */
@Composable
private fun AccuracyOff(vm: AppViewModel, sp: Speech) {
    val context = LocalContext.current
    val presence = vm.container.presence
    var off by remember { mutableStateOf(presence.accuracyOff()) }
    val look = {
        val now = presence.accuracyOff()
        if (now != off) {
            Diag.log("permission", "accuracy_changed", mapOf("on" to !now))
            if (!now) presence.refresh("accuracy")
        }
        off = now
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { look() }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) { // turned on in Android's settings meanwhile
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) look() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    if (!off) return
    LaunchedEffect(Unit) { Diag.log("permission", "accuracy_off") }
    Text(sp.texts.cantTellWhenYouArrive, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    TextButton(onClick = {
        Usage.tap("accuracy_on")
        val settings = { runCatching { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) } }
        val request = LocationSettingsRequest.Builder()
            .addLocationRequest(LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 10_000).build()).setAlwaysShow(true).build()
        LocationServices.getSettingsClient(context).checkLocationSettings(request)
            .addOnSuccessListener { look(); if (off) settings() }
            .addOnFailureListener { e ->
                val question = (e as? ResolvableApiException)?.let { IntentSenderRequest.Builder(it.resolution).build() }
                if (question == null || runCatching { ask.launch(question) }.isFailure) settings()
            }
    }, Modifier.heightIn(min = 48.dp).testTag("accuracy_on"), contentPadding = PaddingValues(0.dp)) {
        Text(sp.texts.turnOn)
    }
}

/** More > Notifications: "Start my ski day automatically", and the way to "Allow all the time" when it's missing. */
@Composable
fun AutoStartSetting(vm: AppViewModel, sp: Speech) {
    val s by vm.settings.state.collectAsStateWithLifecycle()
    val granted = rememberBackgroundGranted(vm)
    var disclose by remember { mutableStateOf(false) }
    SectionTitle(sp.texts.skiDay)
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(sp.texts.startMySkiDayAutomatically, fontWeight = FontWeight.SemiBold)
            Text(sp.texts.onYourFirstLiftWith,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.Switch(s.autoStartDay, { on ->
            Usage.tap("setting_auto_start", mapOf("value" to on))
            vm.settings.update { it.copy(autoStartDay = on) }
            if (on && !granted) disclose = true
            vm.container.presence.refresh("setting")
        }, Modifier.testTag("toggle:auto_start"))
    }
    if (s.autoStartDay && !granted) {
        TextButton(onClick = { Usage.tap("allow_all_the_time"); disclose = true }, contentPadding = PaddingValues(0.dp)) {
            Text(sp.texts.needsLocationAllowAllThe)
        }
    }
    if (s.autoStartDay && granted) AccuracyOff(vm, sp)
    if (disclose) BackgroundLocationDisclosure(vm, "settings") { disclose = false }
}
