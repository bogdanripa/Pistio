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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.core.BoundingBox
import app.pistio.core.activity.DayEntry
import app.pistio.core.activity.SpeedBands
import app.pistio.core.activity.DayEntryKind
import app.pistio.core.activity.DayInsights
import app.pistio.core.activity.DaySummary
import app.pistio.core.activity.ProfileSample
import app.pistio.core.activity.StatsCalculator
import app.pistio.core.i18n.Speech
import app.pistio.core.activity.Logbook
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.TrackSource
import app.pistio.core.importing.ImportStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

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
    val exportFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch { message = "Exported ${vm.logbook.exportAll(context, uri)} days as GPX" }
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
    openDay?.let { summary ->
        BackHandler { openDay = null }
        DayDetail(vm, summary, onBack = { openDay = null })
        return
    }

    val life = remember(days) { Logbook.lifetime(days) }
    Column(Modifier.fillMaxSize()) {
        HeroHeader("${days.size} days on snow", "Logbook", trailing = {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More", tint = Color.White) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Import tracks") }, { menu = false; showImport = true })
                    DropdownMenuItem({ Text("Export all as GPX") }, { menu = false; exportFolder.launch(null) })
                    DropdownMenuItem({ Text("Recalculate statistics") }, { menu = false; scope.launch { vm.logbook.recomputeAll(vm.map) } })
                }
            }
        }) {
            if (days.isNotEmpty()) Row(Modifier.padding(top = 14.dp)) {
                val label = Color.White.copy(alpha = 0.6f)
                BigStat(Format.distance(life.verticalDescent), "Vertical", Modifier.weight(1f), Color.White, label)
                BigStat("${life.runs}", "Runs", Modifier.weight(0.7f), Color.White, label)
                BigStat(Format.speed(life.topSpeed), "Top speed", Modifier.weight(1f), Brand.Teal, label)
            }
        }
        message?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.primary) }
        if (days.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("NO SKI DAYS YET", style = MaterialTheme.typography.headlineSmall, color = Brand.Navy)
                    Text("Press Start on the Ski tab, or bring your whole history from Ski Tracks or any GPX app.")
                    Button(onClick = { showImport = true }) { Text("Import past tracks") }
                }
            }
        } else {
            val seasons = remember(days) { Logbook.seasons(days) }
            LazyColumn(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                seasons.forEach { season ->
                    item(key = season.label) {
                        SectionTitle("${season.label} · ${season.days.size} ${if (season.days.size == 1) "day" else "days"} · ${Format.distance(season.totals.verticalDescent)} vertical")
                    }
                    items(season.days, key = { it.id }) { d -> DayRow(d, Modifier.testTag("logbook_day").clickable { openDay = d }) }
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
    if (showImport) ModalBottomSheet(onDismissRequest = { showImport = false }) { ImportSheet(vm) }
}

@Composable
private fun DayRow(d: DaySummary, modifier: Modifier) {
    val date = java.time.Instant.ofEpochMilli((d.start * 1000).toLong()).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    androidx.compose.material3.Card(modifier.fillMaxWidth(), colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color.White)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            // A ticket-stub date: big day number, month underneath.
            Column(Modifier.width(54.dp).background(Brand.hero, androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${date.dayOfMonth}", style = MaterialTheme.typography.headlineSmall, color = Color.White)
                Text(date.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()).uppercase(),
                    style = MaterialTheme.typography.labelSmall, color = Brand.Teal)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(d.name ?: Format.day(d.start), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${d.stats.runs} runs · ${Format.distance(d.stats.downhillDistance)} · ${Format.distance(d.stats.verticalDescent)} vertical" +
                    if (d.queueTime >= 60) " · ${Format.duration(d.queueTime)} in queues" else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (d.source != TrackSource.RECORDED) Text(d.source.name.replace('_', ' '), style = MaterialTheme.typography.labelSmall, color = Brand.Blue)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(Format.speed(d.stats.topSpeed).substringBefore(' '), style = MaterialTheme.typography.headlineSmall, color = Brand.Blue)
                Text("KM/H TOP", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            title = { Text(Format.day(summary.start)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, sp.t("Back", "Înapoi")) } },
            actions = { IconButton(onClick = { vm.logbook.delete(summary.id); onBack() }) { Icon(Icons.Filled.Delete, sp.t("Delete day", "Șterge ziua")) } },
        )
        val d = day ?: return@Column
        val ins = insights
        if (ins == null) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Column
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            // The day's map: tap anywhere on it (or the expand button) for the full-screen map.
            Box(Modifier.fillMaxWidth().height(280.dp).clip(RoundedCornerShape(22.dp))) {
                DayMap(resort, ins, selected, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().clickable { fullscreen = true })
                selected?.let { i -> SelectionChip(ins, i, sp, Modifier.align(Alignment.TopStart).padding(10.dp)) }
                FilledTonalIconButton(onClick = { fullscreen = true }, Modifier.align(Alignment.BottomEnd).padding(10.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = Color.White, contentColor = Brand.Navy)) {
                    Icon(Icons.Filled.Fullscreen, sp.t("Full-screen map", "Hartă pe tot ecranul"))
                }
            }
            if (ins.speedLines.isNotEmpty()) SpeedLegend(ins.speedScale, sp, Modifier.padding(top = 8.dp, start = 4.dp))
            SectionTitle(sp.t("Stats", "Statistici"), Modifier.padding(top = 16.dp))
            StatsGrid(ins.stats)
            HighlightsCard(ins, sp, onOpen = { selected = it })
            if (d.liftQueues.isNotEmpty()) LiftQueuesCard(d.liftQueues, sp)
            SectionTitle(sp.t("Timeline", "Cronologie"), Modifier.padding(top = 16.dp))
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(22.dp)).padding(vertical = 6.dp)) {
                ins.entries.forEachIndexed { i, e ->
                    EntryRow(ins, i, e, sp, selected == i) { selected = if (selected == i) null else i }
                }
            }
            d.originalFileName?.let {
                SectionTitle(sp.t("Imported", "Importat"), Modifier.padding(top = 16.dp))
                Text("$it · ${d.points.size} ${sp.t("points", "puncte")}", style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    val full = insights
    if (fullscreen && full != null) FullScreenDay(resort, full, summary, sp, selected, { selected = it }) { fullscreen = false }
}

/** The track on the resort: runs coloured by speed (yellow → red) with a white edge, lifts dark and dashed; one entry can be picked out. */
@Composable
private fun DayMap(resort: app.pistio.core.map.ResortMap?, ins: DayInsights, selected: Int?, modifier: Modifier) {
    val density = LocalDensity.current.density
    val items = remember(ins, selected) { dayItems(ins, selected, density) }
    val focus = remember(ins, selected) {
        selected?.let { ins.entries.getOrNull(it)?.box } ?: BoundingBox.enclosing(ins.points.map { it.coordinate })
    }
    // The day's runs and lifts: numbers and names from further out, over the track like on the live map.
    val ways = remember(ins) { ins.pieces.mapNotNull { it.way } }
    SkiMap(resort, items, focus, modifier, fadedPistes = true, dayWays = ways)
}

private fun dayItems(ins: DayInsights, picked: Int?, density: Float): List<MapItem> {
    val w = 7f * density
    val dash = floatArrayOf(6f * density, 6f * density)
    // A break has no track of its own: picking one marks the spot and leaves the whole day drawn.
    val selected = picked?.takeIf { ins.entries.getOrNull(it)?.isBreak == false }
    val off = ins.pieces.filter { selected != null && it.entry != selected }
    val styles = mutableListOf<PathStyle>()
    // Everything else steps back when one run or lift is picked.
    off.groupBy { it.color to it.dashed }.forEach { (key, ps) ->
        val (color, dashed) = key
        styles += PathStyle(ps.map { it.path }, Color(color).copy(alpha = 0.22f).toArgb(), if (dashed) w * 0.4f else w * 0.6f, if (dashed) dash else null)
    }
    // The live track's line (TrackStyle.WIDTH, thin like Ski Tracks), a touch wider for one picked run.
    val trackStyle = app.pistio.core.activity.TrackStyle
    val wide = if (selected != null) trackStyle.PICKED.toFloat() else 1f
    // Piece by piece in time order, each whole (its thin light edge, then its speed colours; a lift's white edge, then
    // its dashes): later runs cover the edges of earlier laps. A run without speed lines keeps its slope's colour.
    val shown = ins.units.indices.filter { selected == null || ins.units[it].entry == selected }
    val pieceOf = shown.associate { ins.units[it] to ins.pieces.getOrNull(it) }
    styles += unitStyles(shown.map { ins.units[it] }, density, width = trackStyle.WIDTH.toFloat() * wide,
        liftCable = android.graphics.Color.WHITE,
        liftDash = { u -> Color(pieceOf[u]?.color ?: 0xFF000000).toArgb() },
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
        Text(sp.t("Speed", "Viteză"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            Text(DayInsights.title(e, sp), style = MaterialTheme.typography.titleSmall, color = Brand.Navy, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(DayInsights.subtitle(e, sp), style = MaterialTheme.typography.bodySmall, color = Color(0xFF4B5563), maxLines = 1)
        }
    }
}

/** Full-screen map with the day's timeline in a drawer: a peek, and dragged up most of the screen. */
@Composable
private fun FullScreenDay(resort: app.pistio.core.map.ResortMap?, ins: DayInsights, summary: DaySummary, sp: Speech, selected: Int?,
                          onSelect: (Int?) -> Unit, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val sheet = rememberBottomSheetScaffoldState()
        val screen = LocalConfiguration.current.screenHeightDp.dp
        BottomSheetScaffold(
            scaffoldState = sheet,
            sheetPeekHeight = 190.dp,
            sheetContainerColor = MaterialTheme.colorScheme.surface,
            sheetContent = {
                Column(Modifier.fillMaxWidth().height(screen * 0.72f).navigationBarsPadding()) {
                    Column(Modifier.padding(horizontal = 20.dp)) {
                        Text(Format.day(summary.start).uppercase(), fontFamily = PistioType.Display, style = MaterialTheme.typography.titleLarge, color = Brand.Navy)
                        Text("${ins.stats.runs} ${sp.t("runs", "coborâri")} · ${Format.distance(ins.stats.downhillDistance)} ${sp.t("skied", "schiat")} · ${Format.distance(ins.stats.verticalDescent)} ${sp.t("vertical", "diferență de nivel")} · " +
                            "${ins.stats.liftRides} ${sp.t("lifts", "urcări")}", style = MaterialTheme.typography.bodySmall,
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
                Row(Modifier.statusBarsPadding().padding(12.dp).fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    FilledTonalIconButton(onClick = onClose,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = Color.White, contentColor = Brand.Navy)) {
                        Icon(Icons.Filled.Close, sp.t("Close map", "Închide harta"))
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
    Box(Modifier.size(size).background(bg, RoundedCornerShape(size * 0.3f)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(size * 0.62f))
    }
}

/** A timeline row named after its slope or lift; tapped, it shows it on the map and opens its numbers. */
@Composable
private fun EntryRow(ins: DayInsights, i: Int, e: DayEntry, sp: Speech, selected: Boolean, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(if (selected) Brand.Blue.copy(alpha = 0.08f) else Color.Transparent).clickable(onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            EntryBadge(e, 34.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(DayInsights.title(e, sp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                    color = if (e.isBreak) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(DayInsights.subtitle(e, sp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                if (e.slopes.size > 1) Text(DayInsights.route(e, sp), style = MaterialTheme.typography.bodySmall, color = Brand.Blue,
                    modifier = Modifier.padding(bottom = 8.dp))
                Row {
                    MiniStat(Format.distance(e.distance), sp.t("Distance", "Distanță"), Modifier.weight(1f))
                    MiniStat(Format.distance(e.vertical), sp.t("Vertical", "Diferență"), Modifier.weight(1f))
                    MiniStat(Format.duration(e.movingTime), sp.t("Skiing", "Pe schiuri"), Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row {
                    MiniStat(Format.speed(e.topSpeed), sp.t("Top", "Maximă"), Modifier.weight(1f), Brand.Blue)
                    MiniStat(Format.speed(e.averageSpeed), sp.t("Typical", "Tipică"), Modifier.weight(1f))
                    MiniStat(if (e.pause >= 30) Format.duration(e.pause) else "–", sp.t("Stopped", "Oprit"), Modifier.weight(1f))
                }
                val profile = remember(e) { ins.profile(e) }
                if (profile.size > 2) {
                    Spacer(Modifier.height(10.dp))
                    ProfileChart(profile, showSpeed = true, Modifier.fillMaxWidth().height(110.dp))
                    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        LegendDot(Brand.Blue); Text(sp.t(" Speed  ", " Viteză  "), style = MaterialTheme.typography.labelSmall)
                        LegendDot(Color(0xFF9AA8B8)); Text(sp.t(" Altitude", " Altitudine"), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            DayEntryKind.LIFT -> Row {
                MiniStat(Format.duration(e.movingTime), sp.t("Ride", "Urcare"), Modifier.weight(1f))
                MiniStat(if (e.wait >= 30) Format.duration(e.wait) else sp.t("None", "Deloc"), sp.t("Queue", "Coadă"), Modifier.weight(1f),
                    if (e.wait >= 300) Brand.Signal else Color.Unspecified)
                MiniStat("+" + Format.distance(e.vertical), sp.t("Climb", "Diferență"), Modifier.weight(1f))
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
                Brand.Blue, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** The day's best bits: longest and fastest run, most-skied slope, favourite lift, where the time went, vertical over time. */
@Composable
private fun HighlightsCard(ins: DayInsights, sp: Speech, onOpen: (Int) -> Unit) {
    if (ins.entries.isEmpty()) return
    SectionTitle(sp.t("Highlights", "Repere"), Modifier.padding(top = 16.dp))
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(22.dp))) {
        Column(Modifier.fillMaxWidth().background(Brand.hero, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val label = Color.White.copy(alpha = 0.65f)
            Row {
                HighlightTile(ins.longestRun?.let { Format.distance(it.distance) } ?: "–", sp.t("Longest run", "Cea mai lungă"),
                    ins.longestRun?.let { DayInsights.title(it, sp) }, Color.White, label, Modifier.weight(1f)) {
                    ins.longestRun?.let { onOpen(ins.entries.indexOf(it)) }
                }
                HighlightTile(ins.fastestRun?.let { Format.speed(it.topSpeed) } ?: "–", sp.t("Fastest run", "Cea mai rapidă"),
                    ins.fastestRun?.let { DayInsights.title(it, sp) }, Brand.Teal, label, Modifier.weight(1f)) {
                    ins.fastestRun?.let { onOpen(ins.entries.indexOf(it)) }
                }
            }
            Row {
                val slope = ins.mostSkiedSlope
                HighlightTile(slope?.let { "${it.times}×" } ?: "–", sp.t("Most skied", "Cea mai schiată"),
                    slope?.let { sp.shortName(it.way) }, Color.White, label, Modifier.weight(1f)) {}
                val lift = ins.favouriteLift
                HighlightTile(lift?.let { "${it.rides}×" } ?: "–", sp.t("Favourite lift", "Liftul preferat"),
                    lift?.let { sp.shortName(it.way) }, Color.White, label, Modifier.weight(1f)) {}
            }
        }
        Column(Modifier.padding(16.dp)) {
            val split = ins.timeSplit
            val parts = listOf(
                Triple(sp.t("Skiing", "Schi"), split.skiing, Brand.Blue),
                Triple(sp.t("Lifts", "Lifturi"), split.lifts, Color(DayInsights.LIFT)),
                Triple(sp.t("Queues", "Cozi"), split.queues, Brand.Signal),
                Triple(sp.t("Breaks", "Pauze"), split.breaks, Color(0xFFB0BEC5)),
            )
            Text(sp.t("Where the time went", "Unde a mers timpul"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape)) {
                parts.filter { it.second > 0 }.forEach { (_, v, c) -> Box(Modifier.weight(v.toFloat()).fillMaxHeight().background(c)) }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                parts.forEach { (name, v, c) ->
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LegendDot(c); Spacer(Modifier.width(4.dp))
                            Text(name.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        Text(if (v >= 30) Format.duration(v) else "–", fontFamily = PistioType.Display, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            val profile = remember(ins) { ins.altitudeProfile() }
            if (profile.size > 2) {
                Spacer(Modifier.height(14.dp))
                Text(sp.t("Altitude through the day", "Altitudinea de-a lungul zilei"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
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
    Column(modifier.clickable(onClick = onClick)) {
        Text(value, fontFamily = PistioType.Display, style = MaterialTheme.typography.headlineSmall, color = color, maxLines = 1)
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = labelColor, maxLines = 1)
        name?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
private fun ImportSheet(vm: AppViewModel) {
    val s by vm.importer.state.collectAsStateWithLifecycle()
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.importer.importUris(uris)
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.importer.importTree(uri)
    }
    Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding()) {
        Text("Import history", style = MaterialTheme.typography.titleLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 12.dp)) {
            Button(onClick = { pickFiles.launch(arrayOf("*/*")) }) { Text("Choose files") }
            OutlinedButton(onClick = { pickFolder.launch(null) }) { Text("Choose a folder") }
        }
        Text("Supports Ski Tracks .skiz files and timestamped .gpx files — hundreds at once. Original dates and tracks " +
            "are kept; re-importing the same files is safe. From Ski Tracks, export your backup, unzip it, then choose the folder.",
            style = MaterialTheme.typography.bodySmall)
        if (s.isImporting) {
            Spacer(Modifier.height(12.dp))
            Text("Importing ${s.processed} of ${s.total}…")
            LinearProgressIndicator(progress = { s.processed.toFloat() / maxOf(s.total, 1) }, modifier = Modifier.fillMaxWidth())
        }
        if (s.results.isNotEmpty()) {
            SectionTitle("${s.imported} days imported · ${s.duplicates} duplicates · ${s.failed} failed")
            LazyColumn(Modifier.height(240.dp)) {
                items(s.results) { r ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(r.fileName, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        when (r.status) {
                            ImportStatus.IMPORTED -> Text("${r.dayCount} day(s)", color = Color(0xFF2E7D32))
                            ImportStatus.DUPLICATE -> Text("Already imported", color = Color.Gray)
                            ImportStatus.FAILED -> Text(r.message ?: "Failed", color = Color(0xFFD32F2F), maxLines = 2,
                                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
            if (s.failed > 0) TextButton(onClick = { vm.importer.retryFailed() }) { Text("Retry failed files") }
        }
        SectionTitle("Map improvements")
        ToggleRow("Help improve the map with my tracks", settings.contributeTraces) { v -> vm.settings.update { it.copy(contributeTraces = v) } }
        Text("Optional. Aggregated, de-identified traces help find unmapped slopes and connections. Old tracks are never used " +
            "to decide what is open or safe today. You can turn this off at any time.", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(16.dp))
    }
}

/**
 * The day's lift queues: a dark lift-ticket header with the totals, then one bar per ride, coloured from
 * walk-on green to long-wait red, scaled to the longest wait of the day.
 */
@Composable
private fun LiftQueuesCard(queues: List<app.pistio.core.activity.LiftQueue>, sp: app.pistio.core.i18n.Speech) {
    val totals = remember(queues) { app.pistio.core.activity.QueueTotals.of(queues) }
    SectionTitle(sp.t("Lift queues", "Cozi la lift"))
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, androidx.compose.foundation.shape.RoundedCornerShape(22.dp))) {
        Row(Modifier.fillMaxWidth().background(Brand.hero, androidx.compose.foundation.shape.RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
            .padding(horizontal = 18.dp, vertical = 14.dp)) {
            val label = Color.White.copy(alpha = 0.65f)
            BigStat(Format.duration(totals.total), sp.t("Queuing", "La coadă"), Modifier.weight(1f), Color.White, label)
            BigStat(totals.longest?.let { app.pistio.core.community.LiveReportStyle.wait(it.wait, sp) } ?: "–", sp.t("Longest", "Cea mai lungă"),
                Modifier.weight(1f), totals.longest?.level?.color ?: Color.White, label)
            BigStat("${totals.queued}/${totals.rides}", sp.t("Rides with a wait", "Cu așteptare"), Modifier.weight(1f), Color.White, label)
        }
        val longest = (totals.longest?.wait ?: 0.0).coerceAtLeast(60.0)
        Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            queues.forEach { q ->
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(q.liftName, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(Format.time(q.boardedAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(10.dp))
                        Text(app.pistio.core.community.LiveReportStyle.wait(q.wait, sp).uppercase(), style = MaterialTheme.typography.titleMedium,
                            fontFamily = PistioType.Display, color = MaterialTheme.colorScheme.onSurface)
                    }
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.fillMaxWidth().height(8.dp).background(MaterialTheme.colorScheme.surfaceVariant, androidx.compose.foundation.shape.CircleShape)) {
                        Box(Modifier.fillMaxWidth((q.wait / longest).toFloat().coerceIn(0.04f, 1f)).height(8.dp)
                            .background(q.level.color, androidx.compose.foundation.shape.CircleShape))
                    }
                }
            }
            Text(sp.t("Measured from your track: from slowing down near the bottom station until the ride started. " +
                "Shared as live queue times with skiers at the resort.",
                "Măsurat din traseul tău: de când ai încetinit lângă stația de jos până a pornit urcarea. " +
                "Trimis ca timp de așteptare live pentru schiorii din stațiune."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
