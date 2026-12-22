@file:OptIn(ExperimentalMaterial3Api::class)

package app.pistio.android.ui

import app.pistio.android.data.tr
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.Tab
import app.pistio.core.BoundingBox
import app.pistio.core.Time
import app.pistio.core.routing.MeetUpPlan
import app.pistio.core.routing.MeetUpPlanner
import app.pistio.core.routing.Participant
import app.pistio.core.routing.RouteProgress
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private const val ME = "me"
private val palette = listOf(Brand.Teal, Color(0xFF7B1FA2), Color(0xFFEF6C00), Color(0xFF00897B), Color(0xFFD81B60), Color(0xFF3949AB))

/**
 * Smart Meet Up: pick friends and a meeting point (or get one recommended); everyone gets their own
 * ordered slopes/lifts and ETA. [crew]: the group it was opened from (null: Friends), already picked when it opens. The plan refreshes live; the agreed point never moves silently.
 */
@Composable
fun MeetUpScreen(vm: AppViewModel, crew: Set<String>? = null, onBack: (() -> Unit)? = null) {
    TrackScreen("meet_up")
    onBack?.let { androidx.activity.compose.BackHandler(onBack = it) }
    val mapState by vm.mapState.collectAsStateWithLifecycle()
    val friends by vm.friends.friends.collectAsStateWithLifecycle()
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    val selected = remember { mutableStateListOf<String>() }
    var destination by remember { mutableStateOf<String?>(null) } // null = recommend
    var options by remember { mutableStateOf<List<MeetUpPlan>>(emptyList()) }
    var plan by remember { mutableStateOf<MeetUpPlan?>(null) }
    var alerts by remember { mutableStateOf<List<String>>(emptyList()) }
    val map = mapState?.first
    // Whoever is out here with me is picked already; tap someone to leave them out.
    var picked by remember { mutableStateOf(false) }
    LaunchedEffect(friends.isNotEmpty()) {
        if (picked || friends.isEmpty()) return@LaunchedEffect
        picked = true
        selected.addAll(friends.filter { (crew == null || it.id in crew) && !it.isStale() && it.id !in selected }.map { it.id })
    }

    fun participants(): List<Participant> = buildList {
        rec.lastPoint?.let { add(Participant(ME, settings.displayName, it.coordinate, settings.profile, it.time)) }
        friends.filter { it.id in selected }.forEach { add(it.participant()) }
    }
    fun planner() = vm.router?.let { MeetUpPlanner(it, vm.conditions()) }
    fun nameOf(id: String) = if (id == ME) tr("You", "Tu") else friends.firstOrNull { it.id == id }?.name ?: id
    fun colorOf(id: String) = palette[(participants().indexOfFirst { it.id == id }.coerceAtLeast(0)) % palette.size]

    // Live updates: re-plan to the same point, flag material ETA changes and stale positions.
    LaunchedEffect(plan?.meetingNode) {
        while (plan != null) {
            delay(15_000)
            val old = plan ?: break
            val p = planner() ?: continue
            vm.friends.refresh(vm.map)
            val group = participants()
            val new = p.plan(group, old.meetingNode, old.meetingName)
            alerts = buildList {
                new.routes.forEach { (id, r) ->
                    val before = old.routes[id]?.duration ?: return@forEach
                    if (RouteProgress.isMaterialChange(before, r.duration)) {
                        val delta = ((r.duration - before) / 60).roundToInt()
                        add("${nameOf(id)}: ETA ${if (delta > 0) "+" else ""}$delta min")
                    }
                }
                new.unreachable.filter { it in old.routes }.forEach { 
                    add(tr("${nameOf(it)} can no longer reach ${old.meetingName}. Consider a new meeting point.",
                        "${nameOf(it)}: nu mai e drum până la ${old.meetingName}. Mai bine alegeți alt loc."))
                 }
                p.staleParticipants(group).forEach { add(tr("${it.displayName}'s location is out of date (no reception?)", "${it.displayName}: locație veche (n-are semnal?)")) }
            }
            plan = new
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(tr("Meet up", "Ne vedem")) }, navigationIcon = { onBack?.let { b -> androidx.compose.material3.IconButton(onClick = b) { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowBack, tr("Back", "Înapoi")) } } })
        if (map == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(tr("Opens when you're at a ski area.", "Se deschide când ajungi la schi.")) }
            return
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            val current = plan
            if (current == null) {
                SectionTitle(tr("Who's meeting", "Cine vine"))
                Text("${settings.displayName} ${tr("(you)", "(tu)")} · ${settings.ability.label}")
                friends.forEach { f ->
                    Row(Modifier.fillMaxWidth().clickable { if (f.id in selected) selected.remove(f.id) else selected.add(f.id) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (f.id in selected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, null)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(f.name)
                            Text((if (f.isStale()) tr("last seen", "ultima dată la") + " ${Format.time(f.updatedAt)}" else f.activity.label) +
                                (f.currentWay?.let { " · $it" } ?: ""),
                                style = MaterialTheme.typography.bodySmall, color = if (f.isStale()) Color(0xFFEF6C00) else Color.Gray)
                        }
                        Text(f.ability.label, color = Color.Gray)
                    }
                }
                if (vm.friends.isDemo) Text(tr("Demo friends — live sharing needs the Pistio backend.", "Prieteni demo. Pentru locația live e nevoie de serverul Pistio."), style = MaterialTheme.typography.bodySmall)

                SectionTitle(tr("Where", "Unde"))
                var expanded by remember { mutableStateOf(false) }
                ExposedDropdownMenuBox(expanded, { expanded = it }) {
                    OutlinedTextField(
                        value = destination?.let { id -> map.pointsOfInterest.firstOrNull { it.id == id }?.let { vm.container.speech().poiName(it, map) } } ?: tr("Recommend the best spot", "Alege tu cel mai bun loc"),
                        onValueChange = {}, readOnly = true, label = { Text(tr("Meeting point", "Punct de întâlnire")) },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                        modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
                    )
                    ExposedDropdownMenu(expanded, { expanded = false }) {
                        DropdownMenuItem({ Text(tr("Recommend the best spot", "Alege tu cel mai bun loc")) }, { destination = null; expanded = false })
                        map.pointsOfInterest.forEach { poi ->
                            DropdownMenuItem({ Text(vm.container.speech().poiName(poi, map)) }, { destination = poi.id; expanded = false })
                        }
                    }
                }
                Button(
                    onClick = {
                        val p = planner() ?: return@Button
                        alerts = emptyList()
                        val dest = destination
                        if (dest == null) {
                            options = p.recommend(participants())
                            if (options.isEmpty()) alerts = listOf(tr("No meeting point is reachable for everyone right now.", "Acum nu există un loc la care să ajungă toată lumea."))
                        } else map.pointsOfInterest.firstOrNull { it.id == dest }?.let { poi ->
                            plan = p.plan(participants(), poi.nodeId, vm.container.speech().poiName(poi, map))
                        }
                    },
                    enabled = selected.isNotEmpty() && rec.lastPoint != null,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                ) { Text(tr("Plan meet-up", "Planifică întâlnirea")) }
                if (rec.lastPoint == null) Text(tr("Waiting for your GPS position…", "Aștept semnalul GPS…"), style = MaterialTheme.typography.bodySmall)
                alerts.forEach { Text(it, color = Color(0xFFEF6C00)) }
                if (options.isNotEmpty()) {
                    SectionTitle(tr("Suggested meeting points", "Locuri bune de întâlnire"))
                    options.forEach { o ->
                        Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { plan = o; options = emptyList() }) {
                            Column(Modifier.padding(12.dp)) {
                                Text(o.meetingName, style = MaterialTheme.typography.titleSmall)
                                Text(tr("Everyone there in", "Toți acolo în") + " ${Format.duration(o.latestArrival)}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            } else {
                Text(current.meetingName, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 8.dp))
                Text(tr("Everyone there by", "Toți acolo până la") + " ${Format.time(Time.now() + current.latestArrival)}", color = Color.Gray)
                val dest = map.nodes[current.meetingNode]
                SkiMap(map,
                    current.routes.map { (id, r) -> MapItem.Line(r.geometry, colorOf(id)) } + MapItem.Pin(dest, current.meetingName),
                    BoundingBox.enclosing(current.routes.values.flatMap { it.geometry } + dest),
                    Modifier.fillMaxWidth().height(260.dp).padding(vertical = 8.dp))
                alerts.forEach { a ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.NotificationsActive, null, tint = Color(0xFFEF6C00))
                        Spacer(Modifier.width(6.dp)); Text(a, color = Color(0xFFEF6C00))
                    }
                }
                SectionTitle(tr("Routes", "Trasee"))
                var expandedId by remember { mutableStateOf<String?>(null) }
                participants().forEach { p ->
                    val r = current.routes[p.id] ?: return@forEach
                    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { expandedId = if (expandedId == p.id) null else p.id }) {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(10.dp).background(colorOf(p.id), CircleShape))
                                Spacer(Modifier.width(8.dp))
                                Text(p.displayName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                Text("ETA ${Format.time(Time.now() + r.duration)}")
                            }
                            Text(r.summary.ifEmpty { tr("Already there", "Deja acolo") }, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                            if (expandedId == p.id) { Spacer(Modifier.height(8.dp)); RouteSteps(r, vm.map?.ways.orEmpty(), sp = vm.container.speech()) }
                        }
                    }
                }
                current.unreachable.forEach {
                    Text(tr("${nameOf(it)} can't reach this point with open lifts and slopes at their level",
                        "${nameOf(it)}: niciun drum până aici pe pârtiile și instalațiile deschise, la nivelul ales"), color = Color(0xFFD32F2F))
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(vertical = 12.dp)) {
                    current.routes[ME]?.let { mine ->
                        Button(onClick = { vm.follow(mine, current.meetingName); vm.tab.value = Tab.SKI }, Modifier.fillMaxWidth()) {
                            Text(tr("Navigate me there", "Du-mă acolo"))
                        }
                    }
                    OutlinedButton(onClick = {
                        val p = planner() ?: return@OutlinedButton
                        val better = p.recommend(participants()).firstOrNull { it.meetingNode != current.meetingNode }
                        if (better != null && better.latestArrival + 120 < current.latestArrival) {
                            options = listOf(better); plan = null; alerts = emptyList()
                        } else alerts = listOf(tr("${current.meetingName} is still the quickest place for everyone.",
                            "${current.meetingName} e tot cel mai rapid loc pentru toți.")) + alerts
                    }, Modifier.fillMaxWidth()) { Text(tr("Suggest a different meeting point", "Alt punct de întâlnire")) }
                    TextButton(onClick = { plan = null; alerts = emptyList() }, Modifier.fillMaxWidth()) {
                        Text(tr("End meet-up", "Încheie întâlnirea"), color = Color(0xFFD32F2F))
                    }
                }
            }
        }
    }
}
