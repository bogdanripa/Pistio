@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.pistio.android.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.DownhillSkiing
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Wc
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.R
import app.pistio.android.Tab
import app.pistio.core.BoundingBox
import app.pistio.core.Time
import app.pistio.core.community.ContributionKind
import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.PointOfInterest
import app.pistio.core.map.Provenance
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.WayDetails
import app.pistio.core.routing.Need

/** Four tabs: the map is home; friends, the logbook and everything else are one tap away. */
@Composable
fun PistioRoot(vm: AppViewModel) {
    val tab by vm.tab.collectAsStateWithLifecycle()
    val account by vm.account.account.collectAsStateWithLifecycle()
    if (account == null) { SignInScreen(vm); return }
    val sp = vm.container.speech()
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            NavigationBar {
                listOf(
                    Triple(Tab.SKI, sp.t("Ski", "Schi"), Icons.Filled.DownhillSkiing),
                    Triple(Tab.FRIENDS, sp.t("Friends", "Prieteni"), Icons.Filled.Groups),
                    Triple(Tab.LOGBOOK, sp.t("Logbook", "Jurnal"), Icons.Filled.Book),
                    Triple(Tab.MORE, sp.t("More", "Mai mult"), Icons.Filled.Menu),
                ).forEach { (t, label, icon) ->
                    NavigationBarItem(selected = tab == t, onClick = { vm.tab.value = t },
                        icon = { Icon(icon, null) }, label = { Text(label) })
                }
            }
        },
    ) { padding ->
        InviteWelcomeDialog(vm)
        Box(Modifier.padding(bottom = padding.calculateBottomPadding())) {
            when (tab) {
                Tab.SKI -> SkiScreen(vm)
                Tab.FRIENDS -> FriendsScreen(vm)
                Tab.LOGBOOK -> LogbookScreen(vm)
                Tab.MORE -> MoreScreen(vm)
            }
        }
    }
}

/**
 * Home: the piste map edge to edge, a search bar on top, and one big Start button at the bottom.
 * While recording, the Start button becomes the day's live stats. Tap any slope, lift or hut for details.
 */
@Composable
fun SkiScreen(vm: AppViewModel) {
    val mapState by vm.mapState.collectAsStateWithLifecycle()
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val route by vm.activeRoute.collectAsStateWithLifecycle()
    val friends by vm.friends.friends.collectAsStateWithLifecycle()
    val contributions by vm.contributions.all.collectAsStateWithLifecycle()
    val group by vm.regroup.summary.collectAsStateWithLifecycle()
    val sp = vm.container.speech()
    var showSearch by remember { mutableStateOf(false) }
    var showRoute by remember { mutableStateOf(false) }
    var focus by remember { mutableStateOf<BoundingBox?>(null) }
    val selectedPoiState by vm.selectedPoi.collectAsStateWithLifecycle()
    val selectedWayState by vm.selectedWay.collectAsStateWithLifecycle()
    val selectedPoi = selectedPoiState
    val selectedWay = selectedWayState
    val map = mapState?.first

    // Open on where I am (if I'm in this ski area), otherwise the whole area.
    LaunchedEffect(map?.id) {
        val me = rec.lastPoint?.coordinate
        focus = if (map != null && me != null && map.boundingBox?.contains(me) == true) BoundingBox.around(me, 1_500.0) else map?.boundingBox
    }
    LaunchedEffect(selectedWayState?.id) { selectedWayState?.let { focus = BoundingBox.enclosing(it.geometry) } }

    val items = buildList {
        // The tapped slope or lift glows so it's obvious which one the sheet is about.
        selectedWay?.let { add(MapItem.Line(it.geometry, Brand.Teal.copy(alpha = 0.55f), 26f)) }
        route?.let { add(MapItem.Line(it.route.geometry, Brand.Teal.copy(alpha = 0.9f), 14f)) }
        val g = group
        if (g != null) {
            g.members.forEach { m -> m.route?.let { add(MapItem.Line(it.geometry, Brand.Navy.copy(alpha = 0.35f), 6f)) } }
            g.members.forEach { m -> add(MapItem.Dot(m.position, if (m.concern) Color(0xFFC62828) else Brand.Teal, m.name)) }
        } else {
            friends.forEach { f -> add(MapItem.Dot(f.position, if (f.isStale()) Color.Gray else f.activity.color, f.name)) }
        }
        rec.lastPoint?.let { add(MapItem.Dot(it.coordinate, Brand.Blue, "You", 5.0)) }
        if (contributions.isNotEmpty()) {
            vm.contributions.activeReports(map?.id).forEach { add(MapItem.Pin(it.coordinate, it.kind.label)) }
        }
    }

    Box(Modifier.fillMaxSize()) {
        SkiMap(map, items, focus, Modifier.fillMaxSize(), onPoiTap = { vm.selectedPoi.value = it; vm.selectedWay.value = null },
            onWayTap = { vm.selectedWay.value = it; vm.selectedPoi.value = null })

        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SearchPill(
                title = map?.name ?: sp.t("Choose a ski area", "Alege o zonă de schi"),
                hint = if (map != null) sp.t("Slopes, lifts, huts", "Pârtii, instalații, cabane") else null,
                onClick = { if (map != null) showSearch = true },
                onLocate = {
                    focus = rec.lastPoint?.let { BoundingBox.around(it.coordinate, 400.0) } ?: map?.boundingBox
                },
            )
            if (map != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MapChip(sp.t("Toilets", "Toalete"), Icons.Filled.Wc) { vm.findNearby(Need.TOILETS) }
                MapChip(sp.t("Food", "Mâncare"), Icons.Filled.Restaurant) { vm.findNearby(Need.FOOD) }
                if (group == null && route == null && friends.isNotEmpty() && rec.lastPoint != null) {
                    MapChip(sp.t("Wait for group", "Așteaptă grupul"), Icons.Filled.Groups) { vm.waitForGroup() }
                }
            }
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.Bottom) {
                if (map != null) {
                    Text(OsmImporter.ATTRIBUTION + " · relief © OpenTopoMap", style = MaterialTheme.typography.labelSmall,
                        fontSize = 9.sp, color = Color(0xFF444444), maxLines = 2,
                        modifier = Modifier.weight(1f).background(Color.White.copy(alpha = 0.7f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp))
                } else Spacer(Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                VoiceButton(vm, Modifier)
            }
            Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                route?.let { RouteBanner(vm, it, onOpen = { showRoute = true }, onClose = { vm.follow(null, "") }) }
                group?.let { g ->
                    GroupCard(g, sp, onStop = { vm.regroup.stop() }, onMeetElsewhere = g.alternative?.let { alt ->
                        {
                            vm.regroup.stop()
                            alt.routes["me"]?.let { vm.follow(it, alt.meetingName) }
                        }
                    })
                }
                if (map == null) WelcomeCard(vm, sp)
            }
            if (rec.isRecording) RecordingPanel(vm, sp) else StartPanel(vm, sp, map?.name)
        }
    }

    if (showSearch && map != null) {
        ModalBottomSheet(onDismissRequest = { showSearch = false }) {
            SlopeSearch(vm, onShow = { way ->
                showSearch = false
                vm.selectedWay.value = way
                focus = BoundingBox.enclosing(way.geometry)
            })
        }
    }
    selectedWay?.let { way ->
        if (map != null) ModalBottomSheet(onDismissRequest = { vm.selectedWay.value = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)) {
            WaySheet(vm, sp, way, map,
                onPick = { other -> vm.selectedWay.value = other; focus = BoundingBox.enclosing(other.geometry) },
                onPoi = { vm.selectedWay.value = null; vm.selectedPoi.value = it },
                onDone = { vm.selectedWay.value = null })
        }
    }
    selectedPoi?.let { poi ->
        val current = map?.pointsOfInterest?.firstOrNull { it.id == poi.id } ?: poi
        ModalBottomSheet(onDismissRequest = { vm.selectedPoi.value = null }) {
            PoiSheet(current, sp.isRomanian,
                onGo = { vm.navigateTo(current); vm.selectedPoi.value = null },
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
private fun SearchPill(title: String, hint: String?, onClick: () -> Unit, onLocate: () -> Unit) {
    Surface(Modifier.fillMaxWidth().clickable(onClick = onClick), shape = RoundedCornerShape(28.dp), shadowElevation = 6.dp,
        color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Search, null, tint = Brand.Navy)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = Brand.Navy, maxLines = 1, overflow = TextOverflow.Ellipsis)
                hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            IconButton(onClick = onLocate) { Icon(Icons.Filled.MyLocation, "Show where I am", tint = Brand.Blue) }
        }
    }
}

@Composable
private fun MapChip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    AssistChip(onClick = onClick, label = { Text(label) }, leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) },
        colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = AssistChipDefaults.assistChipElevation(elevation = 3.dp), border = null)
}

/** The one big button. Asks for location (and notifications) the first time. */
@Composable
private fun StartPanel(vm: AppViewModel, sp: Speech, resortName: String?) {
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    var denied by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted[Manifest.permission.ACCESS_FINE_LOCATION] == true) vm.tracker.startRecording() else denied = true
    }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), shadowElevation = 12.dp) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(sp.t("Ready to ski?", "Gata de schi?"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Brand.Navy)
                Text(resortName?.let { sp.t("Record your day at $it: runs, lifts, speed, and where your friends are.",
                    "Înregistrează ziua la $it: coborâri, instalații, viteză și unde sunt prietenii.") }
                    ?: sp.t("Records your runs, lifts and speed.", "Înregistrează coborârile, instalațiile și viteza."),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (settings.skiDayReminders) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Icon(Icons.Filled.Notifications, null, Modifier.size(14.dp), tint = Color(0xFF00897B))
                    Spacer(Modifier.width(4.dp))
                    Text(sp.t("We'll remind you if you forget", "Îți amintim dacă uiți"), style = MaterialTheme.typography.labelMedium, color = Color(0xFF00897B))
                }
                if (denied) Text(sp.t("Location is off. Allow it in system settings to record.", "Locația e oprită. Permite-o din setări ca să înregistrezi."),
                    color = Color(0xFFD32F2F), style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.width(16.dp))
            Button(
                onClick = {
                    if (vm.tracker.hasPermission) vm.tracker.startRecording()
                    else ask.launch(buildList {
                        add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION)
                        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                    }.toTypedArray())
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = Brand.Blue),
                contentPadding = PaddingValues(0.dp),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 6.dp),
                modifier = Modifier.size(96.dp),
            ) {
                Text(sp.t("START", "START"), fontWeight = FontWeight.Black, fontSize = 20.sp, letterSpacing = 1.sp)
            }
        }
    }
}

/** Live day: what I'm doing, how long, the numbers, and a deliberate Finish. */
@Composable
private fun RecordingPanel(vm: AppViewModel, sp: Speech) {
    val s by vm.tracker.state.collectAsStateWithLifecycle()
    val mapState by vm.mapState.collectAsStateWithLifecycle()
    var now by remember { mutableDoubleStateOf(Time.now()) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { while (true) { now = Time.now(); kotlinx.coroutines.delay(1000) } }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), shadowElevation = 12.dp) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(Color(0xFFE53935), CircleShape))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(s.activity.label, color = s.activity.color, style = MaterialTheme.typography.titleSmall)
                    val here = s.lastPoint?.let { p -> mapState?.first?.nearestWay(p.coordinate) }
                    Text(here?.let { sp.shortName(it) } ?: sp.t("Recording", "Se înregistrează"), style = MaterialTheme.typography.bodySmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(s.startedAt?.let { Format.clock(now - it) } ?: "0:00", style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold, color = Brand.Navy)
            }
            Row {
                StatTile(sp.t("Downhill", "Coborâre"), Format.distance(s.liveStats.downhillDistance), Modifier.weight(1f))
                StatTile(sp.t("Runs", "Coborâri"), "${s.liveStats.runs}", Modifier.weight(1f))
                StatTile(sp.t("Top", "Maxim"), Format.speed(s.liveStats.topSpeed), Modifier.weight(1f))
                StatTile(sp.t("Vertical", "Diferență"), Format.distance(s.liveStats.verticalDescent), Modifier.weight(1f))
            }
            OutlinedButton(onClick = { confirm = true }, Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFD32F2F))) {
                Text(sp.t("Finish ski day", "Încheie ziua de schi"))
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(sp.t("Finish your ski day?", "Închei ziua de schi?")) },
        text = { Text(sp.t("It's saved to your logbook.", "Se salvează în jurnal.")) },
        confirmButton = { TextButton(onClick = { confirm = false; vm.tracker.stopRecording() }) { Text(sp.t("Finish", "Închei")) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(sp.t("Keep recording", "Continui")) } },
    )
}

/** First open: pick where you ski. */
@Composable
private fun WelcomeCard(vm: AppViewModel, sp: Speech) {
    val loading by vm.resorts.loading.collectAsStateWithLifecycle()
    val error by vm.resorts.error.collectAsStateWithLifecycle()
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (loading) {
                CircularProgressIndicator()
                Text(sp.t("Downloading slopes and lifts…", "Se descarcă pârtiile și instalațiile…"))
                return@Column
            }
            Image(painterResource(R.drawable.pistio_logo), contentDescription = "Pistio", Modifier.height(40.dp))
            Text(sp.t("Where are you skiing?", "Unde schiezi?"), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ResortInfo.presets.forEach { r -> FilledTonalButton(onClick = { vm.selectResort(r) }) { Text(r.name) } }
                OutlinedButton(onClick = { rec.lastPoint?.let { vm.selectResort(ResortInfo.around(it.coordinate)) } }, enabled = rec.lastPoint != null) {
                    Icon(Icons.Filled.MyLocation, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(sp.t("Around me", "Lângă mine"))
                }
            }
            if (rec.lastPoint == null) Text(sp.t("\"Around me\" works once your location is known.", "„Lângă mine” merge după ce îți știm locația."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            error?.let { Text(it, color = Color(0xFFD32F2F), style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/** A tapped slope or lift: what it is, where it leads, huts on it, and what you can do. */
@Composable
private fun WaySheet(vm: AppViewModel, sp: Speech, way: MapWay, map: app.pistio.core.map.ResortMap,
                     onPick: (MapWay) -> Unit, onPoi: (PointOfInterest) -> Unit, onDone: () -> Unit) {
    val d = remember(way.id, map) { WayDetails.of(way, map, sp) }
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val aliases by vm.social.aliases.collectAsStateWithLifecycle()
    var naming by remember { mutableStateOf(false) }
    var correcting by remember { mutableStateOf(false) }
    var thanks by remember(way.id) { mutableStateOf<String?>(null) }
    val names = remember(aliases, way.id) { sp.aliases?.forWay(way.id).orEmpty() }

    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState()).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).background(way.color, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                if (way.ref != null && !way.isLift) Text(way.ref!!, color = Color.White, fontWeight = FontWeight.Black, fontSize = 18.sp)
                else Icon(way.icon, null, tint = Color.White)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(d.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(d.facts, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (names.isNotEmpty()) Text(sp.t("You call it ", "Îi spuneți ") + names.joinToString(", ") { "“${it.phrase}”" },
                    style = MaterialTheme.typography.bodySmall, color = Brand.Blue)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.navigateTo(way); onDone() }, enabled = rec.lastPoint != null) {
                Text(if (way.isLift) sp.t("Take me to it", "Du-mă la ea") else sp.t("Take me there", "Du-mă acolo"))
            }
            OutlinedButton(onClick = { naming = true }) { Text(sp.t("Nickname", "Poreclă")) }
        }

        listOf(d.leadsToLabel to d.leadsTo, d.reachedFromLabel to d.reachedFrom).filter { it.second.isNotEmpty() }.forEach { (label, ways) ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    // Several unnamed blue slopes read as one chip ("Unnamed blue slope ×3").
                    ways.groupBy { sp.shortName(it) }.forEach { (name, same) ->
                        val w = same.first()
                        AssistChip(onClick = { onPick(w) }, label = { Text(if (same.size > 1) "$name ×${same.size}" else name, maxLines = 1) },
                            leadingIcon = { Box(Modifier.size(12.dp).background(w.color, CircleShape)) })
                    }
                }
            }
        }
        if (d.huts.isNotEmpty()) {
            Text(sp.t("Huts and bars on the way", "Cabane și baruri pe drum"), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            d.huts.take(5).forEach { p ->
                ListItem(headlineContent = { Text(p.name ?: p.displayName) },
                    supportingContent = { Text(listOfNotNull(
                        if (p.servesFood) sp.t("food", "mâncare") else if (p.servesDrinks) sp.t("drinks", "băuturi") else null,
                        when {
                            p.toiletsAtSlopeLevel -> sp.t("WC at slope level", "WC la nivelul pârtiei")
                            p.hasToilets -> "WC"
                            else -> null
                        }).joinToString(" · ")) },
                    trailingContent = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null) },
                    modifier = Modifier.clickable { onPoi(p) })
            }
        }

        HorizontalDivider()
        Text(sp.t("Report", "Raportează"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ContributionKind.quickReports.forEach { k ->
                OutlinedButton(onClick = {
                    vm.submit(k, way, if (k == ContributionKind.LONG_QUEUE) "15 min" else "")
                    thanks = sp.t("Thanks! Others nearby will be asked to confirm.", "Mulțumim! Alții din zonă vor fi rugați să confirme.")
                }) { Text(k.label) }
            }
        }
        thanks?.let { Text(it, color = Brand.Blue, style = MaterialTheme.typography.bodySmall) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(sp.t("Source: ", "Sursa: ") + when (way.provenance) {
                Provenance.OPEN_STREET_MAP -> "OpenStreetMap"; Provenance.OFFICIAL -> sp.t("resort", "stațiunea")
                Provenance.COMMUNITY -> sp.t("Pistio community", "comunitatea Pistio"); Provenance.INFERRED -> sp.t("inferred, not verified", "dedus, neverificat")
            }, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = { correcting = true }) {
                Icon(Icons.Filled.Edit, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(sp.t("Something wrong?", "Ceva greșit?"))
            }
        }
        Spacer(Modifier.height(8.dp))
    }
    if (naming) NicknameDialog(vm, sp, way) { naming = false }
    if (correcting) AlertDialog(
        onDismissRequest = { correcting = false },
        title = { Text(sp.t("Correct ${sp.shortName(way)}", "Corectează ${sp.shortName(way)}")) },
        text = { CorrectionForm(way) { kind, value -> vm.submit(kind, way, value); correcting = false
            thanks = sp.t("Thanks! It changes the map once others confirm.", "Mulțumim! Harta se schimbă după ce confirmă și alții.") } },
        confirmButton = {}, dismissButton = { TextButton(onClick = { correcting = false }) { Text(sp.t("Cancel", "Anulează")) } },
    )
}

/** Everything that isn't skiing: reminders, improving the map, settings. */
@Composable
fun MoreScreen(vm: AppViewModel) {
    var contributing by remember { mutableStateOf(false) }
    val sp = vm.container.speech()
    if (contributing) { ContributeScreen(vm, onBack = { contributing = false }); return }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(sp.t("More", "Mai mult")) })
        SettingsSheet(vm) {
            ReminderSettings(vm, sp)
            ListItem(headlineContent = { Text(sp.t("Improve the map", "Îmbunătățește harta")) },
                supportingContent = { Text(sp.t("Report closures and queues, name slopes, fix mistakes", "Închideri, cozi, nume de pârtii, greșeli")) },
                leadingContent = { Icon(Icons.Filled.Map, null) },
                trailingContent = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null) },
                modifier = Modifier.clickable { contributing = true })
            HorizontalDivider()
        }
    }
}

/** "Remind me to start recording": explains why it needs location all the time, then asks. */
@Composable
private fun ReminderSettings(vm: AppViewModel, sp: Speech) {
    val s by vm.settings.state.collectAsStateWithLifecycle()
    val presence = vm.container.presence
    var granted by remember { mutableStateOf(presence.hasBackgroundPermission) }
    var explain by remember { mutableStateOf(false) }
    val askBackground = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = presence.hasBackgroundPermission
        presence.refresh()
    }
    SectionTitle(sp.t("Ski day reminders", "Mementouri pentru ziua de schi"))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(sp.t("Remind me to start and finish recording", "Amintește-mi să pornesc și să opresc înregistrarea"), Modifier.weight(1f))
        Switch(s.skiDayReminders, { on ->
            vm.settings.update { it.copy(skiDayReminders = on) }
            if (on && !granted) explain = true
            presence.refresh()
        })
    }
    Text(sp.t(
        "At home Pistio checks where you are a few times a day. Near a ski area it looks every 15 minutes, " +
            "and while you ski it records continuously. Your location stays on this phone.",
        "Acasă, Pistio verifică unde ești de câteva ori pe zi. Lângă o zonă de schi verifică la 15 minute, " +
            "iar cât schiezi înregistrează continuu. Locația rămâne pe telefon."),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (s.skiDayReminders && !granted) {
        TextButton(onClick = { explain = true }) { Text(sp.t("Needs location \"Allow all the time\"", "Are nevoie de locație „Permite tot timpul”")) }
    }
    if (explain) AlertDialog(
        onDismissRequest = { explain = false },
        title = { Text(sp.t("Allow location all the time?", "Permiți locația tot timpul?")) },
        text = { Text(sp.t(
            "To notice that you're at a ski area when the app is closed, Android needs \"Allow all the time\". " +
                "Pistio uses it only to remind you to start or finish your ski day.",
            "Ca să observe că ești la schi cu aplicația închisă, Android cere „Permite tot timpul”. " +
                "Pistio o folosește doar ca să-ți amintească să pornești sau să închei ziua de schi.")) },
        confirmButton = { TextButton(onClick = {
            explain = false
            if (Build.VERSION.SDK_INT >= 29) askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }) { Text(sp.t("Continue", "Continuă")) } },
        dismissButton = { TextButton(onClick = { explain = false }) { Text(sp.t("Not now", "Nu acum")) } },
    )
}
