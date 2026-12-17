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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.core.BoundingBox
import app.pistio.core.activity.DaySummary
import app.pistio.core.activity.Logbook
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.TrackSource
import app.pistio.core.importing.ImportStatus
import kotlinx.coroutines.launch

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
                    items(season.days, key = { it.id }) { d -> DayRow(d, Modifier.clickable { openDay = d }) }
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
                Text("${d.stats.runs} runs · ${Format.distance(d.stats.verticalDescent)} vertical" +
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
    var day by remember { mutableStateOf<SkiDay?>(null) }
    LaunchedEffect(summary.id) { day = vm.logbook.day(summary.id) }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(Format.day(summary.start)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = { IconButton(onClick = { vm.logbook.delete(summary.id); onBack() }) { Icon(Icons.Filled.Delete, "Delete day") } },
        )
        val d = day ?: return@Column
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            val lines = d.segments.map { s -> MapItem.Line(d.points.subList(s.startIndex, s.endIndex + 1).map { it.coordinate }, s.kind.color, 6f) }
            SkiMap(vm.map, lines, BoundingBox.enclosing(d.points.map { it.coordinate }), Modifier.fillMaxWidth().height(280.dp))
            SectionTitle("Stats")
            StatsGrid(d.stats)
            if (d.liftQueues.isNotEmpty()) LiftQueuesCard(d.liftQueues, vm.container.speech())
            SectionTitle("Timeline")
            d.segments.forEach { s ->
                Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(s.kind.icon, null, tint = s.kind.color)
                    Spacer(Modifier.width(8.dp))
                    Text(s.kind.label, Modifier.weight(1f))
                    Text("${Format.time(s.start)} · ${Format.duration(s.duration)}", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                }
            }
            d.originalFileName?.let {
                SectionTitle("Imported")
                Text("$it · ${d.points.size} points", style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(24.dp))
        }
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
