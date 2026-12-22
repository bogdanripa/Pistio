@file:OptIn(ExperimentalMaterial3Api::class)

package app.pistio.android.ui

import app.pistio.android.data.tr
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material.icons.filled.Bolt

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.res.painterResource
import app.pistio.android.R
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Straight
import androidx.compose.material.icons.filled.TurnSlightLeft
import androidx.compose.material.icons.filled.TurnSlightRight
import androidx.compose.material3.FloatingActionButton
import androidx.compose.runtime.rememberCoroutineScope
import app.pistio.core.guidance.Turn
import kotlinx.coroutines.launch
import app.pistio.android.ActiveRoute
import app.pistio.android.AppViewModel
import app.pistio.android.Tab
import app.pistio.android.data.Ability
import app.pistio.core.BoundingBox
import app.pistio.core.account.AccountDeletion
import app.pistio.core.account.SignOut
import app.pistio.core.map.MapWay
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.Provenance
import app.pistio.core.map.ResortInfo
import app.pistio.core.routing.RouteProgress

@Composable
internal fun RouteBanner(vm: AppViewModel, route: ActiveRoute, onOpen: () -> Unit, onClose: () -> Unit) {
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    // The clock keeps moving, so "arrive 14:32" slides later while you stand still.
    val tick by androidx.compose.runtime.produceState(app.pistio.core.Time.now()) {
        while (true) { kotlinx.coroutines.delay(30_000); value = app.pistio.core.Time.now() }
    }
    val sp = vm.container.speech()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (route.awaitingStart) Icons.Filled.Map else route.next?.liftKind?.imageVector ?: route.next?.turn.icon, null, tint = Brand.Blue, modifier = Modifier.size(36.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                val next = route.next
                when {
                    route.awaitingStart -> {
                        Text(route.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        androidx.compose.runtime.key(tick) {
                            Text(vm.navigator.arrivalLine(route.route.duration), style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold, color = Brand.Blue)
                        }
                        Text(app.pistio.core.routing.RouteAdvice.detailLine(route.route, sp), style = MaterialTheme.typography.bodySmall)
                    }
                    route.previewArea != null -> {
                        Text(route.title, style = MaterialTheme.typography.titleMedium)
                        Text(sp.t("Directions start once you're at ${route.previewArea}.", "Indicațiile pornesc când ajungi la ${route.previewArea}."), style = MaterialTheme.typography.bodyMedium)
                    }
                    route.state == RouteProgress.State.ARRIVED -> Text(sp.t("Arrived", "Ai ajuns") + ": ${route.title}", style = MaterialTheme.typography.titleMedium)
                    route.state == RouteProgress.State.OFF_ROUTE -> Text(sp.t("Off route. No way back found", "Ai ieșit de pe traseu. Nu găsesc drum înapoi"), style = MaterialTheme.typography.titleMedium)
                    route.rerouting -> Text(sp.t("Rerouting…", "Recalculez…"), style = MaterialTheme.typography.titleMedium, color = Brand.Blue)
                    next != null -> {
                        route.distanceToNext?.let { Text(Format.distance(it), style = MaterialTheme.typography.labelLarge, color = Brand.Blue) }
                        Text(next.short.substringBefore(" · "), style = MaterialTheme.typography.titleMedium)
                        Text(next.short.substringAfter(" · ", ""), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    else -> Text(route.title, style = MaterialTheme.typography.titleMedium)
                }
                if (route.awaitingStart) {
                    androidx.compose.material3.Button(onClick = { vm.startRoute() }, Modifier.padding(top = 6.dp),
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Brand.Blue)) {
                        Icon(Icons.Filled.Navigation, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(sp.t("Go", "Pornim"))
                    }
                } else androidx.compose.runtime.key(tick) {
                    Text("${route.title} · ${vm.navigator.arrivalLine(route.remainingSeconds)}",
                        style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = { vm.settings.update { it.copy(voiceGuidance = !it.voiceGuidance) } }) {
                Icon(if (settings.voiceGuidance) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                    if (settings.voiceGuidance) sp.t("Mute voice guidance", "Oprește vocea") else sp.t("Turn voice guidance on", "Pornește vocea"))
            }
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, sp.t("End route", "Oprește traseul")) }
        }
    }
    val reports by vm.contributions.all.collectAsStateWithLifecycle()
    app.pistio.core.community.LiveReportStyle.routeWarning(route.shown, reports, vm.map?.id, tick, sp)?.let { warning ->
        Text(warning, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp)).padding(12.dp),
            color = MaterialTheme.colorScheme.onSurface)
    }
    RideShareRow(vm, route)
    // A clearly faster way showed up (busy lift, another turn taken): one tap to take it, never switched by itself.
    route.fasterLine?.let { line ->
        Row(Modifier.fillMaxWidth().background(Brand.hero, RoundedCornerShape(18.dp)).padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Bolt, null, tint = Brand.Teal, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(10.dp))
            Text(line, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            androidx.compose.material3.Button(onClick = { vm.navigator.takeFaster() },
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Brand.Night)) {
                Text(sp.t("Take it", "Da"), fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = { vm.navigator.dismissFaster() }) { Icon(Icons.Filled.Close, sp.t("Not now", "Nu acum"), tint = Color.White) }
        }
    }
    }
}

/** Arrow for the next maneuver. */
private val Turn?.icon get() = when (this) {
    Turn.LEFT -> Icons.Filled.TurnLeft
    Turn.RIGHT -> Icons.Filled.TurnRight
    Turn.KEEP_LEFT -> Icons.Filled.TurnSlightLeft
    Turn.KEEP_RIGHT -> Icons.Filled.TurnSlightRight
    Turn.STRAIGHT -> Icons.Filled.Straight
    null -> Icons.Filled.Navigation
}

/** "Let's go to slope 32": tap, speak, done. Shows what was heard. */
@Composable
internal fun VoiceButton(vm: AppViewModel, modifier: Modifier) {
    val listening by vm.voiceInput.listening.collectAsStateWithLifecycle()
    val heard by vm.voiceInput.heard.collectAsStateWithLifecycle()
    val spoken by vm.navigator.spoken.collectAsStateWithLifecycle()
    val reply by vm.navigator.reply.collectAsStateWithLifecycle()
    var asked by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.navigator.listen()
    }
    Column(modifier, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val bubble = when {
            listening -> heard ?: tr("Listening… try \"let's go to slope 32\"", "Te ascult… zi „du-mă la pârtia 32”")
            reply != null -> reply
            asked -> spoken?.announcement?.text
            else -> null
        }
        bubble?.let {
            Card { Text(it, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium) }
        }
        FloatingActionButton(
            onClick = {
                asked = true
                when {
                    listening -> vm.voiceInput.cancel()
                    vm.voiceInput.hasPermission -> vm.navigator.listen()
                    else -> permission.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            containerColor = if (listening) Brand.Teal else Brand.Blue,
            contentColor = Color.White,
        ) { Icon(Icons.Filled.Mic, if (listening) tr("Stop listening", "Oprește ascultarea") else tr("Voice command", "Vorbește cu Pistio")) }
    }
    LaunchedEffect(spoken?.id) {
        if (asked && !listening) { kotlinx.coroutines.delay(6000); asked = false }
    }
}

internal enum class SearchFilter(private val en: String, private val ro: String) {
    ALL("All", "Toate"), SLOPES("Slopes", "Pârtii"), LIFTS("Lifts", "Instalații");

    val label: String get() = tr(en, ro)
}

/** Search slopes and lifts by name, number or colour; picking one opens its details. */
@Composable
internal fun SlopeSearch(vm: AppViewModel, onShow: (MapWay) -> Unit) {
    TrackScreen("slope_search")
    val mapState by vm.mapState.collectAsStateWithLifecycle()
    val map = mapState?.first ?: return
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(SearchFilter.ALL) }
    Column(Modifier.padding(horizontal = 16.dp)) {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text(tr("Name, number or colour", "Nume, număr sau culoare")) }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SearchFilter.entries.forEach { f -> FilterChip(filter == f, { filter = f }, { Text(f.label) }) }
        }
        val results = map.search(query).filter {
            when (filter) { SearchFilter.ALL -> true; SearchFilter.SLOPES -> !it.isLift; SearchFilter.LIFTS -> it.isLift }
        }
        LazyColumn(Modifier.fillMaxWidth()) {
            items(results, key = { it.id }) { way -> WayRow(way, Modifier.fillMaxWidth().clickable { onShow(way) }); HorizontalDivider() }
            item {
                Text(tr("${(map.namedCoverage * 100).toInt()}% of slopes and lifts have a name or number. Know a missing one? Tap it to add it.",
                    "${(map.namedCoverage * 100).toInt()}% din pârtii și instalații au nume sau număr. Știi vreunul care lipsește? Atinge pârtia și adaugă-l.") +
                    "\n${map.attribution}",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 12.dp).navigationBarsPadding())
            }
        }
    }
}

@Composable
internal fun SettingsSheet(vm: AppViewModel, header: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {}) {
    val s by vm.settings.state.collectAsStateWithLifecycle()
    val downloaded by vm.resorts.downloaded.collectAsStateWithLifecycle()
    val info by vm.resorts.info.collectAsStateWithLifecycle()
    Column(Modifier.padding(horizontal = 16.dp).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
        header()
        SectionTitle("You")
        MyPhotoRow(vm)
        OutlinedTextField(s.displayName, { v -> vm.settings.update { it.copy(displayName = v) } }, Modifier.fillMaxWidth(), label = { Text("Display name") })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            Ability.entries.forEach { a -> FilterChip(s.ability == a, { vm.settings.update { it.withLevel(a) } }, { Text(a.label) }) }
        }
        SectionTitle("Slopes on my routes")
        RoutePrefsRows(vm)
        Text("\"Avoid\" keeps a colour off your routes unless there's no other way (then Pistio warns you). \"Rather not\" takes it only when it saves a lot of time.",
            style = MaterialTheme.typography.bodySmall)
        SectionTitle("Your pace")
        val pace by vm.container.pace.collectAsStateWithLifecycle()
        val lines = pace.summary(vm.container.speech())
        if (lines.isEmpty()) Text("Pistio learns how fast you ski each colour, walk, and wait at lifts from the days you record, so times fit you. Record a day to start.",
            style = MaterialTheme.typography.bodySmall)
        else {
            lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp)) }
            Text("Learned from your recorded days; recent days count most.", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { vm.container.resetPace() }) { Text("Reset my pace") }
        }
        SectionTitle("Ski area")
        // The ski area follows where you are; nothing to pick.
        Text(info?.name ?: "Not at a ski area", Modifier.padding(vertical = 6.dp))
        info?.let { current -> TextButton(onClick = { vm.selectResort(current, refresh = true) }) { Text("Refresh map data") } }
        Text("Lifts close at ${s.liftsCloseHour}:00")
        Slider(s.liftsCloseHour.toFloat(), { v -> vm.settings.update { it.copy(liftsCloseHour = v.toInt()) } }, valueRange = 12f..22f, steps = 9)
        Text("Pistio opens the ski area you're in by itself. Areas you've been to work offline. ${OsmImporter.ATTRIBUTION}", style = MaterialTheme.typography.bodySmall)
        SectionTitle("Voice")
        Text("Language · Limba")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("system" to "Phone default", "en" to "English", "ro" to "Română").forEach { (tag, label) ->
                FilterChip(s.language == tag, { vm.settings.update { it.copy(language = tag) } }, { Text(label) })
            }
        }
        ToggleRow("Spoken turn-by-turn guidance", s.voiceGuidance) { v -> vm.settings.update { it.copy(voiceGuidance = v) } }
        Text("Quiet until a junction or lift is close. Ask with the mic button or your watch: " +
            "\"let's go to slope 32\", \"what's next\", \"how long\", \"stop navigation\". " +
            "With the screen off, a headset button press repeats the next step.", style = MaterialTheme.typography.bodySmall)
        val fsp = vm.container.speech()
        SectionTitle(fsp.t("Friends", "Prieteni"))
        ManageFriendsRow(vm, fsp)
        ToggleRow(app.pistio.core.social.FriendDayStart.settingTitle(fsp.lang), s.notifyFriendDays) { v ->
            vm.settings.update { it.copy(notifyFriendDays = v) }
            vm.container.scope.launch { vm.container.syncFriendDaysSetting() }
        }
        SectionTitle("Privacy")
        ToggleRow("Share my live location with friends", s.shareLiveLocation) { v ->
            app.pistio.android.Diag.log("sharing", "toggled", mapOf("on" to v))
            vm.settings.update { it.copy(shareLiveLocation = v) }
        }
        ToggleRow("Share my lift waits", s.contributeTraces) { v -> vm.settings.update { it.copy(contributeTraces = v) } }
        Text("While you ski, friends at the same ski area as you see where you are. Lift waits help everyone avoid the queues and never show your name.", style = MaterialTheme.typography.bodySmall)
        SectionTitle("Account")
        val account by vm.account.account.collectAsStateWithLifecycle()
        account?.let { a -> Text(listOfNotNull(a.name, a.email).joinToString(" · "), style = MaterialTheme.typography.bodyMedium) }
        if (account != null && !vm.account.isGuest && !vm.account.isReview) {
            androidx.compose.runtime.key(vm.userId) { FounderCard(vm) }
        }
        val deleting by vm.account.deleting.collectAsStateWithLifecycle()
        SignOutButton(vm, enabled = !deleting)
        DeleteAccountButton(vm)
        Spacer(Modifier.padding(12.dp))
    }
}

@Composable
fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onChange, Modifier.testTag("toggle:$label"))
    }
}

/** Out of this phone (works without signal), or of all of them (a lost phone; needs the server's yes). */
@Composable
private fun SignOutButton(vm: AppViewModel, enabled: Boolean) {
    val sp = vm.container.speech()
    var ask by remember { mutableStateOf(false) }
    val busy by vm.account.signingOut.collectAsStateWithLifecycle()
    val problem by vm.account.signOutProblem.collectAsStateWithLifecycle()
    TextButton(onClick = { ask = true }, enabled = enabled && !busy) {
        if (busy) {
            androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text("Sign out")
    }
    // In the app's scope: signing out closes Settings, and the server must still hear about it.
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text(SignOut.title(sp)) },
        text = { Text(SignOut.message(sp)) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { ask = false; vm.container.scope.launch { vm.account.signOut() } }) { Text(SignOut.here(sp)) }
                // Store reviewers share one account.
                if (!vm.account.isReview && !vm.account.isGuest) {
                    TextButton(onClick = { ask = false; vm.container.scope.launch { vm.account.signOutEverywhere() } }) {
                        Text(SignOut.everywhere(sp), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = { ask = false }) { Text(sp.t("Cancel", "Anulează")) }
            }
        },
    )
    problem?.let { status ->
        AlertDialog(
            onDismissRequest = { vm.account.dismissSignOutProblem() },
            title = { Text(SignOut.failedTitle(sp)) },
            text = { Text(SignOut.failedMessage(status, sp)) },
            confirmButton = { TextButton(onClick = { vm.account.dismissSignOutProblem() }) { Text("OK") } },
        )
    }
}

/** App Store / Play requirement: delete the account from inside the app. */
@Composable
fun DeleteAccountButton(vm: AppViewModel) {
    val sp = vm.container.speech()
    val context = androidx.compose.ui.platform.LocalContext.current
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    var confirm by remember { mutableStateOf(false) }
    val deleting by vm.account.deleting.collectAsStateWithLifecycle()
    val problem by vm.account.deletionProblem.collectAsStateWithLifecycle()
    // In the app's scope: leaving Settings must not stop it between the server's yes and the wipe.
    fun delete() {
        vm.container.scope.launch {
            val name = vm.settings.current.displayName.takeIf { it != "Me" } ?: vm.account.account.value?.firstName
            vm.account.deleteAccount(context, name)
        }
    }
    TextButton(onClick = { confirm = true }, enabled = !deleting) {
        if (deleting) {
            androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(AccountDeletion.deleting(sp))
        } else {
            Text(sp.t("Delete account", "Șterge contul"), color = MaterialTheme.colorScheme.error)
        }
    }
    problem?.let { p ->
        AlertDialog(
            onDismissRequest = { vm.account.dismissDeletionProblem() },
            title = { Text(AccountDeletion.title(sp)) },
            text = { Text(AccountDeletion.message(p, sp)) },
            confirmButton = {
                if (AccountDeletion.canRetry(p)) TextButton(onClick = { delete() }) { Text(AccountDeletion.retry(sp)) }
                else TextButton(onClick = { vm.account.dismissDeletionProblem() }) { Text("OK") }
            },
            dismissButton = {
                if (AccountDeletion.canRetry(p)) TextButton(onClick = { vm.account.dismissDeletionProblem() }) { Text(sp.t("Cancel", "Anulează")) }
            },
        )
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(sp.t("Delete your account?", "Ștergi contul?")) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(sp.t(
                "This signs you out and deletes everything Pistio keeps on this phone: your logbook and ski days, " +
                    "friends, crew, unsent reports and settings. It can't be undone. Pistio will close.",
                "Te deconectează și șterge tot ce păstrează Pistio pe telefon: jurnalul și zilele de schi, prietenii, " +
                    "grupul, rapoartele netrimise și setările. Nu poate fi anulat. Pistio se va închide."))
            Text(sp.t("Data you shared with others is handled as described in the privacy policy. To have it removed, " +
                    "email support@pistioapp.com from your Google address.",
                "Datele partajate cu alții sunt tratate conform politicii de confidențialitate. Ca să fie șterse, " +
                    "scrie la support@pistioapp.com de pe adresa ta Google."),
                style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { uri.openUri(app.pistio.android.data.PRIVACY_URL) }) {
                Text(sp.t("Privacy policy", "Politica de confidențialitate"))
            }
        } },
        confirmButton = { TextButton(onClick = { confirm = false; delete() }) {
            Text(sp.t("Delete", "Șterge"), color = MaterialTheme.colorScheme.error)
        } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(sp.t("Cancel", "Anulează")) } },
    )
}

/** My picture (from Google sign-in by default), with "Change photo" and "Use my Google photo". */
@Composable
private fun MyPhotoRow(vm: AppViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val s by vm.settings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var picture by remember { mutableStateOf<String?>(null) }
    var custom by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        runCatching { vm.container.server.me() }.getOrNull()?.let { (p, c) -> picture = p; custom = c }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true; failed = false
        scope.launch {
            val jpeg = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { squareJpeg(context, uri) }
            val p = jpeg?.let { runCatching { vm.container.server.uploadPhoto(it) }.getOrNull() }
            if (p != null) { app.pistio.android.data.Photos.forget(picture); picture = p; custom = true } else failed = true
            busy = false
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 10.dp)) {
        Box(contentAlignment = Alignment.Center) {
            PersonAvatar(s.displayName, picture, 56)
            if (busy) androidx.compose.material3.CircularProgressIndicator(Modifier.size(28.dp))
        }
        Column(Modifier.padding(start = 14.dp)) {
            TextButton(onClick = { pick.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                Text(if (picture == null) tr("Add a photo", "Adaugă o poză") else tr("Change photo", "Schimbă poza"))
            }
            if (custom) TextButton(onClick = {
                busy = true
                scope.launch {
                    picture = runCatching { vm.container.server.deletePhoto() }.getOrNull()
                    custom = false; busy = false
                }
            }) { Text(tr("Use my Google photo", "Folosește poza de la Google")) }
            if (failed) Text(tr("Couldn't upload. Check your connection.", "N-a mers încărcarea. Verifică netul."), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Centre-cropped square, 512 px, JPEG: small enough to upload from the slopes. */
private fun squareJpeg(context: android.content.Context, uri: android.net.Uri): ByteArray? = runCatching {
    val src = context.contentResolver.openInputStream(uri)!!.use { android.graphics.BitmapFactory.decodeStream(it) }
    val side = minOf(src.width, src.height)
    val square = android.graphics.Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
    val scaled = android.graphics.Bitmap.createScaledBitmap(square, 512, 512, true)
    java.io.ByteArrayOutputStream().also { scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
}.getOrNull()

@Composable
private fun FounderCard(vm: AppViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val server = vm.container.server
    var item by remember { mutableStateOf<app.pistio.android.data.PistioServer.Badge?>(null) }
    var attempt by remember { mutableStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var shareError by remember { mutableStateOf(false) }
    val sp = vm.container.speech()
    LaunchedEffect(attempt) {
        val start = android.os.SystemClock.elapsedRealtime()
        failed = false
        try {
            item = server.founderBadge()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        app.pistio.android.Diag.log("badges", "loaded", mapOf("ok" to !failed, "attempt" to attempt,
            "earned" to (item?.badge != null), "ms" to (android.os.SystemClock.elapsedRealtime() - start)))
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(sp.t("MY BADGES", "INSIGNELE MELE"), style = MaterialTheme.typography.labelMedium)
            if (failed) TextButton(onClick = { attempt++ }) { Text(sp.t("Retry loading badges", "Reîncearcă încărcarea")) }
            else if (item == null) Text(sp.t("Loading…", "Se încarcă…"))
            item?.let { b ->
                val earned = b.badge != null
                val title = b.title + (b.badge?.let { " #$it" } ?: "")
                Text("⛷  $title", style = MaterialTheme.typography.titleLarge)
                if (earned) Text(sp.t("Free for life", "Gratuit pe viață") + " · " + b.earnedOn)
                else {
                    Text(sp.t("Recorded ski days", "Zile de schi înregistrate") + "  ${b.days} / ${b.requiredDays}")
                    Text(sp.t("New skiers invited", "Schiori noi invitați") + "  ${b.activated} / ${b.requiredFriends}")
                    Text(sp.t("Each must record one ski day. Only synced recordings count. No imports.",
                        "Fiecare trebuie să schieze o zi. Contează doar înregistrările sincronizate, fără importuri."))
                    Text(sp.t("A day counts with at least 3 runs and 300 m of descent.",
                        "O zi contează de la 3 coborâri și 300 m diferență de nivel."))
                    Text(sp.t("${b.remaining} places left · Free for life", "${b.remaining} locuri rămase · Gratuit pe viață"))
                }
                if (shareError) Text(sp.t("Couldn't create the link. Try again.", "Link indisponibil. Încearcă din nou."))
                if (earned || b.remaining > 0) TextButton(enabled = !sharing, onClick = {
                    sharing = true
                    shareError = false
                    scope.launch {
                        try {
                            val r = vm.social.createInvite(vm.userId, vm.settings.current.displayName, null, vm.map?.id)
                            server.prepareBadgeShare(r.invite)
                            val text = (if (earned) "Pistio · $title · ${b.earnedOn}\n" else "") +
                                sp.t("Ski with me on Pistio! Open this link again after installing.",
                                    "Hai la schi cu Pistio! Redeschide linkul după instalare.") + "\n" + r.link
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(android.content.Intent.EXTRA_TEXT, text)
                            context.startActivity(android.content.Intent.createChooser(send, title))
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { shareError = true }
                        finally { sharing = false }
                        app.pistio.android.Diag.log("badges", "share_sheet", mapOf("ok" to !shareError, "earned" to earned))
                    }
                }) { Text(if (earned) sp.t("Share badge & invite", "Trimite insigna și invitația") else sp.t("Invite friends", "Invită prieteni")) }
            }
        }
    }
}
