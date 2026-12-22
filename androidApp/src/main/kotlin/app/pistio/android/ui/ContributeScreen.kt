@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.pistio.android.ui

import app.pistio.android.data.tr
import app.pistio.android.data.AppLanguage
import app.pistio.core.i18n.Speech
import androidx.compose.foundation.border
import androidx.compose.material3.FilledTonalButton
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.ui.unit.sp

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
    TrackScreen("contribute")
    onBack?.let { androidx.activity.compose.BackHandler(onBack = it) }
    val mapState by vm.mapState.collectAsStateWithLifecycle()
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    @Suppress("UNUSED_VARIABLE") val all by vm.contributions.all.collectAsStateWithLifecycle()
    var correcting by remember { mutableStateOf<MapWay?>(null) }
    var picking by remember { mutableStateOf(false) }
    var thanks by remember { mutableStateOf<String?>(null) }
    val map = mapState?.first
    val sp = vm.container.speech()
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    fun submit(kind: ContributionKind, way: MapWay?, value: String) {
        vm.submit(kind, way, value)
        thanks = sp.t("Thanks! Others nearby will be asked to confirm.", "Mulțumim! Alți schiori din zonă vor confirma.")
    }

    Column(Modifier.fillMaxSize().background(Brand.Powder).systemBarsPadding().verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Header: kicker, title, where you are, close.
        val p = rec.lastPoint
        val pinned = remember(map, p?.coordinate) { if (map != null && p != null) app.pistio.core.community.LiveReports.pin(map, p.coordinate) else null }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(sp.t("Contribute", "Contribuie").uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                    color = Brand.Blue, letterSpacing = 1.5.sp)
                Text(sp.t("What's it like here?", "Cum e aici?").uppercase(), style = MaterialTheme.typography.headlineMedium, color = ink)
                if (map != null) NearLine(p != null, pinned, sp)
            }
            onBack?.let { b ->
                androidx.compose.material3.IconButton(onClick = b, Modifier.background(Color.White, CircleShape)) {
                    androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Close, sp.t("Close", "Închide"), tint = ink)
                }
            }
        }
        if (map == null) {
            Text(sp.t("Opens when you're at a ski area.", "Se deschide când ești într-o zonă de schi."), color = muted)
            return@Column
        }
        thanks?.let { Text(it, color = Brand.Blue, fontWeight = FontWeight.SemiBold) }

        // Hero prompt: only when stopped next to something unnamed.
        val unnamed = p?.takeIf { (it.speed ?: 0.0) < 1.5 }?.let { map.nearestWay(it.coordinate, 40.0) }?.takeIf { !it.isNamed }
        unnamed?.let { way ->
            var value by remember(way.id) { mutableStateOf("") }
            Column(Modifier.fillMaxWidth().background(Brand.hero, RoundedCornerShape(22.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(sp.t("You can help", "Poți ajuta").uppercase(), style = MaterialTheme.typography.labelMedium, color = Brand.Teal,
                    fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                Text(if (way.isLift) sp.t("What is this lift called?", "Cum se numește instalația?") else sp.t("Which slope is this?", "Ce pârtie e asta?"),
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White)
                OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text(if (way.isLift) sp.t("e.g. Fortini", "ex. Fortini") else sp.t("e.g. 53 or Canalone", "ex. 53 sau Canalone")) },
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White))
                Button(onClick = { submit(ContributionKind.NAME, way, value.trim()); value = "" }, enabled = value.isNotBlank(),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Brand.Night)) {
                    Text(sp.t("Send", "Trimite"), fontWeight = FontWeight.Bold)
                }
            }
        }

        ReportTiles(vm, pinned, sp)
        NearbyReports(vm, sp, sp.t("Live on the mountain", "Live pe munte"))

        val pending = vm.contributions.pending(map.id)
        if (pending.isNotEmpty()) {
            SectionTitle(sp.t("Needs a second look", "Mai trebuie verificat"))
            pending.forEach { c ->
                val way = c.wayId?.let { map.ways[it] }
                Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(18.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${c.kind.label(sp)}: ${c.value.ifEmpty { sp.t("reported", "raportat") }}", style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold, color = ink)
                            Text("${Format.time(c.createdAt)} · " + sp.t("${c.confirmations.size} confirmed", "${c.confirmations.size} confirmări"),
                                style = MaterialTheme.typography.bodySmall, color = muted)
                        }
                        way?.let { WayBadge(it, sp) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { vm.contributions.confirm(c.id, vm.userId) }, enabled = vm.userId !in c.confirmations) {
                            Text(sp.t("Right", "Corect"))
                        }
                        OutlinedButton(onClick = { vm.contributions.dispute(c.id, vm.userId) }, enabled = vm.userId !in c.disputes) {
                            Text(sp.t("Wrong", "Greșit"))
                        }
                    }
                }
            }
        }

        // Secondary: fix the map itself.
        Row(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(18.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
            .clickable(role = androidx.compose.ui.semantics.Role.Button) { picking = true }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).background(Brand.Blue.copy(alpha = 0.12f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Edit, null, tint = Brand.Blue)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(sp.t("Correct a slope or lift", "Corectează o pârtie sau instalație"), style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold, color = ink)
                Text(sp.t("Name, number or colour", "Nume, număr sau culoare"), style = MaterialTheme.typography.bodySmall, color = muted)
            }
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = muted)
        }
        Text(sp.t("Reports expire on their own; we check map fixes before the map changes for everyone.",
            "Rapoartele expiră singure; verificăm corecturile înainte să schimbăm harta pentru toți."),
            style = MaterialTheme.typography.bodySmall, color = muted)
        Spacer(Modifier.height(24.dp))
    }

    if (picking) ModalBottomSheet(onDismissRequest = { picking = false }) {
        var q by remember { mutableStateOf("") }
        Column(Modifier.padding(horizontal = 16.dp)) {
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text(tr("Search", "Caută")) }, singleLine = true)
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
        Text(tr("What's wrong?", "Ce e greșit?"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val kinds = buildList {
                add(ContributionKind.NAME); add(ContributionKind.NUMBER)
                if (!way.isLift) add(ContributionKind.DIFFICULTY)
                add(ContributionKind.LANDMARK)
            }
            kinds.forEach { k -> FilterChip(kind == k, { kind = k }, { Text(k.label(AppLanguage.speech)) }) }
        }
        if (kind == ContributionKind.DIFFICULTY) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PisteDifficulty.entries.forEach { d -> FilterChip(difficulty == d, { difficulty = d }, { Text(tr(d.colorName, Speech.roColour(d))) }) }
            }
        } else {
            OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth(),
                label = { Text(when (kind) {
                    ContributionKind.NUMBER -> tr("Official number", "Numărul oficial")
                    ContributionKind.LANDMARK -> if (way.isLift) tr("e.g. the blue bubble", "ex. cel cu cupolă albastră") else tr("e.g. the red hut at the start", "ex. cabana roșie de la start")
                    else -> tr("Correct name", "Numele corect")
                }) },
                supportingText = if (kind == ContributionKind.LANDMARK) {
                    { Text(tr("Voice guidance says this, so skiers pick the right lift or slope.", "Vocea spune asta, ca toți să nimerească instalația sau pârtia.")) }
                } else null)
        }
        Button(
            onClick = { onSubmit(kind, if (kind == ContributionKind.DIFFICULTY) difficulty.osmValue else value.trim()) },
            enabled = kind == ContributionKind.DIFFICULTY || value.isNotBlank(),
        ) { Text(tr("Send", "Trimite")) }
    }
}
