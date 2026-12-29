@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.pistio.android.ui

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.platform.LocalDensity
import app.pistio.android.Usage
import app.pistio.android.data.texts
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableIntStateOf
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.core.Time
import app.pistio.core.i18n.Speech

/**
 * The one big button, on a night-sky card. Arriving at a ski area it greets you by name ("Welcome to Madonna di
 * Campiglio"). Asks for location (and notifications) the first time.
 */
@Composable
internal fun StartPanel(
    vm: AppViewModel, sp: Speech, resortName: String?,
    skiing: List<app.pistio.android.data.Friend> = emptyList(), pictureOf: (String) -> String? = { null },
    onSkiingTap: (List<app.pistio.android.data.Friend>) -> Unit = {},
) {
    // Seen: logged once per change in how many (no names).
    var loggedSkiing by remember { mutableIntStateOf(0) }
    LaunchedEffect(skiing.size) {
        if (skiing.isNotEmpty() && skiing.size != loggedSkiing) app.pistio.android.Diag.log("friends_skiing", "impression", mapOf("n" to skiing.size))
        loggedSkiing = skiing.size
    }
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    val welcomeRaw by vm.container.autoResort.welcome.collectAsStateWithLifecycle()
    val welcome = welcomeRaw
    var denied by remember { mutableStateOf(false) }
    val begin = {
        Usage.tap("start", mapOf("area" to vm.mapState.value?.first?.id))
        vm.container.autoResort.dismissWelcome(); vm.tracker.startRecording()
        // Developer demo (adb shell setprop debug.pistio.demoday 1): a made-up morning on the open map.
        val here = vm.tracker.state.value.lastPoint?.coordinate
        val resort = vm.mapState.value?.first
        if (here != null && resort != null && app.pistio.android.data.DemoSwitch.on()) {
            val demo = app.pistio.core.activity.DemoDay.track(resort, here, app.pistio.core.Time.now())
            vm.tracker.loadDemo(if (app.pistio.android.data.DemoSwitch.midLift()) app.pistio.core.activity.DemoDay.midLift(demo, app.pistio.core.Time.now()) else demo)
        }
    }
    // Battery Saver would stop the GPS with the screen: said before the day starts (Bogdan, 29 Dec 2026), not only by a notification.
    var saverAsks by remember { mutableStateOf(false) }
    val start = { if (vm.tracker.saver.stopsTheDay) { app.pistio.android.Diag.log("recording", "battery_saver_asked"); saverAsks = true } else begin() }
    if (saverAsks) BatterySaverQuestion(vm, sp, onClose = { saverAsks = false }) { saverAsks = false; begin() }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted[Manifest.permission.ACCESS_FINE_LOCATION] == true) start() else denied = true
    }
    // At the largest text sizes the words need the card's whole width: START goes under them.
    val stacked = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f
    // Big text on a short phone: the slogan makes way, so the map keeps its microphone and credits.
    val tight = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f &&
        androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 700
    val words: @Composable (Modifier) -> Unit = { mod ->
            Column(mod, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val name = welcome ?: resortName
                Text((if (welcome != null) sp.texts.welcomeToTitle else if (name != null) sp.texts.todayAt
                    else sp.texts.readyToRide).uppercase(),
                    style = MaterialTheme.typography.labelMedium, color = Brand.Teal, letterSpacing = 1.5.sp)
                FitText((name ?: sp.texts.letsGo).uppercase(), style = MaterialTheme.typography.headlineMedium,
                    color = Color.White, maxLines = 2, minScale = 0.6f)
                if (skiing.isEmpty()) {
                    if (!tight) Text(sp.texts.runsLiftsSpeedAndWhere,
                        style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.72f))
                } else FriendsSkiingRow(skiing, sp, pictureOf) { onSkiingTap(skiing) }
                if (settings.autoStartDay && vm.container.presence.hasBackgroundPermission) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Icon(Icons.Filled.Notifications, null, Modifier.size(14.dp), tint = Brand.Teal)
                    Spacer(Modifier.width(4.dp))
                    Text(sp.texts.startsByItselfOnYour, style = MaterialTheme.typography.labelMedium, color = Brand.Teal)
                }
                if (denied) Text(sp.texts.locationIsOffAllowIt,
                    color = Brand.Signal, style = MaterialTheme.typography.bodySmall)
            }
    }
    // A glowing ring around a gradient disc: the one thing to press.
    val button: @Composable () -> Unit = {
            Box(Modifier.size(112.dp).background(Brand.Teal.copy(alpha = 0.16f), CircleShape).padding(8.dp)) {
                Box(Modifier.fillMaxSize().background(Brand.glow, CircleShape).clickable {
                    Usage.tap("start_day", mapOf("location" to vm.tracker.hasPermission))
                    if (vm.tracker.hasPermission) start()
                    else ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                }, contentAlignment = Alignment.Center) {
                    // One line inside the disc at every text size.
                    FitText("START", fontFamily = PistioType.Display, fontSize = 26.sp, letterSpacing = 1.5.sp, color = Color.White,
                        maxLines = 1, minScale = 0.4f, modifier = Modifier.padding(horizontal = 12.dp))
                }
            }
    }
    NightPanel {
        if (stacked) Column(Modifier.testTag("start_panel").fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            words(Modifier.fillMaxWidth())
            button()
        } else Row(Modifier.testTag("start_panel"), verticalAlignment = Alignment.CenterVertically) {
            words(Modifier.weight(1f))
            Spacer(Modifier.width(14.dp))
            button()
        }
    }
}

/** Before START, while Battery Saver would stop the recording: the way to turn it off, big; starting anyway, small. Turned off meanwhile: the day starts. */
@Composable
private fun BatterySaverQuestion(vm: AppViewModel, sp: Speech, onClose: () -> Unit, onStart: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val go by androidx.compose.runtime.rememberUpdatedState(onStart)
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        if (!vm.tracker.saver.stopsTheDay) go()
        onPauseOrDispose { }
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        modifier = Modifier.testTag("battery_saver_question"),
        title = { Text(sp.texts.batterySaverTitle) },
        text = { Text(sp.texts.batterySaverText) },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                androidx.compose.material3.Button({
                    Usage.tap("battery_saver_settings")
                    val intent = android.content.Intent(android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS)
                    if (runCatching { context.startActivity(intent) }.isFailure)
                        runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS)) }
                }, Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("battery_saver_settings"),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy)) {
                    Text(sp.texts.batterySaverTurnOff, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
                androidx.compose.material3.TextButton({ Usage.tap("battery_saver_start_anyway"); vm.tracker.saver.knows(); onStart() },
                    Modifier.heightIn(min = 48.dp).testTag("battery_saver_start_anyway")) { Text(sp.texts.startAnyway) }
            }
        },
    )
}

/** "Sergiu and Daniel are already skiing. Let's go!" with their pictures; tap shows them on the map. */
@Composable
private fun FriendsSkiingRow(skiing: List<app.pistio.android.data.Friend>, sp: Speech, pictureOf: (String) -> String?, onTap: () -> Unit) {
    val line = app.pistio.core.social.FriendsSkiing.line(skiing.map { it.name }, sp)
    Row(Modifier.padding(vertical = 4.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = { Usage.tap("friends_skiing"); onTap() }).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy((-10).dp)) {
            skiing.take(3).forEach { f -> PersonAvatar(f.name, pictureOf(f.id), size = 30, ring = Brand.Navy, ringWidth = 2) }
        }
        Spacer(Modifier.width(10.dp))
        Text(line, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = Color.White)
    }
}
