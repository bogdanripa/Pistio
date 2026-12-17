@file:OptIn(ExperimentalMaterial3Api::class)

package app.pistio.android.ui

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
import app.pistio.core.map.MapWay
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.Provenance
import app.pistio.core.map.ResortInfo
import app.pistio.core.routing.RouteProgress

@Composable
fun PistioRoot(vm: AppViewModel) {
    val tab by vm.tab.collectAsStateWithLifecycle()
    val account by vm.account.account.collectAsStateWithLifecycle()
    if (account == null) { SignInScreen(vm); return }
    Scaffold(
        bottomBar = {
            NavigationBar {
                listOf(
                    Triple(Tab.TODAY, "Today", Icons.Filled.Map),
                    Triple(Tab.MEET_UP, "Meet Up", Icons.Filled.Groups),
                    Triple(Tab.FRIENDS, vm.container.speech().t("Friends", "Prieteni"), Icons.Filled.PersonAdd),
                    Triple(Tab.LOGBOOK, "Logbook", Icons.Filled.Book),
                    Triple(Tab.CONTRIBUTE, "Contribute", Icons.Filled.PanTool),
                ).forEach { (t, label, icon) ->
                    NavigationBarItem(selected = tab == t, onClick = { vm.tab.value = t },
                        icon = { Icon(icon, null) }, label = { Text(label) })
                }
            }
        },
    ) { padding ->
        InviteWelcomeDialog(vm)
        Box(Modifier.padding(padding)) {
            when (tab) {
                Tab.TODAY -> TodayScreen(vm)
                Tab.MEET_UP -> MeetUpScreen(vm)
                Tab.FRIENDS -> FriendsScreen(vm)
                Tab.LOGBOOK -> LogbookScreen(vm)
                Tab.CONTRIBUTE -> ContributeScreen(vm)
            }
        }
    }
}

@Composable
fun TodayScreen(vm: AppViewModel) {
    val mapState by vm.mapState.collectAsStateWithLifecycle()
    val recording by vm.tracker.state.collectAsStateWithLifecycle()
    val route by vm.activeRoute.collectAsStateWithLifecycle()
    val friends by vm.friends.friends.collectAsStateWithLifecycle()
    val contributions by vm.contributions.all.collectAsStateWithLifecycle()
    val group by vm.regroup.summary.collectAsStateWithLifecycle()
    var showSearch by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showRoute by remember { mutableStateOf(false) }
    var focus by remember { mutableStateOf<BoundingBox?>(null) }
    var selectedPoi by remember { mutableStateOf<app.pistio.core.map.PointOfInterest?>(null) }
    val map = mapState?.first

    LaunchedEffect(map?.id) { focus = map?.boundingBox }

    val items = buildList {
        route?.let { add(MapItem.Line(it.route.geometry, Brand.Teal.copy(alpha = 0.9f), 14f)) }
        val g = group
        if (g != null) {
            // While waiting: everyone's way here, and where they are now.
            g.members.forEach { m -> m.route?.let { add(MapItem.Line(it.geometry, Brand.Navy.copy(alpha = 0.35f), 6f)) } }
            g.members.forEach { m -> add(MapItem.Dot(m.position, if (m.concern) Color(0xFFC62828) else Brand.Teal, m.name)) }
        } else {
            friends.forEach { f -> add(MapItem.Dot(f.position, if (f.isStale()) Color.Gray else f.activity.color, f.name)) }
        }
        recording.lastPoint?.let { add(MapItem.Dot(it.coordinate, Brand.Blue, "You", 5.0)) }
        // `contributions` is read so the map recomposes when reports change.
        if (contributions.isNotEmpty()) {
            vm.contributions.activeReports(map?.id).forEach { add(MapItem.Pin(it.coordinate, it.kind.label)) }
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(map?.name ?: "Pistio") },
            navigationIcon = { IconButton(onClick = { showSettings = true }) { Icon(Icons.Filled.Settings, "Settings") } },
            actions = { IconButton(onClick = { showSearch = true }, enabled = map != null) { Icon(Icons.Filled.Search, "Search") } },
        )
        Box(Modifier.weight(1f)) {
            SkiMap(map, items, focus, Modifier.fillMaxSize(), onPoiTap = { selectedPoi = it })
            if (map != null) {
                Text(OsmImporter.ATTRIBUTION + " · relief © OpenTopoMap", style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp))
                val ro = vm.container.speech().lang == app.pistio.core.i18n.Lang.RO
                Row(Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.AssistChip(onClick = { vm.findNearby(app.pistio.core.routing.Need.TOILETS) },
                        label = { Text(if (ro) "Toaletă" else "Nearest WC") })
                    androidx.compose.material3.AssistChip(onClick = { vm.findNearby(app.pistio.core.routing.Need.FOOD) },
                        label = { Text(if (ro) "Mâncare" else "Food") })
                }
            }
            Column(Modifier.align(Alignment.BottomCenter).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                VoiceButton(vm, Modifier.align(Alignment.End))
                route?.let { RouteBanner(vm, it, onOpen = { showRoute = true }, onClose = { vm.follow(null, "") }) }
                group?.let { g ->
                    GroupCard(g, vm.container.speech(), onStop = { vm.regroup.stop() }, onMeetElsewhere = g.alternative?.let { alt ->
                        {
                            vm.regroup.stop()
                            alt.routes["me"]?.let { vm.follow(it, alt.meetingName) }
                        }
                    })
                }
                if (group == null && route == null && friends.isNotEmpty() && map != null && recording.lastPoint != null) {
                    WaitForGroupButton({ vm.waitForGroup() }, Modifier.align(Alignment.CenterHorizontally))
                }
                RecordingCard(vm)
            }
            if (map == null) ResortPicker(vm, Modifier.align(Alignment.Center))
        }
    }

    if (showSearch && map != null) {
        ModalBottomSheet(onDismissRequest = { showSearch = false }) {
            SlopeSearch(vm, onShow = { way ->
                showSearch = false
                focus = BoundingBox.enclosing(way.geometry)
            })
        }
    }
    if (showSettings) ModalBottomSheet(onDismissRequest = { showSettings = false }) { SettingsSheet(vm) }
    selectedPoi?.let { poi ->
        // Show the latest version (a report changes the map).
        val current = map?.pointsOfInterest?.firstOrNull { it.id == poi.id } ?: poi
        ModalBottomSheet(onDismissRequest = { selectedPoi = null }) {
            PoiSheet(current, vm.container.speech().lang == app.pistio.core.i18n.Lang.RO,
                onGo = { vm.navigateTo(current); selectedPoi = null },
                onReport = { level -> vm.reportToilets(current, level) })
        }
    }
    if (showRoute) route?.let { r ->
        ModalBottomSheet(onDismissRequest = { showRoute = false }) {
            Column(Modifier.padding(16.dp).navigationBarsPadding()) {
                Text(r.title, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.padding(6.dp))
                RouteSteps(r.route)
            }
        }
    }
}

@Composable
private fun RouteBanner(vm: AppViewModel, route: ActiveRoute, onOpen: () -> Unit, onClose: () -> Unit) {
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    Card(Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(route.next?.turn.icon, null, tint = Brand.Blue, modifier = Modifier.size(36.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                val next = route.next
                when {
                    route.state == RouteProgress.State.ARRIVED -> Text("Arrived: ${route.title}", style = MaterialTheme.typography.titleMedium)
                    route.state == RouteProgress.State.OFF_ROUTE -> Text("Off route — no way back found", style = MaterialTheme.typography.titleMedium)
                    next != null -> {
                        route.distanceToNext?.let { Text(Format.distance(it), style = MaterialTheme.typography.labelLarge, color = Brand.Blue) }
                        Text(next.short.substringBefore(" · "), style = MaterialTheme.typography.titleMedium)
                        Text(next.short.substringAfter(" · ", ""), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    else -> Text(route.title, style = MaterialTheme.typography.titleMedium)
                }
                Text("${route.title} · ${Format.duration(route.remainingSeconds)}",
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { vm.settings.update { it.copy(voiceGuidance = !it.voiceGuidance) } }) {
                Icon(if (settings.voiceGuidance) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                    if (settings.voiceGuidance) "Mute voice guidance" else "Turn voice guidance on")
            }
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "End route") }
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
private fun VoiceButton(vm: AppViewModel, modifier: Modifier) {
    val listening by vm.voiceInput.listening.collectAsStateWithLifecycle()
    val heard by vm.voiceInput.heard.collectAsStateWithLifecycle()
    val spoken by vm.navigator.spoken.collectAsStateWithLifecycle()
    var asked by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.navigator.listen()
    }
    Column(modifier, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val bubble = when {
            listening -> heard ?: "Listening… try \"let's go to slope 32\""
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
        ) { Icon(Icons.Filled.Mic, if (listening) "Stop listening" else "Voice command") }
    }
    LaunchedEffect(spoken?.id) {
        if (asked && !listening) { kotlinx.coroutines.delay(6000); asked = false }
    }
}

@Composable
private fun RecordingCard(vm: AppViewModel) {
    val s by vm.tracker.state.collectAsStateWithLifecycle()
    val mapState by vm.mapState.collectAsStateWithLifecycle()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (s.isRecording) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(s.activity.icon, null, tint = s.activity.color)
                    Spacer(Modifier.width(6.dp))
                    Text(s.activity.label, color = s.activity.color, style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.weight(1f))
                    val here = s.lastPoint?.let { p -> mapState?.first?.nearestWay(p.coordinate) }
                    here?.let { Text(it.displayName, style = MaterialTheme.typography.bodySmall) }
                }
                Row {
                    StatTile("Downhill", Format.distance(s.liveStats.downhillDistance), Modifier.weight(1f))
                    StatTile("Runs", "${s.liveStats.runs}", Modifier.weight(1f))
                    StatTile("Top", Format.speed(s.liveStats.topSpeed), Modifier.weight(1f))
                    StatTile("Vertical", Format.distance(s.liveStats.verticalDescent), Modifier.weight(1f))
                }
            }
            Button(
                onClick = { if (s.isRecording) vm.tracker.stopRecording() else vm.tracker.startRecording() },
                enabled = vm.tracker.hasPermission || s.isRecording,
                colors = if (s.isRecording) ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F)) else ButtonDefaults.buttonColors(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(if (s.isRecording) Icons.Filled.Stop else Icons.Filled.FiberManualRecord, null)
                Spacer(Modifier.width(8.dp))
                Text(if (s.isRecording) "Finish ski day" else "Start recording")
            }
            if (!vm.tracker.hasPermission) {
                Text("Location access is off. Allow it in system settings to record.",
                    color = Color(0xFFD32F2F), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ResortPicker(vm: AppViewModel, modifier: Modifier) {
    val loading by vm.resorts.loading.collectAsStateWithLifecycle()
    val error by vm.resorts.error.collectAsStateWithLifecycle()
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    Card(modifier.padding(24.dp)) {
        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (loading) {
                CircularProgressIndicator()
                Text("Downloading slopes and lifts…")
            } else {
                Image(painterResource(R.drawable.pistio_logo), contentDescription = "Pistio", Modifier.height(48.dp))
                Text("The Waze for skiing.", style = MaterialTheme.typography.bodyMedium, color = Brand.Navy)
                Spacer(Modifier.height(4.dp))
                Text("Choose a ski area", style = MaterialTheme.typography.titleMedium)
                ResortInfo.presets.forEach { r -> OutlinedButton(onClick = { vm.selectResort(r) }) { Text(r.name) } }
                OutlinedButton(onClick = { rec.lastPoint?.let { vm.selectResort(ResortInfo.around(it.coordinate)) } },
                    enabled = rec.lastPoint != null) { Text("Ski area around me") }
                error?.let { Text(it, color = Color(0xFFD32F2F), style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

private enum class SearchFilter(val label: String) { ALL("All"), SLOPES("Slopes"), LIFTS("Lifts") }

@Composable
private fun SlopeSearch(vm: AppViewModel, onShow: (MapWay) -> Unit) {
    val mapState by vm.mapState.collectAsStateWithLifecycle()
    val map = mapState?.first ?: return
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(SearchFilter.ALL) }
    var selected by remember { mutableStateOf<MapWay?>(null) }
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    val rec by vm.tracker.state.collectAsStateWithLifecycle()

    selected?.let { way ->
        Column(Modifier.padding(16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            WayRow(way)
            Text("Status: ${way.status.name.lowercase()} · Source: ${when (way.provenance) {
                Provenance.OPEN_STREET_MAP -> "OpenStreetMap"; Provenance.OFFICIAL -> "Resort"
                Provenance.COMMUNITY -> "Pistio community (verified)"; Provenance.INFERRED -> "Inferred — not verified"
            }}", style = MaterialTheme.typography.bodySmall)
            val sp = vm.container.speech()
            val aliases by vm.social.aliases.collectAsStateWithLifecycle()
            var naming by remember { mutableStateOf(false) }
            val names = remember(aliases, way.id) { sp.aliases?.forWay(way.id).orEmpty() }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (names.isEmpty()) sp.t("No nickname yet", "Încă fără poreclă")
                    else sp.t("You call it ", "Îi spuneți ") + names.joinToString(", ") { "“${it.phrase}”" },
                    Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { naming = true }) { Text(sp.t("Add a name", "Adaugă un nume")) }
            }
            if (naming) NicknameDialog(vm, sp, way) { naming = false }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onShow(way) }) { Text("Show on map") }
                Button(onClick = { vm.navigateTo(way); onShow(way) }, enabled = rec.lastPoint != null) { Text("Navigate here") }
            }
            Text("Routes respect your ability (${settings.ability.label}) and avoid closed slopes and lifts. " +
                "Always follow on-mountain signage and closures.", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { selected = null }) { Text("Back to list") }
        }
        return
    }

    Column(Modifier.padding(horizontal = 16.dp)) {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("Name, number or colour") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SearchFilter.entries.forEach { f -> FilterChip(filter == f, { filter = f }, { Text(f.label) }) }
        }
        val results = map.search(query).filter {
            when (filter) { SearchFilter.ALL -> true; SearchFilter.SLOPES -> !it.isLift; SearchFilter.LIFTS -> it.isLift }
        }
        LazyColumn(Modifier.fillMaxWidth()) {
            items(results, key = { it.id }) { way -> WayRow(way, Modifier.fillMaxWidth().clickable { selected = way }); HorizontalDivider() }
            item {
                Text("${(map.namedCoverage * 100).toInt()}% of slopes and lifts have a name or number. Coverage is incomplete — " +
                    "help fill it in from the Contribute tab.\n${map.attribution}",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 12.dp).navigationBarsPadding())
            }
        }
    }
}

@Composable
private fun SettingsSheet(vm: AppViewModel) {
    val s by vm.settings.state.collectAsStateWithLifecycle()
    val downloaded by vm.resorts.downloaded.collectAsStateWithLifecycle()
    val info by vm.resorts.info.collectAsStateWithLifecycle()
    Column(Modifier.padding(horizontal = 16.dp).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
        SectionTitle("You")
        OutlinedTextField(s.displayName, { v -> vm.settings.update { it.copy(displayName = v) } }, Modifier.fillMaxWidth(), label = { Text("Display name") })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            Ability.entries.forEach { a -> FilterChip(s.ability == a, { vm.settings.update { it.copy(ability = a) } }, { Text(a.label) }) }
        }
        SectionTitle("Ski area")
        (downloaded + ResortInfo.presets.filter { p -> downloaded.none { it.id == p.id } }).forEach { r ->
            Row(Modifier.fillMaxWidth().clickable { vm.selectResort(r) }.padding(vertical = 10.dp)) {
                Text(r.name, Modifier.weight(1f))
                if (info?.id == r.id) Text("✓", color = MaterialTheme.colorScheme.primary)
            }
        }
        info?.let { current -> TextButton(onClick = { vm.selectResort(current, refresh = true) }) { Text("Refresh map data") } }
        Text("Lifts close at ${s.liftsCloseHour}:00")
        Slider(s.liftsCloseHour.toFloat(), { v -> vm.settings.update { it.copy(liftsCloseHour = v.toInt()) } }, valueRange = 12f..22f, steps = 9)
        Text("Downloaded areas work offline. ${OsmImporter.ATTRIBUTION}", style = MaterialTheme.typography.bodySmall)
        SectionTitle("Voice")
        Text("Language · Limba")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("system" to "Phone default", "en" to "English", "ro" to "Română").forEach { (tag, label) ->
                FilterChip(s.language == tag, { vm.settings.update { it.copy(language = tag) } }, { Text(label) })
            }
        }
        ToggleRow("Spoken turn-by-turn guidance", s.voiceGuidance) { v -> vm.settings.update { it.copy(voiceGuidance = v) } }
        Text("Quiet until a junction or lift is close. Ask with the mic button, a headset button press or your watch: " +
            "\"let's go to slope 32\", \"what's next\", \"how long\", \"stop navigation\".", style = MaterialTheme.typography.bodySmall)
        SectionTitle("Privacy")
        ToggleRow("Share my live location with friends", s.shareLiveLocation) { v -> vm.settings.update { it.copy(shareLiveLocation = v) } }
        ToggleRow("Help improve the map with my tracks", s.contributeTraces) { v -> vm.settings.update { it.copy(contributeTraces = v) } }
        Text("Live location is shared only with the groups you choose, only while this is on.", style = MaterialTheme.typography.bodySmall)
        SectionTitle("Pilot")
        ToggleRow("Moderator mode", s.moderatorMode) { v -> vm.settings.update { it.copy(moderatorMode = v) } }
        SectionTitle("Account")
        val account by vm.account.account.collectAsStateWithLifecycle()
        val scope = rememberCoroutineScope()
        account?.let { a -> Text(listOfNotNull(a.name, a.email).joinToString(" · "), style = MaterialTheme.typography.bodyMedium) }
        TextButton(onClick = { scope.launch { vm.account.signOut() } }) { Text("Sign out") }
        Spacer(Modifier.padding(12.dp))
    }
}

@Composable
fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onChange)
    }
}
