@file:OptIn(ExperimentalMaterial3Api::class)

package app.pistio.android.ui

import androidx.compose.foundation.layout.PaddingValues
import app.pistio.android.Usage
import app.pistio.android.data.texts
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
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import app.pistio.core.community.MapFixes
import app.pistio.core.community.ClosedAnswer
import androidx.compose.material3.BottomSheetDefaults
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
import app.pistio.core.guidance.ActiveRoute
import app.pistio.android.AppViewModel
import app.pistio.android.Tab
import app.pistio.android.data.Ability
import app.pistio.core.BoundingBox
import app.pistio.core.account.AccountDeletion
import app.pistio.core.i18n.SettingsWords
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
    // Shown on its own, "the top of Red 66" starts with a capital; route.title stays as it's said inside a sentence.
    val heading = route.title.replaceFirstChar { it.uppercase() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Card(Modifier.fillMaxWidth().clickable(onClick = { Usage.tap("route_steps"); onOpen() })) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (route.awaitingStart) Icons.Filled.Map else route.next?.liftKind?.imageVector ?: route.next?.turn.icon, null, tint = Look.link, modifier = Modifier.size(36.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                val next = route.next
                when {
                    route.awaitingStart -> {
                        Text(heading, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        androidx.compose.runtime.key(tick) {
                            Text(vm.navigator.arrivalLine(route.route.duration), style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold, color = Look.link)
                        }
                        Text(app.pistio.core.routing.RouteAdvice.detailLine(route.route, sp), style = MaterialTheme.typography.bodySmall)
                    }
                    route.previewArea != null -> {
                        Text(heading, style = MaterialTheme.typography.titleMedium)
                        Text(sp.texts.directionsStartOnceYoureAt(route.previewArea.orEmpty()), style = MaterialTheme.typography.bodyMedium)
                    }
                    route.state == RouteProgress.State.ARRIVED -> Text(sp.texts.arrived + ": ${route.title}", style = MaterialTheme.typography.titleMedium)
                    route.state == RouteProgress.State.OFF_ROUTE -> Text(sp.texts.offRouteNoWayBack, style = MaterialTheme.typography.titleMedium)
                    route.rerouting -> Text(sp.texts.rerouting, style = MaterialTheme.typography.titleMedium, color = Look.link)
                    next != null -> {
                        route.distanceToNext?.let { Text(Format.distance(it), style = MaterialTheme.typography.labelLarge, color = Look.link) }
                        Text(next.short.substringBefore(" · "), style = MaterialTheme.typography.titleMedium)
                        Text(next.short.substringAfter(" · ", ""), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    else -> Text(heading, style = MaterialTheme.typography.titleMedium)
                }
                if (route.awaitingStart) {
                    androidx.compose.material3.Button(onClick = { Usage.tap("route_go"); vm.startRoute() }, Modifier.padding(top = 6.dp),
                        colors = Look.blueButton()) {
                        Icon(Icons.Filled.Navigation, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(sp.texts.go)
                    }
                } else androidx.compose.runtime.key(tick) {
                    Text("$heading · ${vm.navigator.arrivalLine(route.remainingSeconds)}",
                        style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = { Usage.tap("route_mute", mapOf("on" to !settings.voiceGuidance)); vm.settings.update { it.copy(voiceGuidance = !it.voiceGuidance) } }) {
                Icon(if (settings.voiceGuidance) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                    if (settings.voiceGuidance) sp.texts.muteVoiceGuidance else sp.texts.turnVoiceGuidanceOn)
            }
            IconButton(onClick = { Usage.tap("route_end"); onClose() }) { Icon(Icons.Filled.Close, sp.texts.endRoute) }
        }
    }
    val reports by vm.contributions.all.collectAsStateWithLifecycle()
    app.pistio.core.community.LiveReportStyle.routeWarning(route.shown, reports, vm.map?.id, tick, sp)?.let { warning ->
        Text(warning, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp)).padding(12.dp),
            color = MaterialTheme.colorScheme.onSurface)
    }
    val meeting by vm.container.meetUps.view.collectAsStateWithLifecycle()
    // Going to a meet-up: who's coming. It takes the place of "Share ride", which would say the same thing twice.
    val there = meeting.active?.let { vm.container.meetUps.place(it) == route.title } ?: false
    if (meeting.active != null && (there || meeting.active?.ended == false)) MeetUpRow(vm, meeting, goingThere = there) else RideShareRow(vm, route)
    // A clearly faster way showed up (busy lift, another turn taken): one tap to take it, never switched by itself.
    route.fasterLine?.let { line ->
        Row(Modifier.fillMaxWidth().background(Brand.hero, RoundedCornerShape(18.dp)).padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Bolt, null, tint = Brand.Teal, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(10.dp))
            Text(line, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            androidx.compose.material3.Button(onClick = { Usage.tap("faster_take"); vm.navigator.takeFaster() },
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Brand.Night)) {
                Text(sp.texts.takeIt, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = { Usage.tap("faster_no_thanks"); vm.navigator.dismissFaster() }) { Icon(Icons.Filled.Close, sp.texts.notNow, tint = Color.White) }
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
internal fun VoiceButton(vm: AppViewModel, modifier: Modifier, small: Boolean = false) {
    val listening by vm.voiceInput.listening.collectAsStateWithLifecycle()
    val heard by vm.voiceInput.heard.collectAsStateWithLifecycle()
    val spoken by vm.navigator.spoken.collectAsStateWithLifecycle()
    val reply by vm.navigator.reply.collectAsStateWithLifecycle()
    val nearby by vm.navigator.nearbyPanel.collectAsStateWithLifecycle()
    var asked by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        app.pistio.android.Diag.log("permission", "voice_result", mapOf("granted" to granted))
        if (granted) vm.navigator.listen()
    }
    Column(modifier, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val bubble = when {
            listening -> heard ?: texts.listeningTryLetsGoTo
            // The list that opened with it says the same, and more: the map keeps the room.
            nearby?.options?.isNotEmpty() == true -> null
            reply != null -> reply
            asked -> spoken?.announcement?.text
            else -> null
        }
        bubble?.let {
            Card { Text(it, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium) }
        }
        FloatingActionButton(
            onClick = {
                Usage.tap("microphone", mapOf("listening" to listening))
                asked = true
                when {
                    listening -> vm.voiceInput.cancel()
                    vm.voiceInput.hasPermission -> vm.navigator.listen()
                    else -> permission.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            modifier = Modifier.testTag("voice_button").then(if (small) Modifier.size(48.dp) else Modifier),
            containerColor = if (listening) Brand.Teal else Brand.Blue,
            contentColor = Color.White,
        ) { Icon(Icons.Filled.Mic, if (listening) texts.stopListening else texts.voiceCommand) }
    }
    LaunchedEffect(spoken?.spokenNumber) {
        if (asked && !listening) { kotlinx.coroutines.delay(6000); asked = false }
    }
}

internal enum class SearchFilter {
    ALL, SLOPES, LIFTS;

    val label: String get() = when (this) {
        ALL -> texts.all
        SLOPES -> texts.slopesTitle
        LIFTS -> texts.lifts
    }
}

/** Search slopes and lifts by name, number or colour; picking one opens its details. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun SlopeSearch(vm: AppViewModel, start: SearchFilter, onShow: (MapWay) -> Unit) {
    TrackScreen("slope_search")
    val mapState by vm.mapState.collectAsStateWithLifecycle()
    val map = mapState?.first ?: return
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(start) }
    val boards by vm.container.boards.byArea.collectAsStateWithLifecycle()
    Column(Modifier.padding(horizontal = 16.dp)) {
        // How many are open and that it all works offline: here, not over the map.
        val counts = remember(map.id, boards) { app.pistio.core.conditions.AreaCounts.of(map, boards[map.id]?.board, app.pistio.core.Time.now()) }
        androidx.compose.foundation.layout.FlowRow(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(counts.label(vm.container.speech()), Modifier.testTag("area_counts"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SearchStatus(vm, vm.container.speech())
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text(texts.nameNumberOrColour) }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SearchFilter.entries.forEach { f -> FilterChip(filter == f, { Usage.tap("search_filter", mapOf("filter" to f.name)); filter = f }, { Text(f.label) }) }
        }
        fun fits(w: MapWay) = when (filter) { SearchFilter.ALL -> true; SearchFilter.SLOPES -> !w.isLift; SearchFilter.LIFTS -> w.isLift }
        // As they were when the list opened: one swiped away stays where it was, grey, with Undo.
        val results = remember(query, filter, map.id) { map.search(query).filter(::fits) }
        val sp = vm.container.speech()
        val all by vm.contributions.all.collectAsStateWithLifecycle()
        val rows = remember(results, map, all) {
            MapFixes.list(results, map, all.filter { it.resortId == map.id }, vm.userId, sp, before = query.isBlank(),
                slopes = filter != SearchFilter.LIFTS, lifts = filter != SearchFilter.SLOPES)
        }
        val waiting = remember(all, map.id) { MapFixes.waiting(all, map.id) }
        var adding by remember { mutableStateOf(false) }
        val onSite = remember(map.id) { vm.canReport() }
        if (adding) MissingSheet(sp, if (onSite) sp.texts.missingStartsHere else null, onDismiss = { adding = false }) {
            vm.addMissing(it, if (onSite) vm.tracker.state.value.lastPoint?.coordinate else null)
        }
        LazyColumn(Modifier.fillMaxWidth()) {
            items(rows, key = { it.way.id }) { r ->
                val undo: (() -> Unit)? = if (r.gone) ({ vm.closedForGood(r.way, ClosedAnswer.UNDO) }) else r.added?.let { { vm.undoFix(it) } }
                val line: @Composable () -> Unit = {
                    Box(Modifier.fillMaxWidth().background(BottomSheetDefaults.ContainerColor).clickable { Usage.tap("way_show_on_map", mapOf("way" to r.way.id)); onShow(r.way) }) {
                        if (undo == null) WayRow(r.way, Modifier.fillMaxWidth())
                        else WithUndo(sp, undo) { WayRow(r.way, it, if (r.gone) sp.texts.offYourMapShort else null) }
                    }
                }
                if (undo == null) SwipeAway(sp.texts.notHere, { vm.closedForGood(r.way, ClosedAnswer.CLOSED) }, Modifier.testTag("way_row")) { line() } else line()
                HorizontalDivider()
            }
            items(waiting, key = { it.id }) { c ->
                MapFixes.missing(c)?.let { m ->
                    WithUndo(sp, { vm.undoFix(c) }) { WayRow(m.way(c.id), it, MapFixes.waitingText(m, sp)) }
                    HorizontalDivider()
                }
            }
            item {
                if (rows.any { !it.gone && it.added == null }) FixHint(sp.texts.notHereListHint, Modifier.padding(top = 12.dp))
                MissingLink("add_missing", sp.texts.addMissing) { adding = true }
            }
            item {
                Text(texts.ofSlopesAndLiftsHave((map.namedCoverage * 100).toInt()),
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 12.dp).navigationBarsPadding())
            }
        }
    }
}

@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
internal fun SettingsSheet(vm: AppViewModel, header: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {}) {
    TrackScreen("settings")
    val s by vm.settings.state.collectAsStateWithLifecycle()
    val downloaded by vm.resorts.downloaded.collectAsStateWithLifecycle()
    val info by vm.resorts.info.collectAsStateWithLifecycle()
    val sp = vm.container.speech()
    Column(Modifier.padding(horizontal = 16.dp).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
        header()
        SectionTitle(SettingsWords.you(sp))
        MyPhotoRow(vm)
        OutlinedTextField(s.displayName, { v -> vm.settings.update { it.copy(displayName = v) } }, Modifier.fillMaxWidth(), label = { Text(SettingsWords.displayName(sp)) })
        // A level that doesn't fit goes on the next line whole ("Advanced" broke in two on a small phone).
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            // usage: logged as ui/setting
            Ability.entries.forEach { a -> FilterChip(s.ability == a, { vm.settings.update { it.withLevel(a) } }, { Text(SettingsWords.level(a.name, sp)) }) }
        }
        HomeCountryRow(vm)
        SectionTitle(SettingsWords.slopes(sp))
        RoutePrefsRows(vm)
        Text(SettingsWords.slopesHelp(sp),
            style = MaterialTheme.typography.bodySmall)
        SectionTitle(SettingsWords.pace(sp))
        val pace by vm.container.pace.collectAsStateWithLifecycle()
        val median by vm.container.paceReference.collectAsStateWithLifecycle()
        val lines = pace.summary(sp, s.profile, median)
        if (lines.isEmpty()) Text(SettingsWords.paceEmpty(sp),
            style = MaterialTheme.typography.bodySmall)
        else {
            lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp)) }
            Text(SettingsWords.paceHelp(median, sp), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            TextButton(onClick = { Usage.tap("pace_reset"); vm.container.resetPace() }, contentPadding = PaddingValues(0.dp)) { Text(SettingsWords.paceReset(sp)) }
        }
        ToggleRow(SettingsWords.paceCount(sp), s.sharePace) { v ->
            vm.settings.update { it.copy(sharePace = v) }
            vm.container.scope.launch { vm.container.syncPace() }
        }
        Text(SettingsWords.paceCountHelp(sp), style = MaterialTheme.typography.bodySmall)
        SectionTitle(SettingsWords.area(sp))
        // The ski area follows where you are; nothing to pick.
        Text(info?.name ?: SettingsWords.notAtArea(sp), Modifier.padding(vertical = 6.dp))
        info?.let { current -> TextButton(onClick = { Usage.tap("refresh_map"); vm.selectResort(current, refresh = true) }, contentPadding = PaddingValues(0.dp)) { Text(SettingsWords.refreshMap(sp)) } }
        Text("${SettingsWords.areaHelp(sp)} ${OsmImporter.ATTRIBUTION}", style = MaterialTheme.typography.bodySmall)
        SectionTitle(SettingsWords.voice(sp))
        Text(SettingsWords.language(sp))
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf("system" to SettingsWords.phoneDefault(sp)) + app.pistio.core.i18n.Lang.entries.map { it.tag to it.label }).forEach { (tag, label) ->
                // usage: logged as ui/setting
                FilterChip(s.language == tag, { vm.settings.update { it.copy(language = tag) } }, { Text(label) })
            }
        }
        ToggleRow(SettingsWords.guidance(sp), s.voiceGuidance) { v -> vm.settings.update { it.copy(voiceGuidance = v) } }
        Text(SettingsWords.voiceHelp(sp) + " " + sp.texts.withTheScreenOffA, style = MaterialTheme.typography.bodySmall)
        BetterVoiceRow(vm)
        SectionTitle(sp.texts.friends)
        ToggleRow(app.pistio.core.social.FriendDayStart.settingTitle(sp.lang), s.notifyFriendDays) { v ->
            vm.settings.update { it.copy(notifyFriendDays = v) }
            vm.container.scope.launch { vm.container.syncFriendDaysSetting() }
        }
        SectionTitle(SettingsWords.privacy(sp))
        ToggleRow(SettingsWords.shareLocation(sp), s.shareLiveLocation) { v ->
            app.pistio.android.Diag.log("sharing", "toggled", mapOf("on" to v))
            vm.settings.update { it.copy(shareLiveLocation = v) }
        }
        ToggleRow(SettingsWords.shareWaits(sp), s.contributeTraces) { v -> vm.settings.update { it.copy(contributeTraces = v) } }
        ToggleRow(SettingsWords.newSlopes(sp), s.shareNewSlopes) { v -> vm.container.newSlopes.turn(v) }
        Text(SettingsWords.privacyHelp(sp), style = MaterialTheme.typography.bodySmall)
        // Nobody changes this often: down here, not with the level (Bogdan, 1 Jan 2027).
        SectionTitle(sp.texts.sportQuestion)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // usage: logged as ui/setting
            app.pistio.core.routing.Sport.entries.forEach { r -> FilterChip(s.sport == r, { vm.settings.update { it.withSport(r) } }, { Text(r.label(sp.texts)) }) }
        }
        SectionTitle(SettingsWords.account(sp))
        val account by vm.account.account.collectAsStateWithLifecycle()
        account?.let { a -> Text(listOfNotNull(a.name, a.email).joinToString(" · "), style = MaterialTheme.typography.bodyMedium) }
        if (app.pistio.android.data.DemoSwitch.demoBadge || (account != null && !vm.account.isGuest && !vm.account.isReview)) {
            androidx.compose.runtime.key(vm.userId) { FounderCard(vm) }
        }
        val deleting by vm.account.deleting.collectAsStateWithLifecycle()
        SignOutButton(vm, enabled = !deleting)
        DeleteAccountButton(vm)
        Spacer(Modifier.padding(12.dp))
    }
}

/** Closed until asked for. Pistio's own voice once it's here; before that, the phone's voices, in its settings. */
@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
private fun BetterVoiceRow(vm: AppViewModel) {
    val sp = vm.container.speech()
    val context = androidx.compose.ui.platform.LocalContext.current
    // A button's round corners cut the first letters of a text on two lines.
    val square = androidx.compose.ui.graphics.RectangleShape
    var open by remember { mutableStateOf(false) }
    val own by vm.container.voiceOutput.own.ready.collectAsStateWithLifecycle()
    TextButton(onClick = { Usage.tap("own_voice"); open = !open }, shape = square, contentPadding = PaddingValues(0.dp)) {
        Text(if (own) SettingsWords.ownVoice(sp) else SettingsWords.betterVoice(sp))
        Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null)
    }
    if (!open) return
    Text(if (own) SettingsWords.ownVoiceAbout(sp) else SettingsWords.betterVoiceAndroid(sp), style = MaterialTheme.typography.bodySmall)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (!own) TextButton(onClick = { Usage.tap("voice_settings"); vm.container.voiceOutput.openPhoneVoices(context) }, shape = square, contentPadding = PaddingValues(0.dp)) { Text(SettingsWords.voiceSettings(sp)) }
        TextButton(onClick = { Usage.tap("hear_voice"); vm.container.voiceOutput.speak(SettingsWords.voiceSample(sp)) }, shape = square, contentPadding = PaddingValues(0.dp)) { Text(SettingsWords.hearVoice(sp)) }
        if (own) TextButton(onClick = {
            Usage.tap("own_voice_terms")
            runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(SettingsWords.VOICE_TERMS))) }
        }, shape = square, contentPadding = PaddingValues(0.dp)) { Text(SettingsWords.ownVoiceTerms(sp)) }
    }
}

@Composable
fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 12.dp))
        // usage: logged as ui/setting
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
    TextButton(onClick = { Usage.tap("sign_out"); ask = true }, enabled = enabled && !busy, contentPadding = PaddingValues(0.dp)) {
        if (busy) {
            androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(SettingsWords.signOut(sp))
    }
    // In the app's scope: signing out closes Settings, and the server must still hear about it.
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text(SignOut.title(sp)) },
        text = { Text(SignOut.message(sp)) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { Usage.tap("sign_out_here"); ask = false; vm.container.scope.launch { vm.account.signOut() } }) { Text(SignOut.here(sp)) }
                // Store reviewers share one account.
                if (!vm.account.isReview && !vm.account.isGuest) {
                    TextButton(onClick = { Usage.tap("sign_out_everywhere"); ask = false; vm.container.scope.launch { vm.account.signOutEverywhere() } }) {
                        Text(SignOut.everywhere(sp), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = { Usage.tap("sign_out_cancel"); ask = false }) { Text(sp.texts.cancel) }
            }
        },
    )
    problem?.let { status ->
        AlertDialog(
            onDismissRequest = { vm.account.dismissSignOutProblem() },
            title = { Text(SignOut.failedTitle(sp)) },
            text = { Text(SignOut.failedMessage(status, sp)) },
            confirmButton = { TextButton(onClick = { Usage.tap("sign_out_failed_ok"); vm.account.dismissSignOutProblem() }) { Text("OK") } },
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
    TextButton(onClick = { Usage.tap("delete_account"); confirm = true }, enabled = !deleting, contentPadding = PaddingValues(0.dp)) {
        if (deleting) {
            androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(AccountDeletion.deleting(sp))
        } else {
            Text(sp.texts.deleteAccount, color = MaterialTheme.colorScheme.error)
        }
    }
    problem?.let { p ->
        AlertDialog(
            onDismissRequest = { vm.account.dismissDeletionProblem() },
            title = { Text(AccountDeletion.title(sp)) },
            text = { Text(AccountDeletion.message(p, sp)) },
            confirmButton = {
                if (AccountDeletion.canRetry(p)) TextButton(onClick = { Usage.tap("delete_account_retry"); delete() }) { Text(AccountDeletion.retry(sp)) }
                else TextButton(onClick = { Usage.tap("delete_account_failed_ok"); vm.account.dismissDeletionProblem() }) { Text("OK") }
            },
            dismissButton = {
                if (AccountDeletion.canRetry(p)) TextButton(onClick = { Usage.tap("delete_account_not_now"); vm.account.dismissDeletionProblem() }) { Text(sp.texts.cancel) }
            },
        )
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(sp.texts.deleteYourAccountQuestion) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(sp.texts.thisSignsYouOutAnd)
            Text(sp.texts.dataYouSharedWithOthers,
                style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { Usage.tap("privacy_policy"); uri.openUri(app.pistio.android.data.PRIVACY_URL) }, contentPadding = PaddingValues(0.dp)) {
                Text(sp.texts.privacyPolicy)
            }
        } },
        confirmButton = { TextButton(onClick = { Usage.tap("delete_account_confirm"); confirm = false; delete() }) {
            Text(sp.texts.deleteLabel, color = MaterialTheme.colorScheme.error)
        } },
        dismissButton = { TextButton(onClick = { Usage.tap("delete_account_cancel"); confirm = false }) { Text(sp.texts.cancel) } },
    )
}

/** My picture (from Google sign-in by default), with "Change photo" and "Use my Google photo". */
@Composable
private fun MyPhotoRow(vm: AppViewModel) {
    val sp = vm.container.speech()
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
            TextButton(onClick = { Usage.tap("add_photo"); pick.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, contentPadding = PaddingValues(0.dp)) {
                Text(if (picture == null) SettingsWords.addPhoto(sp) else SettingsWords.changePhoto(sp))
            }
            if (custom) TextButton(onClick = {
                Usage.tap("google_photo")
                busy = true
                scope.launch {
                    picture = runCatching { vm.container.server.deletePhoto() }.getOrNull()
                    custom = false; busy = false
                }
            }, contentPadding = PaddingValues(0.dp)) { Text(SettingsWords.googlePhoto(sp)) }
            if (failed) Text(SettingsWords.photoFailed(sp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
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
    var item by remember { mutableStateOf<app.pistio.core.net.FounderBadge?>(null) }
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
            Text(SettingsWords.badges(sp).uppercase(), style = MaterialTheme.typography.labelMedium)
            if (failed) TextButton(onClick = { Usage.tap("retry_loading_badges"); attempt++ }) { Text(sp.texts.retryLoadingBadges) }
            else if (item == null) Text(sp.texts.loading)
            item?.let { b ->
                val earned = b.badge != null
                val title = b.title + (b.badge?.let { " #$it" } ?: "")
                Text("⛷  $title", style = MaterialTheme.typography.titleLarge)
                if (earned) Text(SettingsWords.badgeEarned(b.earnedOn.orEmpty(), sp))
                else {
                    Text(SettingsWords.badgeDays(sp) + "  ${b.days} / ${b.requiredDays}")
                    Text(SettingsWords.badgeFriends(sp) + "  ${b.activated} / ${b.requiredFriends}")
                    Text(SettingsWords.badgeRule(sp), style = MaterialTheme.typography.bodySmall)
                    Text(SettingsWords.badgeOffer(b.remaining > 0, sp))
                }
                if (shareError) Text(sp.texts.couldntCreateTheLinkTry)
                // Showing the badge off and inviting someone are two things: a button each.
                fun share(withBadge: Boolean) {
                    sharing = true
                    shareError = false
                    scope.launch {
                        try {
                            val r = vm.social.createInvite(vm.userId, vm.settings.current.displayName, null, vm.map?.id)
                            server.prepareBadgeShare(r.invite)
                            val text = (if (withBadge) "Pistio · $title · ${b.earnedOn}\n" else "") +
                                sp.texts.skiWithMeOnPistioOpen + "\n" + r.link
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(android.content.Intent.EXTRA_TEXT, text)
                            Usage.shareOpened("badge")
                            context.startActivity(android.content.Intent.createChooser(send, title))
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { shareError = true }
                        finally { sharing = false }
                        app.pistio.android.Diag.log("badges", "share_sheet", mapOf("ok" to !shareError, "earned" to earned, "badge" to withBadge))
                    }
                }
                if (earned) TextButton(enabled = !sharing, onClick = { Usage.tap("share_badge"); share(true) }) { Text(SettingsWords.shareBadge(sp)) }
                if (earned || b.remaining > 0) TextButton(enabled = !sharing, onClick = { Usage.tap("invite_friends"); share(false) }) { Text(SettingsWords.inviteFriends(sp)) }
            }
        }
    }
}
