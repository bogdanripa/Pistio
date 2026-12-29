@file:OptIn(ExperimentalMaterial3Api::class)

package app.pistio.android.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.Usage
import app.pistio.core.BoundingBox
import app.pistio.core.activity.DayEntry
import app.pistio.core.activity.SpeedBands
import app.pistio.core.activity.DayEntryKind
import app.pistio.core.activity.DayInsights
import app.pistio.core.activity.DayPicture
import app.pistio.core.activity.DaySummary
import app.pistio.core.activity.ProfileSample
import app.pistio.core.activity.StatsCalculator
import app.pistio.core.i18n.Speech
import app.pistio.core.activity.Logbook
import app.pistio.core.activity.LogbookWords
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.TrackSource
import app.pistio.core.importing.ImportStatus
import app.pistio.core.map.ResortInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DownhillSkiing
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight

@Composable
fun LogbookScreen(vm: AppViewModel) {
    val days by vm.logbook.days.collectAsStateWithLifecycle()
    val importState by vm.importer.state.collectAsStateWithLifecycle()
    var openDay by remember { mutableStateOf<DaySummary?>(null) }
    var showImport by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val sp = vm.container.speech()
    val exportFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch { message = LogbookWords.exported(vm.logbook.exportAll(context, uri), sp) }
    }

    LaunchedEffect(importState.isImporting) { if (importState.isImporting) showImport = true }
    // Saved days were counted with older rules (runs split at every stop, GPS spikes in the top speed):
    // recompute them once from their stored tracks whenever the shared rules change.
    LaunchedEffect(days.isNotEmpty()) {
        if (days.isEmpty()) return@LaunchedEffect
        val prefs = context.getSharedPreferences("logbook", android.content.Context.MODE_PRIVATE)
        if (prefs.getInt("statsVersion", 0) < StatsCalculator.VERSION) {
            vm.logbook.recomputeAll(vm.map)
            prefs.edit().putInt("statsVersion", StatsCalculator.VERSION).apply()
        }
    }

    // Screenshots, debug builds only: `adb shell setprop debug.pistio.openlatestday 1` opens the newest day by itself.
    LaunchedEffect(days.size) {
        if (openDay == null && days.isNotEmpty() && app.pistio.android.BuildConfig.DEBUG && runCatching {
                Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                    .invoke(null, "debug.pistio.openlatestday") as String == "1"
            }.getOrDefault(false)) openDay = days.first()
    }
    // Finished by hand a moment ago: that day opens. "Who did you ski with?" waits until it's closed.
    val finished by vm.container.finishedDay.collectAsStateWithLifecycle()
    var justFinished by remember { mutableStateOf(false) }
    LaunchedEffect(finished, days) {
        val d = days.firstOrNull { it.id == finished } ?: return@LaunchedEffect
        openDay = d; justFinished = true; vm.container.finishedDay.value = null
    }
    if (justFinished) androidx.compose.runtime.DisposableEffect(openDay?.id) {
        onDispose { justFinished = false; vm.container.friendNudge.dayFinished() }
    }
    openDay?.let { summary ->
        BackHandler { Usage.tap("system_back", mapOf("from" to "day")); openDay = null }
        DayDetail(vm, summary, onBack = { openDay = null })
        return
    }

    val life = remember(days) { Logbook.lifetime(days) }
    Column(Modifier.fillMaxSize()) {
        HeroHeader(if (days.isEmpty()) "Pistio" else LogbookWords.daysOnSnow(days.size, sp), LogbookWords.title(sp), trailing = {
            Box {
                IconButton(onClick = { Usage.tap("logbook_more"); menu = true }) { Icon(Icons.Filled.MoreVert, LogbookWords.more(sp), tint = Color.White) }
                DropdownMenu(menu, { menu = false }, border = Look.menuEdge) {
                    DropdownMenuItem({ Text(LogbookWords.importTracks(sp)) }, { Usage.tap("import_tracks"); menu = false; showImport = true })
                    DropdownMenuItem({ Text(LogbookWords.exportAll(sp)) }, { Usage.tap("export_all"); menu = false; exportFolder.launch(null) })
                    DropdownMenuItem({ Text(LogbookWords.recalculate(sp)) }, { Usage.tap("recalculate"); menu = false; scope.launch { vm.logbook.recomputeAll(vm.map) } })
                }
            }
        }) {
            if (days.isNotEmpty()) Row(Modifier.padding(top = 14.dp)) {
                val label = Color.White.copy(alpha = 0.6f)
                BigStat(Format.distance(life.verticalDescent), LogbookWords.vertical(sp), Modifier.weight(1f), Color.White, label)
                BigStat("${life.runs}", LogbookWords.runsLabel(sp), Modifier.weight(0.7f), Color.White, label)
                BigStat(Format.speed(life.topSpeed), LogbookWords.topSpeed(sp), Modifier.weight(1f), Brand.Teal, label)
            }
        }
        message?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.primary) }
        if (days.isEmpty()) {
            EmptyLogbook(vm, sp) { showImport = true }
        } else {
            val seasons = remember(days) { Logbook.seasons(days) }
            LazyColumn(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                seasons.forEach { season ->
                    item(key = season.label) {
                        SectionTitle(LogbookWords.season(season.label, season.days.size, season.totals.verticalDescent, sp))
                    }
                    items(season.days, key = { it.id }) { d -> DayRow(d, sp, Modifier.testTag("logbook_day").clickable { Usage.tap("logbook_day"); openDay = d }) }
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
    if (showImport) ModalBottomSheet(onDismissRequest = { showImport = false }) { ImportSheet(vm, sp) }
}

@Composable
private fun DayRow(d: DaySummary, sp: Speech, modifier: Modifier) {
    val date = java.time.Instant.ofEpochMilli((d.start * 1000).toLong()).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    androidx.compose.material3.Card(modifier.fillMaxWidth(), colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Look.card)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            // A ticket-stub date: big day number, month underneath.
            Column(Modifier.width(54.dp).background(Brand.hero, androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${date.dayOfMonth}", style = MaterialTheme.typography.headlineSmall, color = Color.White)
                Text(date.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.forLanguageTag(sp.lang.tag)).uppercase(),
                    style = MaterialTheme.typography.labelSmall, color = Brand.Teal)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(d.name ?: Format.day(d.start), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(LogbookWords.day(d, sp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (d.source != TrackSource.RECORDED) Text(d.source.name.replace('_', ' '), style = MaterialTheme.typography.labelSmall, color = Look.link)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(Format.speed(d.stats.topSpeed).substringBefore(' '), style = MaterialTheme.typography.headlineSmall, color = Look.link)
                Text(sp.texts.kmHTop, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DayDetail(vm: AppViewModel, summary: DaySummary, onBack: () -> Unit) {
    TrackScreen("day_detail")
    val sp = remember { vm.container.speech() }
    var day by remember { mutableStateOf<SkiDay?>(null) }
    var insights by remember { mutableStateOf<DayInsights?>(null) }
    /** The ski area the day was skied in (not necessarily the one open now), for its slopes, numbers and lift names. */
    var resort by remember { mutableStateOf<app.pistio.core.map.ResortMap?>(null) }
    var selected by remember { mutableStateOf<Int?>(null) }
    var fullscreen by remember { mutableStateOf(false) }
    LaunchedEffect(summary.id) {
        val d = vm.logbook.day(summary.id)
        day = d
        if (d == null) return@LaunchedEffect
        // The day's own ski area: the open one if the day is in it, else one on this phone (or downloaded once).
        val c = d.points.firstOrNull()?.coordinate
        val open = vm.map?.takeIf { m -> c != null && m.boundingBox?.expanded(2000.0)?.contains(c) == true }
        // Segments, stats and runs are recomputed from the stored track with the current rules.
        insights = withContext(Dispatchers.Default) { DayInsights.of(d, open) }
        resort = open
        if (open == null && c != null) vm.resorts.mapContaining(c)?.let { other ->
            insights = withContext(Dispatchers.Default) { DayInsights.of(d, other) }
            resort = other
        }
    }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {},
            navigationIcon = { IconButton(onClick = { Usage.tap("day_back"); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, sp.texts.back) } },
            actions = { IconButton(onClick = { Usage.tap("day_delete"); vm.logbook.delete(summary.id); onBack() }) { Icon(Icons.Filled.Delete, sp.texts.deleteDay) } },
        )
        val d = day ?: return@Column
        val ins = insights
        if (ins == null) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Column
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            // Where and when, together.
            val place = summary.name ?: resort?.name
            FitText((place ?: Format.day(summary.start)).uppercase(), style = MaterialTheme.typography.headlineMedium, color = Look.ink, maxLines = 3, minScale = 0.6f)
            if (place != null) Text(Format.day(summary.start), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            // The day's map: tap anywhere on it (or the expand button) for the full-screen map.
            Box(Modifier.fillMaxWidth().height(280.dp).clip(RoundedCornerShape(22.dp))) {
                DayMap(resort, ins, selected, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().clickable { Usage.tap("day_map"); fullscreen = true })
                selected?.let { i -> SelectionChip(ins, i, sp, Modifier.align(Alignment.TopStart).padding(10.dp)) }
                FilledTonalIconButton(onClick = { Usage.tap("day_map_full_screen"); fullscreen = true }, Modifier.align(Alignment.BottomEnd).padding(10.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = Color.White, contentColor = Brand.Navy)) {
                    Icon(Icons.Filled.Fullscreen, sp.texts.fullScreenMap)
                }
            }
            if (ins.speedLines.isNotEmpty()) SpeedLegend(ins.speedScale, sp, Modifier.padding(top = 8.dp, start = 4.dp))
            if (DayPicture.has(ins)) ShareDayButton(ins, resort, remember(summary.id) { vm.logbook.days.value.filter { it.id != summary.id }.map { it.stats } },
                remember { (ResortInfo.presets + vm.resorts.downloaded.value).distinctBy { it.id } }, Format.day(summary.start), sp, Modifier.padding(top = 14.dp))
            ins.longestRun?.let { best -> BestRun(best, sp) { selected = ins.entries.indexOf(best) } }
            SectionTitle(sp.texts.stats, Modifier.padding(top = 16.dp))
            StatsGrid(ins.stats, sp)
            HighlightsCard(ins, sp, onOpen = { selected = it })
            SectionTitle(sp.texts.timeline, Modifier.padding(top = 16.dp))
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(22.dp)).padding(vertical = 6.dp)) {
                ins.entries.forEachIndexed { i, e ->
                    EntryRow(ins, i, e, sp, selected == i) { selected = if (selected == i) null else i }
                }
            }
            d.originalFileName?.let {
                SectionTitle(sp.texts.imported, Modifier.padding(top = 16.dp))
                Text("$it · ${d.points.size} ${sp.texts.points}", style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    val full = insights
    if (fullscreen && full != null) FullScreenDay(resort, full, summary, sp, selected, { selected = it }) { fullscreen = false }
}

/** The day's longest run, above the numbers: tapped, it lights up on the map. */
@Composable
private fun BestRun(e: DayEntry, sp: Speech, onClick: () -> Unit) {
    Column(Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Brand.hero)
        .clickable(onClickLabel = LogbookWords.bestRunHint(sp), onClick = { Usage.tap("best_run"); onClick() }).testTag("best_run").padding(18.dp)) {
        Text(LogbookWords.bestRun(sp).uppercase(), style = MaterialTheme.typography.labelMedium, color = Brand.Teal)
        FitText(DayInsights.title(e, sp).uppercase(), style = MaterialTheme.typography.headlineSmall, color = Color.White, maxLines = 3, minScale = 0.6f)
        Text(DayInsights.subtitle(e, sp), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.85f), fontWeight = FontWeight.Bold)
    }
}

/** Nothing recorded yet: what will land here and the way to it; an old history can still be imported. */
@Composable
private fun EmptyLogbook(vm: AppViewModel, sp: Speech, onImport: () -> Unit) {
    val here by vm.onLocation.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp).testTag("logbook_empty"),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Spacer(Modifier.height(16.dp))
        Icon(Icons.Filled.DownhillSkiing, null, Modifier.size(56.dp), tint = Look.link)
        Text(LogbookWords.emptyTitle(sp).uppercase(), style = MaterialTheme.typography.headlineSmall, color = Look.ink,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(LogbookWords.emptyText(here, sp), style = MaterialTheme.typography.bodyLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Button(onClick = {
            Usage.tap("go_to_start", mapOf("here" to here))
            vm.tab.value = app.pistio.android.Tab.SKI
            if (!here) vm.showExplore.value = true
        }, Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("logbook_go"), colors = Look.blueButton()) {
            Text(if (here) LogbookWords.goToStart(sp) else LogbookWords.explore(sp), fontWeight = FontWeight.Bold)
        }
        TextButton(onClick = { Usage.tap("import_past"); onImport() }, Modifier.heightIn(min = 48.dp)) { Text(LogbookWords.importPast(sp)) }
    }
}

/** The track on the resort: runs coloured by speed (yellow → red) with a white edge, lifts dark; one entry can be picked out. */
@Composable
private fun DayMap(resort: app.pistio.core.map.ResortMap?, ins: DayInsights, selected: Int?, modifier: Modifier) {
    val density = LocalDensity.current.density
    val items = remember(ins, selected) { dayItems(ins, selected, density) }
    val focus = remember(ins, selected) {
        selected?.let { ins.entries.getOrNull(it)?.box } ?: BoundingBox.enclosing(ins.points.map { it.coordinate })
    }
    // The day's runs and lifts: numbers and names from further out, over the track like on the live map.
    val ways = remember(ins) { ins.pieces.mapNotNull { it.way } }
    SkiMap(resort, items, focus, modifier, fadedPistes = true, dayWays = ways,
        closed = emptySet()) // What's closed today says nothing about a past day.
}

private fun dayItems(ins: DayInsights, picked: Int?, density: Float): List<MapItem> {
    val w = 7f * density
    // A break has no track of its own: picking one marks the spot and leaves the whole day drawn.
    val selected = picked?.takeIf { ins.entries.getOrNull(it)?.isBreak == false }
    val off = ins.pieces.filter { selected != null && it.entry != selected }
    val styles = mutableListOf<PathStyle>()
    // Everything else steps back when one run or lift is picked.
    off.groupBy { it.color to it.lift }.forEach { (key, ps) ->
        val (color, lift) = key
        styles += PathStyle(ps.map { it.path }, Color(color).copy(alpha = 0.22f).toArgb(), if (lift) w * 0.4f else w * 0.6f)
    }
    // The live track's line (TrackStyle.WIDTH, thin like Ski Tracks), a touch wider for one picked run.
    val trackStyle = app.pistio.core.activity.TrackStyle
    val wide = if (selected != null) trackStyle.PICKED.toFloat() else 1f
    // Piece by piece in time order, each whole (its thin light edge, then its speed colours; a lift's white edge, then
    // its dark line): later runs cover the edges of earlier laps. A run without speed lines keeps its slope's colour.
    val shown = ins.units.indices.filter { selected == null || ins.units[it].entry == selected }
    val pieceOf = shown.associate { ins.units[it] to ins.pieces.getOrNull(it) }
    styles += unitStyles(shown.map { ins.units[it] }, density, width = trackStyle.WIDTH.toFloat() * wide,
        liftCable = android.graphics.Color.WHITE,
        liftCore = { u -> Color(pieceOf[u]?.color ?: 0xFF000000).toArgb() },
        runColor = { u -> pieceOf[u]?.let { Color(it.color).toArgb() } })
    val out = mutableListOf<MapItem>(MapItem.Paths(styles))
    picked?.let { ins.entries.getOrNull(it) }?.let { e ->
        out += MapItem.Dot(ins.points[e.startIndex].coordinate, Brand.Teal, "Start", 5.0)
        out += MapItem.Dot(ins.points[e.endIndex].coordinate, Brand.Navy, "End", 5.0)
    }
    return out
}

/** "Speed 12 km/h ▬▬▬ 45 km/h": what the track's yellow → red means on this day. */
@Composable
private fun SpeedLegend(scale: SpeedBands.Scale, sp: Speech, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(sp.texts.speed, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Text(Format.speed(scale.slow), style = MaterialTheme.typography.labelSmall)
        Box(Modifier.padding(horizontal = 6.dp).width(84.dp).height(6.dp)
            .background(androidx.compose.ui.graphics.Brush.horizontalGradient(SpeedBands.COLORS.map { Color(it) }), RoundedCornerShape(3.dp)))
        Text(Format.speed(scale.fast), style = MaterialTheme.typography.labelSmall)
    }
}

/** The picked run or lift's name and numbers, over the map. */
@Composable
private fun SelectionChip(ins: DayInsights, i: Int, sp: Speech, modifier: Modifier = Modifier) {
    val e = ins.entries.getOrNull(i) ?: return
    Row(modifier.background(Color.White, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        EntryBadge(e, 26.dp)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(DayInsights.title(e, sp), style = MaterialTheme.typography.titleSmall, color = Brand.Navy)
            Text(DayInsights.subtitle(e, sp), style = MaterialTheme.typography.bodySmall, color = Color(0xFF4B5563))
        }
    }
}

/** Full-screen map with the day's timeline in a drawer: a peek, and dragged up most of the screen. */
@Composable
private fun FullScreenDay(resort: app.pistio.core.map.ResortMap?, ins: DayInsights, summary: DaySummary, sp: Speech, selected: Int?,
                          onSelect: (Int?) -> Unit, onClose: () -> Unit) {
    FullScreenDialog(onDismissRequest = onClose) {
        val sheet = rememberBottomSheetScaffoldState()
        val screen = LocalConfiguration.current.screenHeightDp.dp
        BottomSheetScaffold(
            scaffoldState = sheet,
            sheetPeekHeight = 190.dp,
            sheetContainerColor = MaterialTheme.colorScheme.surface,
            sheetContent = {
                Column(Modifier.fillMaxWidth().height(screen * 0.72f).navigationBarsPadding()) {
                    Column(Modifier.padding(horizontal = 20.dp)) {
                        Text(Format.day(summary.start).uppercase(), fontFamily = PistioType.Display, style = MaterialTheme.typography.titleLarge, color = Look.ink)
                        Text("${ins.stats.runs} ${sp.texts.runsLower} · ${Format.distance(ins.stats.downhillDistance)} ${sp.texts.skied} · ${Format.distance(ins.stats.verticalDescent)} ${sp.texts.verticalLower} · " +
                            "${ins.stats.liftRides} ${sp.texts.liftRidesLower}", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (ins.speedLines.isNotEmpty()) SpeedLegend(ins.speedScale, sp, Modifier.padding(top = 6.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(Modifier.fillMaxWidth()) {
                        items(ins.entries.size) { i ->
                            EntryRow(ins, i, ins.entries[i], sp, selected == i) { onSelect(if (selected == i) null else i) }
                        }
                        item { Spacer(Modifier.height(24.dp)) }
                    }
                }
            },
        ) { _ ->
            Box(Modifier.fillMaxSize()) {
                DayMap(resort, ins, selected, Modifier.fillMaxSize())
                MapTopShade()
                Row(Modifier.statusBarsPadding().padding(12.dp).fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    FilledTonalIconButton(onClick = { Usage.tap("day_map_close"); onClose() },
                        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = Color.White, contentColor = Brand.Navy)) {
                        Icon(Icons.Filled.Close, sp.texts.closeMap)
                    }
                    Spacer(Modifier.width(8.dp))
                    selected?.let { SelectionChip(ins, it, sp, Modifier.weight(1f, fill = false)) }
                }
            }
        }
    }
}

/** A coloured square for a run (its slope's colour), dark for a lift, grey for a break. */
@Composable
private fun EntryBadge(e: DayEntry, size: androidx.compose.ui.unit.Dp) {
    val (bg, icon) = when (e.kind) {
        DayEntryKind.RUN -> Color(DayInsights.colorOf(e.way)) to Icons.Filled.DownhillSkiing
        DayEntryKind.LIFT -> Color(DayInsights.LIFT) to app.pistio.core.map.LiftKind.of(e.way?.liftType).imageVector
        DayEntryKind.BREAK -> Color(0xFFB0BEC5) to Icons.Filled.PauseCircle
    }
    Box(Modifier.size(size).background(bg, RoundedCornerShape(size * 0.3f)).border(1.dp, Look.badgeEdge, RoundedCornerShape(size * 0.3f)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(size * 0.62f))
    }
}

/** A timeline row named after its slope or lift; tapped, it shows it on the map and opens its numbers. */
@Composable
private fun EntryRow(ins: DayInsights, i: Int, e: DayEntry, sp: Speech, selected: Boolean, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().testTag(if (e.isLift) "timeline_lift" else "timeline_entry")
        .background(if (selected) Look.pick else Color.Transparent).clickable(onClick = { Usage.tap("day_entry"); onClick() })
        .padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            EntryBadge(e, 34.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(DayInsights.title(e, sp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                    color = if (e.isBreak) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                Text(DayInsights.subtitle(e, sp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(Format.time(e.start), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AnimatedVisibility(selected) { EntryDetail(ins, e, sp) }
    }
}

/** The numbers of one run, lift ride or break, with a speed and altitude chart for runs. */
@Composable
private fun EntryDetail(ins: DayInsights, e: DayEntry, sp: Speech) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp, start = 46.dp)) {
        when (e.kind) {
            DayEntryKind.RUN -> {
                if (e.slopes.size > 1) Text(DayInsights.route(e, sp), style = MaterialTheme.typography.bodySmall, color = Look.link,
                    modifier = Modifier.padding(bottom = 8.dp))
                Row {
                    MiniStat(if (e.distance > 0) Format.distance(e.distance) else "–", sp.texts.distance, Modifier.weight(1f))
                    MiniStat(Format.distance(e.vertical), sp.texts.vertical, Modifier.weight(1f))
                    MiniStat(Format.duration(e.movingTime), sp.texts.timeOnSkis, Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row {
                    MiniStat(if (e.topSpeed > 0) Format.speed(e.topSpeed) else "–", sp.texts.topSpeedShort, Modifier.weight(1f), Look.link)
                    MiniStat(if (e.averageSpeed > 0) Format.speed(e.averageSpeed) else "–", sp.texts.typical, Modifier.weight(1f))
                    MiniStat(if (e.pause >= 30) Format.duration(e.pause) else "–", sp.texts.stopped, Modifier.weight(1f))
                }
                val profile = remember(e) { ins.profile(e) }
                if (profile.size > 2) {
                    Spacer(Modifier.height(10.dp))
                    ProfileChart(profile, showSpeed = true, Modifier.fillMaxWidth().height(110.dp))
                    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        LegendDot(Look.link); Text(sp.texts.speedPart, style = MaterialTheme.typography.labelSmall)
                        LegendDot(Color(0xFF9AA8B8)); Text(sp.texts.altitude, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            DayEntryKind.LIFT -> {
                Row {
                    MiniStat(Format.duration(e.movingTime), sp.texts.ride, Modifier.weight(1f))
                    MiniStat(if (e.wait >= 30) Format.duration(e.wait) else sp.texts.none, sp.texts.queueTitle, Modifier.weight(1f),
                        if (e.wait >= 300) Brand.Signal else Color.Unspecified)
                    MiniStat("+" + Format.distance(e.vertical), sp.texts.climb, Modifier.weight(1f))
                }
                // Every ride on this lift that day with its measured queue, this one in bold.
                val rides = remember(ins, e) { e.way?.let { app.pistio.core.routing.LiftWaitInfo.dayRides(ins.entries, it.id, sp) }.orEmpty() }
                if (rides.isNotEmpty()) LiftWaitRows(app.pistio.core.routing.LiftWaitInfo(null, null, "", rides),
                    sp.texts.yourRidesOnThisLift, Modifier.padding(top = 10.dp), highlightAt = e.start)
            }
            DayEntryKind.BREAK -> {}
        }
        Text("${Format.time(e.start)} – ${Format.time(e.end)}", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun MiniStat(value: String, label: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    Column(modifier) {
        Text(value, fontFamily = PistioType.Display, style = MaterialTheme.typography.titleMedium,
            color = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurface else color, maxLines = 1)
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun LegendDot(color: Color) = Box(Modifier.size(8.dp).background(color, CircleShape))

/** Altitude as a soft area, speed (optional) as a blue line on top. Plain Canvas, no chart library. */
@Composable
private fun ProfileChart(samples: List<ProfileSample>, showSpeed: Boolean, modifier: Modifier) {
    val altColor = Color(0xFF9AA8B8)
    val speedColor = Look.link
    Canvas(modifier) {
        if (samples.size < 2) return@Canvas
        val t1 = samples.last().seconds.coerceAtLeast(1.0)
        val aMin = samples.minOf { it.altitude }
        val aMax = samples.maxOf { it.altitude }.coerceAtLeast(aMin + 20)
        val vMax = samples.maxOf { it.speed }.coerceAtLeast(5.0)
        fun x(s: ProfileSample) = (s.seconds / t1 * size.width).toFloat()
        fun yAlt(s: ProfileSample) = (size.height - (s.altitude - aMin) / (aMax - aMin) * size.height * 0.9).toFloat()
        fun ySpeed(s: ProfileSample) = (size.height - s.speed / vMax * size.height * 0.92).toFloat()
        val area = Path().apply {
            moveTo(0f, size.height)
            samples.forEach { lineTo(x(it), yAlt(it)) }
            lineTo(size.width, size.height); close()
        }
        drawPath(area, Brush.verticalGradient(listOf(altColor.copy(alpha = 0.55f), altColor.copy(alpha = 0.08f))))
        drawPath(Path().apply { samples.forEachIndexed { i, s -> if (i == 0) moveTo(x(s), yAlt(s)) else lineTo(x(s), yAlt(s)) } },
            altColor, style = Stroke(1.5.dp.toPx()))
        if (showSpeed) {
            drawPath(Path().apply { samples.forEachIndexed { i, s -> if (i == 0) moveTo(x(s), ySpeed(s)) else lineTo(x(s), ySpeed(s)) } },
                speedColor, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** The day's best bits: longest and fastest run, most-skied slope, favourite lift, where the time went, vertical over time. */
@Composable
private fun HighlightsCard(ins: DayInsights, sp: Speech, onOpen: (Int) -> Unit) {
    if (ins.entries.isEmpty()) return
    SectionTitle(sp.texts.highlights, Modifier.padding(top = 16.dp))
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(22.dp))) {
        Column(Modifier.fillMaxWidth().background(Brand.hero, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val label = Color.White.copy(alpha = 0.65f)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HighlightTile(ins.longestRun?.let { Format.distance(it.distance) } ?: "–", sp.texts.longestRun,
                    ins.longestRun?.let { DayInsights.title(it, sp) }, Color.White, label, Modifier.weight(1f)) {
                    ins.longestRun?.let { onOpen(ins.entries.indexOf(it)) }
                }
                HighlightTile(ins.fastestRun?.let { Format.speed(it.topSpeed) } ?: "–", sp.texts.fastestRun,
                    ins.fastestRun?.let { DayInsights.title(it, sp) }, Brand.Teal, label, Modifier.weight(1f)) {
                    ins.fastestRun?.let { onOpen(ins.entries.indexOf(it)) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val slope = ins.mostSkiedSlope
                HighlightTile(slope?.let { "${it.times}×" } ?: "–", sp.texts.mostSkied,
                    slope?.let { sp.shortName(it.way) }, Color.White, label, Modifier.weight(1f)) {}
                val lift = ins.favouriteLift
                HighlightTile(lift?.let { "${it.rides}×" } ?: "–", sp.texts.favouriteLift,
                    lift?.let { sp.shortName(it.way) }, Color.White, label, Modifier.weight(1f)) {}
            }
        }
        Column(Modifier.padding(16.dp)) {
            val split = ins.timeSplit
            val parts = listOf(
                Triple(sp.texts.skiingActivity, split.skiing, Look.link),
                Triple(sp.texts.lifts, split.lifts, Look.pair(Color(DayInsights.LIFT), Color(0xFFD5DCEB))),
                Triple(sp.texts.queues, split.queues, Brand.Signal),
                Triple(sp.texts.breaks, split.breaks, Color(0xFFB0BEC5)),
            )
            Text(sp.texts.whereTheTimeWent, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape)) {
                parts.filter { it.second > 0 }.forEach { (_, v, c) -> Box(Modifier.weight(v.toFloat()).fillMaxHeight().background(c)) }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                parts.forEach { (name, v, c) ->
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LegendDot(c); Spacer(Modifier.width(4.dp))
                            FitText(name.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, minScale = 0.6f)
                        }
                        Text(if (v >= 30) Format.duration(v) else "–", fontFamily = PistioType.Display, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            val profile = remember(ins) { ins.altitudeProfile() }
            if (profile.size > 2) {
                Spacer(Modifier.height(14.dp))
                Text(sp.texts.altitudeThroughTheDay, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                ProfileChart(profile, showSpeed = false, Modifier.fillMaxWidth().height(90.dp))
                Row(Modifier.fillMaxWidth()) {
                    Text(Format.time(ins.points.first().time), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    Text("${Format.altitude(ins.stats.minAltitude)} – ${Format.altitude(ins.stats.maxAltitude)}",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    Text(Format.time(ins.points.last().time), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun HighlightTile(value: String, label: String, name: String?, color: Color, labelColor: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clickable(onClick = { Usage.tap("day_highlight"); onClick() })) {
        Text(value, fontFamily = PistioType.Display, style = MaterialTheme.typography.headlineSmall, color = color, maxLines = 1)
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = labelColor, maxLines = 2)
        name?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Color.White) }
    }
}

@Composable
private fun ImportSheet(vm: AppViewModel, sp: Speech) {
    TrackScreen("import")
    val s by vm.importer.state.collectAsStateWithLifecycle()
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.importer.importUris(uris)
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.importer.importTree(uri)
    }
    Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding()) {
        Text(LogbookWords.importTitle(sp), style = MaterialTheme.typography.titleLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 12.dp)) {
            Button(onClick = { Usage.tap("import_choose_files"); pickFiles.launch(arrayOf("*/*")) }, colors = Look.blueButton()) { Text(LogbookWords.chooseFiles(sp)) }
            OutlinedButton(onClick = { Usage.tap("import_choose_folder"); pickFolder.launch(null) }) { Text(LogbookWords.chooseFolder(sp)) }
        }
        Text(LogbookWords.importHelp(sp),
            style = MaterialTheme.typography.bodySmall)
        if (s.isImporting) {
            Spacer(Modifier.height(12.dp))
            Text(LogbookWords.importing(s.processed, s.total, sp))
            LinearProgressIndicator(progress = { s.processed.toFloat() / maxOf(s.total, 1) }, modifier = Modifier.fillMaxWidth())
        }
        if (s.results.isNotEmpty()) {
            SectionTitle(LogbookWords.imported(s.imported, s.duplicates, s.failed, sp))
            LazyColumn(Modifier.height(240.dp)) {
                items(s.results) { r ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(r.fileName, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        when (r.status) {
                            ImportStatus.IMPORTED -> Text(LogbookWords.days(r.dayCount, sp), color = Look.pair(Color(0xFF2E7D32), Color(0xFF6FD98A)))
                            ImportStatus.DUPLICATE -> Text(LogbookWords.already(sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            ImportStatus.FAILED -> Text(LogbookWords.unreadable(sp), color = Look.failed, maxLines = 2,
                                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
            if (s.failed > 0) TextButton(onClick = { Usage.tap("import_retry_failed"); vm.importer.retryFailed() }) { Text(LogbookWords.retryFailed(sp)) }
        }
        Spacer(Modifier.height(16.dp))
    }
}

