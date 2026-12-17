@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.pistio.android.ui

import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.core.community.ContributionKind
import app.pistio.core.map.MapWay
import app.pistio.core.map.PisteDifficulty

/**
 * Waze-style contributions: quick condition reports, "what is this called?" prompts for unnamed
 * slopes/lifts nearby (only while stopped), corrections, and a confirm/dispute queue.
 */
@Composable
fun ContributeScreen(vm: AppViewModel, onBack: (() -> Unit)? = null) {
    onBack?.let { androidx.activity.compose.BackHandler(onBack = it) }
    val mapState by vm.mapState.collectAsStateWithLifecycle()
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    @Suppress("UNUSED_VARIABLE") val all by vm.contributions.all.collectAsStateWithLifecycle()
    var correcting by remember { mutableStateOf<MapWay?>(null) }
    var picking by remember { mutableStateOf(false) }
    var thanks by remember { mutableStateOf<String?>(null) }
    val map = mapState?.first

    fun submit(kind: ContributionKind, way: MapWay?, value: String) {
        vm.submit(kind, way, value)
        thanks = "Thanks! Others nearby will be asked to confirm."
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Improve the map") }, navigationIcon = { onBack?.let { b -> androidx.compose.material3.IconButton(onClick = b) { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowBack, "Back") } } })
        if (map == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Choose a ski area on the Ski tab.") }
            return
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            thanks?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

            // Prompt only when stationary next to an unnamed feature.
            val p = rec.lastPoint
            val unnamed = p?.takeIf { (it.speed ?: 0.0) < 1.5 }?.let { map.nearestWay(it.coordinate, 40.0) }?.takeIf { !it.isNamed }
            unnamed?.let { way ->
                var value by remember(way.id) { mutableStateOf("") }
                Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text(if (way.isLift) "What is this lift called?" else "Which slope is this?", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth(),
                            placeholder = { Text(if (way.isLift) "Lift name, e.g. Fortini" else "Slope number or name, e.g. 53") })
                        Button(onClick = { submit(ContributionKind.NAME, way, value.trim()); value = "" }, enabled = value.isNotBlank()) { Text("Send") }
                        Text("You're next to an unnamed ${way.kindLabel}. Only answer while stopped.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            val here = p?.let { map.nearestWay(it.coordinate, 60.0) }
            SectionTitle(here?.let { "Report on ${it.displayName}" } ?: "Report a condition here")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ContributionKind.quickReports.forEach { k ->
                    OutlinedButton(onClick = { submit(k, here, if (k == ContributionKind.LONG_QUEUE) "15 min" else "") }, enabled = p != null) { Text(k.label) }
                }
            }
            Text("Reports expire automatically. Official resort closures always take priority.", style = MaterialTheme.typography.bodySmall)

            val pending = vm.contributions.pending(map.id)
            if (pending.isNotEmpty()) {
                SectionTitle("Needs confirmation")
                pending.forEach { c ->
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Text("${c.kind.label}: ${c.value.ifEmpty { "reported" }}", style = MaterialTheme.typography.titleSmall)
                        Text("${c.wayId?.let { map.ways[it]?.displayName } ?: "Location"} · ${Format.time(c.createdAt)} · ${c.confirmations.size} confirmed",
                            style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = { vm.contributions.confirm(c.id, vm.userId) }, enabled = vm.userId !in c.confirmations) { Text("Confirm") }
                            TextButton(onClick = { vm.contributions.dispute(c.id, vm.userId) }, enabled = vm.userId !in c.disputes) { Text("Wrong") }
                            if (settings.moderatorMode) {
                                TextButton(onClick = { vm.contributions.moderate(c.id, true) }) { Text("Approve", color = Color(0xFF2E7D32)) }
                                TextButton(onClick = { vm.contributions.moderate(c.id, false) }) { Text("Reject", color = Color(0xFFD32F2F)) }
                            }
                        }
                    }
                    HorizontalDivider()
                }
            }
            val active = vm.contributions.activeReports(map.id)
            if (active.isNotEmpty()) {
                SectionTitle("Active reports")
                active.forEach { c -> Text("${c.kind.label} · ${c.wayId?.let { map.ways[it]?.displayName } ?: Format.time(c.createdAt)}") }
            }

            SectionTitle("Corrections")
            OutlinedButton(onClick = { picking = true }) { Text("Correct a slope or lift") }
            Text("Names, numbers and difficulty change the map after independent confirmations (or moderator review). " +
                "New paths are never added to routing until validated. ${(map.namedCoverage * 100).toInt()}% of this area is named.",
                style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(24.dp))
        }
    }

    if (picking) ModalBottomSheet(onDismissRequest = { picking = false }) {
        var q by remember { mutableStateOf("") }
        Column(Modifier.padding(horizontal = 16.dp)) {
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search") }, singleLine = true)
            LazyColumn(Modifier.navigationBarsPadding()) {
                items(map?.search(q).orEmpty(), key = { it.id }) { way ->
                    WayRow(way, Modifier.fillMaxWidth().clickable { picking = false; correcting = way })
                }
            }
        }
    }
    correcting?.let { way ->
        ModalBottomSheet(onDismissRequest = { correcting = null }) {
            CorrectionForm(way) { kind, value -> submit(kind, way, value); correcting = null }
        }
    }
}

@Composable
internal fun CorrectionForm(way: MapWay, onSubmit: (ContributionKind, String) -> Unit) {
    var kind by remember { mutableStateOf(ContributionKind.NAME) }
    var value by remember { mutableStateOf("") }
    var difficulty by remember { mutableStateOf(PisteDifficulty.INTERMEDIATE) }
    Column(Modifier.padding(16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        WayRow(way)
        Text("What's wrong?")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val kinds = buildList {
                add(ContributionKind.NAME); add(ContributionKind.NUMBER)
                if (!way.isLift) add(ContributionKind.DIFFICULTY)
                add(ContributionKind.LANDMARK)
            }
            kinds.forEach { k -> FilterChip(kind == k, { kind = k }, { Text(k.label) }) }
        }
        if (kind == ContributionKind.DIFFICULTY) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PisteDifficulty.entries.forEach { d -> FilterChip(difficulty == d, { difficulty = d }, { Text(d.colorName) }) }
            }
        } else {
            OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth(),
                label = { Text(when (kind) {
                    ContributionKind.NUMBER -> "Official number"
                    ContributionKind.LANDMARK -> if (way.isLift) "e.g. the blue bubble" else "e.g. the red hut at the start"
                    else -> "Correct name"
                }) },
                supportingText = if (kind == ContributionKind.LANDMARK) {
                    { Text("Voice guidance says this, so skiers pick the right lift or slope.") }
                } else null)
        }
        Button(
            onClick = { onSubmit(kind, if (kind == ContributionKind.DIFFICULTY) difficulty.osmValue else value.trim()) },
            enabled = kind == ContributionKind.DIFFICULTY || value.isNotBlank(),
        ) { Text("Send") }
    }
}
