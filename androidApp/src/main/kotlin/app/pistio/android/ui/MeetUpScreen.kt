@file:OptIn(ExperimentalMaterial3Api::class)

package app.pistio.android.ui

import app.pistio.android.Usage
import app.pistio.android.data.texts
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.Tab
import app.pistio.core.BoundingBox
import app.pistio.core.Time
import app.pistio.core.community.closedToday
import app.pistio.core.routing.MeetUpPlan
import app.pistio.core.routing.MeetUpPlanner
import app.pistio.core.routing.Participant
import app.pistio.core.routing.RouteProgress
import app.pistio.core.social.MeetUpPerson
import app.pistio.core.social.MeetUps
import app.pistio.core.social.SkiGroup
import app.pistio.core.social.SkiMode
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private const val ME = "me"
private fun personColor(index: Int) = Color(app.pistio.core.map.PisteMapStyle.personColor(index).toInt())

/**
 * Smart Meet Up: pick friends and a meeting point (or get one recommended); everyone gets their own
 * ordered slopes/lifts and ETA, and once I tap "Guide everyone there" each phone guides its own skier. Opened during a
 * meet-up, it shows that one: who's where and who can't make it. [group]: the one it was opened from (null: Friends), already picked when it opens; its chat gets the place too. The plan refreshes live; the agreed point never moves silently.
 */
@Composable
fun MeetUpScreen(vm: AppViewModel, group: SkiGroup? = null, onBack: (() -> Unit)? = null) {
    TrackScreen("meet_up")
    onBack?.let { androidx.activity.compose.BackHandler(onBack = it) }
    val mapState by vm.mapState.collectAsStateWithLifecycle()
    val live by vm.friends.friends.collectAsStateWithLifecycle()
    // Sharing turned off: no place to route from here, but their own phone can still guide them.
    val friends = remember(live) { live.filter { !it.sharingPaused } }
    val hidden = remember(live) { live.filter { it.sharingPaused } }
    val crew = remember(group) { group?.memberIds?.toSet() }
    val graph by vm.social.graph.collectAsStateWithLifecycle()
    val mode by vm.social.mode.collectAsStateWithLifecycle()
    val meetUps = vm.container.meetUps
    val meeting by meetUps.view.collectAsStateWithLifecycle()
    val active = meeting.active?.takeIf { it.isLive(Time.now()) }
    val guided by vm.navigator.active.collectAsStateWithLifecycle()
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    val selected = remember { mutableStateListOf<String>() }
    var destination by remember { mutableStateOf<String?>(null) } // null = recommend
    var options by remember { mutableStateOf<List<MeetUpPlan>>(emptyList()) }
    var plan by remember { mutableStateOf<MeetUpPlan?>(null) }
    var alerts by remember { mutableStateOf<List<String>>(emptyList()) }
    /** The plan on screen is the meet-up everyone has; null: one I'm still choosing. */
    var shownId by remember { mutableStateOf<String?>(null) }
    val map = mapState?.first
    // Whoever is out here with me is picked already; tap someone to leave them out.
    var picked by remember { mutableStateOf(false) }
    LaunchedEffect(friends.isNotEmpty()) {
        if (picked || friends.isEmpty() || active != null) return@LaunchedEffect
        picked = true
        selected.addAll(friends.filter { (crew == null || it.id in crew) && !it.isStale() && it.id !in selected }.map { it.id })
    }

    fun participants(): List<Participant> = buildList {
        rec.lastPoint?.let { add(Participant(ME, settings.displayName, it.coordinate, settings.profile, it.time)) }
        friends.filter { it.id in selected }.forEach { add(it.participant()) }
    }
    fun planner() = vm.router?.let { MeetUpPlanner(it, vm.conditions()) }
    fun nameOf(id: String) = if (id == ME) texts.you else friends.firstOrNull { it.id == id }?.name ?: id
    fun colorOf(id: String) = personColor(participants().indexOfFirst { it.id == id }.coerceAtLeast(0))

    // The meet-up that's on: its place and its people. Over, or called off: back to planning.
    LaunchedEffect(active?.id, map, plan == null, options.isEmpty()) {
        if (active == null) { if (shownId != null) { shownId = null; plan = null }; return@LaunchedEffect }
        if (plan != null || options.isNotEmpty()) return@LaunchedEffect
        val node = map?.nearestNode(active.destination.coordinate) ?: return@LaunchedEffect
        picked = true
        selected.clear(); selected.addAll(active.people.filter { it.status != MeetUps.DECLINED }.map { it.id })
        plan = planner()?.plan(participants(), node, meetUps.place(active))
        shownId = active.id
    }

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
                    add(texts.canNoLongerReachConsider(nameOf = nameOf(it), meetingName = old.meetingName))
                 }
                p.staleParticipants(group).forEach { add(texts.sLocationIsOutOf(it.displayName)) }
            }
            plan = new
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(texts.meetUp) }, navigationIcon = { onBack?.let { b -> androidx.compose.material3.IconButton(onClick = { Usage.tap("meet_up_back"); b() }) { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowBack, texts.back) } } })
        if (map == null) {
            EmptyPage(texts.noSkiAreaLoaded, texts.opensWhenYoureAtA, Modifier.fillMaxSize())
            return
        }
        // A plan picked from the end of the list starts at its top: the place first, then the button that sends it.
        val scroll = rememberScrollState()
        LaunchedEffect(plan?.meetingNode) { scroll.scrollTo(0) }
        Column(Modifier.verticalScroll(scroll).padding(horizontal = 16.dp)) {
            val current = plan
            if (current == null) {
                SectionTitle(texts.whosMeeting)
                Text("${settings.displayName} ${texts.you2} · ${settings.ability.label}")
                friends.forEach { f ->
                    Row(Modifier.fillMaxWidth().clickable { Usage.tap("meet_up_friend", mapOf("on" to (f.id !in selected))); if (f.id in selected) selected.remove(f.id) else selected.add(f.id) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (f.id in selected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, null)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(f.name)
                            Text((if (f.isStale()) texts.lastSeenAt + " ${Format.time(f.updatedAt)}" else f.activity.label) +
                                (f.currentWay?.let { " · " + app.pistio.core.social.FriendCard.wayWords(it, vm.container.speech()) } ?: ""),
                                style = MaterialTheme.typography.bodySmall, color = if (f.isStale()) Color(0xFFEF6C00) else Look.grey)
                        }
                        Text(f.ability.label, color = Look.grey)
                    }
                }
                hidden.forEach { f ->
                    Row(Modifier.fillMaxWidth().clickable { Usage.tap("meet_up_friend", mapOf("on" to (f.id !in selected), "hidden" to true)); if (f.id in selected) selected.remove(f.id) else selected.add(f.id) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (f.id in selected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, null)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(f.name)
                            Text(texts.locationOffStillGuided, style = MaterialTheme.typography.bodySmall, color = Look.grey)
                        }
                    }
                }
                if (vm.friends.isDemo) Text(texts.demoFriendsLiveSharingNeeds, style = MaterialTheme.typography.bodySmall)

                SectionTitle(texts.whereLabel)
                var expanded by remember { mutableStateOf(false) }
                ExposedDropdownMenuBox(expanded, { expanded = it }) {
                    OutlinedTextField(
                        value = destination?.let { id -> map.pointsOfInterest.firstOrNull { it.id == id }?.let { vm.container.speech().poiName(it, map) } } ?: texts.recommendTheBestSpot,
                        onValueChange = {}, readOnly = true, label = { Text(texts.meetingPoint) },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                        modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
                    )
                    ExposedDropdownMenu(expanded, { expanded = false }, border = Look.menuEdge) {
                        DropdownMenuItem({ Text(texts.recommendTheBestSpot) }, { Usage.tap("meet_up_point", mapOf("poi" to null)); destination = null; expanded = false })
                        map.pointsOfInterest.forEach { poi ->
                            DropdownMenuItem({ Text(vm.container.speech().poiName(poi, map)) }, { Usage.tap("meet_up_point", mapOf("poi" to poi.id)); destination = poi.id; expanded = false })
                        }
                    }
                }
                Button(
                    colors = Look.blueButton(),
                    onClick = {
                        Usage.tap("meet_up_plan", mapOf("friends" to selected.size))
                        val p = planner() ?: return@Button
                        alerts = emptyList()
                        val dest = destination
                        if (dest == null) {
                            options = p.recommend(participants())
                            if (options.isEmpty()) alerts = listOf(texts.noMeetingPointIsReachable)
                        } else map.pointsOfInterest.firstOrNull { it.id == dest }?.let { poi ->
                            plan = p.plan(participants(), poi.nodeId, vm.container.speech().poiName(poi, map))
                        }
                    },
                    enabled = selected.isNotEmpty() && rec.lastPoint != null,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                ) { Text(texts.planMeetUp) }
                if (rec.lastPoint == null) Text(texts.waitingForYourGpsPosition, style = MaterialTheme.typography.bodySmall)
                alerts.forEach { Text(it, color = Color(0xFFEF6C00)) }
                if (options.isNotEmpty()) {
                    SectionTitle(texts.suggestedMeetingPoints)
                    options.forEach { o ->
                        Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("meet_up_option").clickable { Usage.tap("meet_up_option"); plan = o; options = emptyList() }) {
                            Column(Modifier.padding(12.dp)) {
                                Text(o.meetingName, style = MaterialTheme.typography.titleSmall)
                                Text(texts.everyoneThereIn + " ${Format.duration(o.latestArrival)}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            } else {
                Text(current.meetingName, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 8.dp))
                Text(texts.everyoneThereBy + " ${Format.time(current.everyoneAt)}", color = Look.grey)
                val sent = active?.takeIf { it.id == shownId }
                val mine = current.routes[ME]
                // What this screen is for, above everything you'd scroll to.
                if (sent == null) Button(onClick = {
                    Usage.tap("meet_up_guide_everyone", mapOf("friends" to selected.size))
                    meetUps.guideEveryone(current, live.filter { it.id in selected }.map { MeetUpPerson(it.id, it.name) },
                        (group ?: SkiMode.group(graph, mode, Time.now()))?.id)
                    if (mine != null) vm.follow(mine, current.meetingName)
                    plan = null // from here on, the one everyone has
                    vm.tab.value = Tab.SKI
                }, Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp), colors = Look.blueButton()) { Text(texts.guideEveryoneThere) }
                else if (mine != null && sent.status == MeetUps.GOING && guided?.title != current.meetingName) Button(
                    onClick = { Usage.tap("meet_up_go"); vm.follow(mine, current.meetingName); vm.tab.value = Tab.SKI },
                    Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp), colors = Look.blueButton()) { Text(texts.takeMeThere) }
                if (sent != null && meeting.waiting) Text(texts.sendsWhenTheresSignal, color = Look.grey, style = MaterialTheme.typography.bodySmall)
                val dest = map.nodes[current.meetingNode]
                val density = androidx.compose.ui.platform.LocalDensity.current.density
                val people = participants().map { it.id }
                val lines = remember(current, people, density) {
                    current.lines(people).map { MapItem.Line(it.points, personColor(it.person), (it.width * density).toFloat()) }
                }
                SkiMap(map,
                    lines + MapItem.Pin(dest, current.meetingName),
                    // Room above for the flag: it stands on its point, often the highest one.
                    BoundingBox.enclosing(current.routes.values.flatMap { it.geometry } + dest)?.let { it.copy(maxLatitude = it.maxLatitude + (it.maxLatitude - it.minLatitude) * 0.25) },
                    Modifier.fillMaxWidth().height(260.dp).padding(vertical = 8.dp),
                    closed = remember(map) { map.closedToday(vm.contributions.forResort(map.id), Time.now(), vm.container.boards.of(map.id)) })
                alerts.forEach { a ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.NotificationsActive, null, tint = Color(0xFFEF6C00))
                        Spacer(Modifier.width(6.dp)); Text(a, color = Color(0xFFEF6C00))
                    }
                }
                var ending by remember { mutableStateOf(false) }
                if (ending && sent != null) EndMeetUpQuestion(vm, sent) { ending = false }
                SectionTitle(texts.routes)
                var expandedId by remember { mutableStateOf<String?>(null) }
                participants().forEach { p ->
                    val r = current.routes[p.id] ?: return@forEach
                    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { Usage.tap("meet_up_details"); expandedId = if (expandedId == p.id) null else p.id }) {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(10.dp).background(colorOf(p.id), CircleShape))
                                Spacer(Modifier.width(8.dp))
                                Text(p.displayName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                Text("ETA ${Format.time(current.arrival(r))}")
                            }
                            sent?.people?.firstOrNull { it.id == p.id }?.let { Text(MeetUps.statusWord(it.status, vm.container.speech()), style = MaterialTheme.typography.bodySmall, color = Look.ink) }
                            Text(MeetUps.routeLine(r, vm.container.speech()), style = MaterialTheme.typography.bodySmall, color = Look.grey)
                            if (expandedId == p.id) { Spacer(Modifier.height(8.dp)); RouteSteps(r, vm.map?.ways.orEmpty(), sp = vm.container.speech()) }
                        }
                    }
                }
                current.unreachable.forEach {
                    Text(texts.cantReachThisPointWith(nameOf(it)), color = Look.failed)
                }
                // No position of theirs here (location off, or they said no): what they answered.
                sent?.people?.filter { it.id !in current.routes }?.forEach { p ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 12.dp)) {
                        Text(p.name, Modifier.weight(1f)); Text(MeetUps.statusWord(p.status, vm.container.speech()), color = Look.grey)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(vertical = 12.dp)) {
                    if (sent?.mine != false) OutlinedButton(onClick = {
                        Usage.tap("meet_up_other_place")
                        val p = planner() ?: return@OutlinedButton
                        val better = p.recommend(participants()).firstOrNull { it.meetingNode != current.meetingNode }
                        if (better != null && better.latestArrival + 120 < current.latestArrival) {
                            options = listOf(better); plan = null; shownId = null; alerts = emptyList()
                        } else alerts = listOf(texts.itIsStillTheQuickestPlace(current.meetingName)) + alerts
                    }, Modifier.fillMaxWidth()) { Text(texts.suggestADifferentMeetingPoint) }
                    when {
                        sent == null -> TextButton(onClick = { Usage.tap("meet_up_cancel"); plan = null; alerts = emptyList() }, Modifier.fillMaxWidth()) { Text(texts.cancel) }
                        sent.mine -> TextButton(onClick = { Usage.tap("meet_up_end"); ending = true }, Modifier.fillMaxWidth()) { Text(texts.endMeetUp, color = Look.failed) }
                        else -> TextButton(onClick = { Usage.tap("meet_up_leave"); meetUps.cantMakeIt(sent) }, Modifier.fillMaxWidth()) { Text(texts.cantMakeIt, color = Look.failed) }
                    }
                }
            }
        }
    }
}
