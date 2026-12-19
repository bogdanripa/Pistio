package app.pistio.android.ui

import androidx.compose.material.icons.filled.Place
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import kotlinx.coroutines.launch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.core.Time
import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay
import app.pistio.core.social.AcceptOutcome
import app.pistio.core.social.AliasScope
import app.pistio.core.social.Invites
import app.pistio.core.social.SkiGroup
import app.pistio.core.social.Crew
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.sp

/**
 * Friends, Life360-style but for a ski day: invite with a link (friends the moment they open it),
 * trip groups that can end tonight, everyone's last update, and the names your group uses for lifts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FriendsScreen(vm: AppViewModel) {
    val graph by vm.social.graph.collectAsStateWithLifecycle()
    val aliases by vm.social.aliases.collectAsStateWithLifecycle()
    val live by vm.friends.friends.collectAsStateWithLifecycle()
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    val mapState by vm.mapState.collectAsStateWithLifecycle()
    val sp = vm.container.speech()
    val now = Time.now()
    val groups = graph.activeGroups(now)
    var newGroup by remember { mutableStateOf(false) }
    var nickname by remember { mutableStateOf<MapWay?>(null) }
    var pickWay by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<String?>(null) }
    var meetUp by remember { mutableStateOf(false) }
    var friendSheet by remember { mutableStateOf<String?>(null) }
    friendSheet?.let { id -> FriendSheet(vm, id, onDismiss = { friendSheet = null }) }
    if (meetUp) { MeetUpScreen(vm, onBack = { meetUp = false }); return }

    val crew = Crew.of(graph, now)
    val nudgeState by vm.container.friendNudge.state.collectAsStateWithLifecycle()
    val recState by vm.tracker.state.collectAsStateWithLifecycle()
    val emptyState = vm.container.friendNudge.shows(app.pistio.core.social.FriendNudgePlace.FRIENDS, nudgeState, graph.friends.size, recState.isRecording)
    val crewIds = crew?.memberIds?.filter { it != vm.userId }.orEmpty()
    var showAll by remember { mutableStateOf(false) }
    val map = mapState?.first
    // Friends at this ski area right now who aren't in the crew yet: "Ana and George are at Campiglio too".
    val here = live.filter { f -> !f.sharingPaused && !f.isStale(now) && map?.boundingBox?.contains(f.position) == true }.map { it.id }
    val suggestion = map?.let { Crew.suggestion(graph, here, it.name, now, sp) }

    val refreshScope = androidx.compose.runtime.rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            refreshing = true
            refreshScope.launch { runCatching { vm.container.refreshFriends(null) }; refreshing = false }
        },
        modifier = Modifier.fillMaxSize(),
    ) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        HeroHeader(crew?.name ?: sp.t("Friends", "Prieteni"), if (crew != null) sp.t("Your crew", "Gașca ta") else sp.t("Ski together", "Schiați împreună")) {
            Spacer(Modifier.heightIn(min = 14.dp))
            if (crew != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    crewIds.mapNotNull { id -> graph.friends.firstOrNull { it.id == id } }.take(6).forEach { f ->
                        val l = live.firstOrNull { it.id == f.id }
                        val on = l != null && !l.sharingPaused && !l.isStale(now)
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            PersonAvatar(f.name, f.picture, 52, if (on) Brand.Teal else Color.White.copy(alpha = 0.3f))
                            Text(f.name.substringBefore(' '), color = Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            Text(when {
                                l == null -> sp.t("not sharing", "nu partajează")
                                l.sharingPaused -> sp.t("paused", "pauză")
                                l.isStale(now) -> sp.t("${sp.minutes(now - l.updatedAt)} ago", "acum ${sp.minutes(now - l.updatedAt)}")
                                else -> l.currentWay ?: sp.t("live", "live")
                            }, color = if (on) Brand.Teal else Color.White.copy(alpha = 0.55f), style = MaterialTheme.typography.labelSmall,
                                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 72.dp))
                        }
                    }
                }
                Spacer(Modifier.heightIn(min = 12.dp))
                Text(sp.t("The map, regroup and \"nearby\" alerts follow your crew, not all ${graph.friends.size} friends.",
                    "Harta, regruparea și alertele „prin apropiere” urmăresc gașca, nu toți cei ${graph.friends.size} prieteni."),
                    color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall)
            } else {
                Text(sp.t("Send a link on WhatsApp, Messenger or SMS. You're friends the moment they open it: no requests to accept.",
                    "Trimite un link pe WhatsApp, Messenger sau SMS. Sunteți prieteni din clipa în care îl deschid, fără cereri de acceptat."),
                    color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.heightIn(min = 12.dp))
            InviteButton(vm, sp, crew, Modifier, primary = true)
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Spacer(Modifier.heightIn(min = 6.dp))
            // No friends yet: the friendly empty state comes first, with the three ways to add someone.
            if (emptyState) FriendsEmptyState(vm, sp)
            suggestion?.let { s ->
                androidx.compose.material3.Card(Modifier.fillMaxWidth(), colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Brand.Ice)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(s.title, style = MaterialTheme.typography.titleMedium, color = Brand.Navy)
                        Text(s.text, style = MaterialTheme.typography.bodySmall)
                        Button(onClick = { vm.social.startTrip(s.groupName, vm.userId, s.friendIds) }) {
                            Text(if (crew == null) sp.t("Start a crew", "Faceți gașcă") else sp.t("Add to the crew", "Adaugă în gașcă"))
                        }
                    }
                }
            }

            // Meeting up is something you do with friends, so it lives here, one tap away.
            androidx.compose.material3.Card(onClick = { meetUp = true }, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Place, null, tint = Brand.Blue)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(sp.t("Plan where to meet", "Alege unde vă întâlniți"), fontWeight = FontWeight.Medium)
                        Text(sp.t("A hut or lift everyone reaches at about the same time", "O cabană sau instalație la care ajungeți toți cam în același timp"),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            SectionTitle(sp.t("Trip groups", "Grupuri de tură"))
            if (groups.isEmpty()) Text(sp.t("A group for today's crew: invite everyone at once, share your names for lifts, regroup together.",
                "Un grup pentru gașca de azi: îi inviți pe toți odată, aveți aceleași nume pentru instalații și vă regrupați ușor."),
                style = MaterialTheme.typography.bodySmall)
            groups.forEach { g -> GroupRow(vm, sp, g) }
            OutlinedButton(onClick = { newGroup = true }) { Text(sp.t("New group", "Grup nou")) }

            val folded = crew != null && !showAll
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(sp.t("All friends", "Toți prietenii") + " · ${graph.friends.size}", Modifier.weight(1f))
                if (crew != null && graph.friends.isNotEmpty()) TextButton(onClick = { showAll = !showAll }) {
                    Text(if (folded) sp.t("Show", "Arată") else sp.t("Hide", "Ascunde"))
                }
            }
            if (graph.friends.isEmpty() && !emptyState) Text(sp.t("No friends yet. Send an invite: they're your friend as soon as they open it.",
                "Încă nu ai prieteni aici. Trimite o invitație: devin prietenii tăi imediat ce o deschid.") +
                (if (live.isNotEmpty()) sp.t(" Until then, the skiers on the map (${live.joinToString { it.name }}) are demo friends so you can try regrouping.",
                    " Până atunci, schiorii de pe hartă (${live.joinToString { it.name }}) sunt prieteni demo, ca să poți încerca regruparea.") else ""),
                style = MaterialTheme.typography.bodySmall)
            if (!folded) graph.friends.sortedBy { it.name }.forEach { f ->
                val l = live.firstOrNull { it.id == f.id }
                Row(Modifier.fillMaxWidth().clickable { friendSheet = f.id }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    PersonAvatar(f.name, f.picture, 40, if (l == null || l.sharingPaused || l.isStale(now)) Color.Gray else Brand.Teal, 2)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(f.name, fontWeight = FontWeight.Medium)
                        Text(when {
                            l == null -> sp.t("Friends since ${Format.day(f.since)}", "Prieteni din ${Format.day(f.since)}")
                            l.sharingPaused -> sp.t("Location paused", "Locație pe pauză")
                            l.isStale(now) -> sp.t("Last seen ${sp.minutes(now - l.updatedAt)} ago", "Ultima dată acum ${sp.minutes(now - l.updatedAt)}")
                            else -> listOfNotNull(l.currentWay, sp.t("updated ${sp.minutes(now - l.updatedAt)} ago", "actualizat acum ${sp.minutes(now - l.updatedAt)}")).joinToString(" · ")
                        }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (l != null && !l.sharingPaused) l.battery?.let { BatteryGlyph(it, l.charging, l.updatedAt, sp, height = 11.dp) }
                    IconButton(onClick = { removing = f.id }) { Icon(Icons.Filled.Close, sp.t("Remove", "Șterge")) }
                }
                HorizontalDivider()
            }

            SectionTitle(sp.t("Our names for lifts and slopes", "Cum le spunem noi"))
            Text(sp.t("Say \"take me to N1\" or hear \"Take N1, the Fortini chairlift\". Teach a name by voice: \"call this lift N1\", or \"N1 is the Fortini chair for the group\".",
                "Spune „du-mă la N1” și auzi „Luați N1, telescaunul Fortini”. Învață un nume vocal: „numește telescaunul ăsta N1” sau „N1 înseamnă telescaunul Fortini pentru grup”."),
                style = MaterialTheme.typography.bodySmall)
            val book = sp.aliases
            book?.aliases?.filter { it.resortId == map?.id }?.sortedBy { it.phrase.lowercase() }?.forEach { a ->
                val way = map?.ways?.get(a.wayId)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("“${a.phrase}”", fontWeight = FontWeight.Medium)
                        Text(listOfNotNull(way?.let { sp.shortName(it) },
                            if (a.scope == AliasScope.PERSONAL) sp.t("just me", "doar eu") else graph.groups.firstOrNull { it.id == a.groupId }?.name ?: sp.t("group", "grup"),
                            a.ownerName?.takeIf { a.ownerId != vm.userId }).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (a.ownerId == vm.userId) IconButton(onClick = { vm.social.removeAlias(a.id) }) { Icon(Icons.Filled.Close, sp.t("Remove", "Șterge")) }
                }
            }
            if (map != null) OutlinedButton(onClick = { pickWay = true }) { Text(sp.t("Add a name", "Adaugă un nume")) }

            Text(sp.t("While you ski, friends at the same ski area as you see where you are. Off anytime: they'll see \"location paused\".",
                "Cât schiezi, prietenii din aceeași zonă de schi văd unde ești. Oprește oricând: vor vedea „locație pe pauză”."),
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 12.dp))
            if (!settings.shareLiveLocation) Button(onClick = { vm.settings.update { it.copy(shareLiveLocation = true) } }) {
                Text(sp.t("Share my live location", "Partajează locația mea"))
            }
            Spacer(Modifier.heightIn(min = 24.dp))
        }
    }
    }

    if (newGroup) NewGroupDialog(sp, onDismiss = { newGroup = false }) { name, today ->
        vm.social.newGroup(name, vm.userId, today); newGroup = false
    }
    removing?.let { id ->
        val name = graph.friends.firstOrNull { it.id == id }?.name ?: ""
        AlertDialog(onDismissRequest = { removing = null },
            title = { Text(sp.t("Remove $name?", "Ștergi pe $name?")) },
            text = { Text(sp.t("You'll stop seeing each other on the map. You can invite them again anytime.",
                "Nu vă mai vedeți pe hartă. Vă puteți invita din nou oricând.")) },
            confirmButton = { TextButton(onClick = { vm.social.removeFriend(id); removing = null }) { Text(sp.t("Remove", "Șterge")) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(sp.t("Cancel", "Anulează")) } })
    }
    if (pickWay) mapState?.first?.let { map ->
        WayPickerDialog(sp, map.catalog, onDismiss = { pickWay = false }) { pickWay = false; nickname = it }
    }
    nickname?.let { way -> NicknameDialog(vm, sp, way) { nickname = null } }
}

@Composable
fun InviteButton(vm: AppViewModel, sp: Speech, group: SkiGroup?, modifier: Modifier = Modifier, primary: Boolean = false) {
    val context = LocalContext.current
    var askNearby by remember { mutableStateOf(false) }
    var shaking by remember { mutableStateOf(false) }
    val shareLink: () -> Unit = {
        val r = vm.social.createInvite(vm.userId, vm.settings.current.displayName, group, vm.map?.id)
        val text = Invites.message(r.invite, r.link, sp.lang)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            .putExtra(Intent.EXTRA_SUBJECT, sp.t("Ski with me on Pistio", "Hai la schi cu Pistio"))
        context.startActivity(Intent.createChooser(send, sp.t("Invite with…", "Invită prin…")))
    }
    // Adding a friend: shake phones if they're right here, otherwise (and always) a link.
    val onClick: () -> Unit = { if (group == null) { askNearby = true } else { shareLink() } }
    if (primary) {
        Button(onClick = onClick, modifier = modifier, colors = ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy)) {
            Icon(Icons.Filled.PersonAdd, null); Text("  " + sp.t("Add a friend", "Adaugă un prieten"), fontWeight = FontWeight.Bold)
        }
    } else {
        TextButton(onClick = onClick, modifier = modifier) { Icon(Icons.Filled.Share, null); Text("  " + sp.t("Invite", "Invită")) }
    }
    if (askNearby) AlertDialog(onDismissRequest = { askNearby = false },
        title = { Text(sp.t("Is your friend next to you?", "Prietenul tău e lângă tine?")) },
        text = { Text(sp.t("If they are, you both shake your phones and you're friends. If not, send them a link.",
            "Dacă da, scuturați amândoi telefoanele și sunteți prieteni. Dacă nu, trimite-i un link.")) },
        confirmButton = { TextButton(onClick = { askNearby = false; shaking = true }) { Text(sp.t("Yes, shake phones", "Da, scuturăm")) } },
        dismissButton = { TextButton(onClick = { askNearby = false; shareLink() }) { Text(sp.t("No, send a link", "Nu, trimit un link")) } })
    if (shaking) ShakeDialog(vm, sp, onDismiss = { shaking = false }, sendLink = { shareLink() })
}

@Composable
private fun GroupRow(vm: AppViewModel, sp: Speech, g: SkiGroup) {
    val graph by vm.social.graph.collectAsStateWithLifecycle()
    val names = g.memberIds.mapNotNull { id -> if (id == vm.userId) sp.t("you", "tu") else graph.friends.firstOrNull { it.id == id }?.name }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(g.name, fontWeight = FontWeight.Medium)
            Text(listOfNotNull(sp.names(names), g.expiresAt?.let { val w = if (it - Time.now() > 20 * 3600) Format.day(it) else Format.time(it); sp.t("until $w", "până la $w") }).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        InviteButton(vm, sp, g)
        IconButton(onClick = { vm.social.leaveGroup(g.id) }) { Icon(Icons.Filled.Close, sp.t("Leave", "Ieși")) }
    }
}

@Composable
private fun NewGroupDialog(sp: Speech, onDismiss: () -> Unit, onCreate: (String, Boolean) -> Unit) {
    var name by remember { mutableStateOf("") }
    var today by remember { mutableStateOf(true) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(sp.t("New group", "Grup nou")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(sp.t("Name, e.g. Poiana Saturday", "Nume, de ex. Poiana sâmbătă")) })
                ToggleRow(sp.t("Just for today (ends at midnight)", "Doar azi (se termină la miezul nopții)"), today) { today = it }
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onCreate(name.trim(), today) }) { Text(sp.t("Create", "Creează")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(sp.t("Cancel", "Anulează")) } })
}

@Composable
private fun WayPickerDialog(sp: Speech, ways: List<MapWay>, onDismiss: () -> Unit, onPick: (MapWay) -> Unit) {
    var q by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(sp.t("Which lift or slope?", "Ce instalație sau pârtie?")) },
        text = {
            Column {
                OutlinedTextField(q, { q = it }, singleLine = true, placeholder = { Text(sp.t("Name, number or colour", "Nume, număr sau culoare")) })
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    ways.filter { q.isBlank() || "${it.displayName} ${sp.shortName(it)}".contains(q, ignoreCase = true) }.take(60).forEach { w ->
                        WayRow(w, Modifier.fillMaxWidth().clickable { onPick(w) })
                    }
                }
            }
        },
        confirmButton = {}, dismissButton = { TextButton(onClick = onDismiss) { Text(sp.t("Cancel", "Anulează")) } })
}

/** Add what you (or your group) call this lift or slope. */
@Composable
fun NicknameDialog(vm: AppViewModel, sp: Speech, way: MapWay, onDismiss: () -> Unit) {
    val graph by vm.social.graph.collectAsStateWithLifecycle()
    val groups = graph.activeGroups(Time.now())
    var phrase by remember { mutableStateOf("") }
    var groupId by remember { mutableStateOf(groups.maxByOrNull { it.createdAt }?.id) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(sp.t("What do you call ${sp.shortName(way)}?", "Cum îi spuneți la ${sp.shortName(way)}?")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(phrase, { phrase = it }, singleLine = true,
                    placeholder = { Text(sp.t("N1, the yellow bubble…", "N1, bula galbenă…")) })
                Text(sp.t("Who uses this name?", "Cine folosește numele?"), style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(groupId == null, { groupId = null }, { Text(sp.t("Just me", "Doar eu")) })
                    groups.forEach { g -> FilterChip(groupId == g.id, { groupId = g.id }, { Text(g.name) }) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = phrase.isNotBlank(), onClick = {
                val m = vm.map ?: return@TextButton
                vm.social.addAlias(m.id, way.id, phrase, if (groupId == null) AliasScope.PERSONAL else AliasScope.GROUP, groupId, vm.userId, vm.settings.current.displayName)
                onDismiss()
            }) { Text(sp.t("Save", "Salvează")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(sp.t("Cancel", "Anulează")) } })
}

/** Shown once after opening someone's invite link. */
@Composable
fun InviteWelcomeDialog(vm: AppViewModel) {
    val w by vm.social.welcome.collectAsStateWithLifecycle()
    val welcome = w ?: return
    val sp = vm.container.speech()
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    val joined = welcome.connected && (welcome.result.outcome == AcceptOutcome.JOINED || welcome.result.outcome == AcceptOutcome.ALREADY_FRIENDS)
    AlertDialog(onDismissRequest = { vm.social.welcome.value = null },
        title = { Text(if (joined) sp.t("You're skiing with ${welcome.invite.fromName}", "Schiezi cu ${welcome.invite.fromName}") else sp.t("Invite", "Invitație")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(welcome.text)
                if (joined && !settings.shareLiveLocation) Text(sp.t("Share your location so ${welcome.invite.fromName} can find you on the mountain?",
                    "Îți partajezi locația ca ${welcome.invite.fromName} să te găsească pe munte?"))
            }
        },
        confirmButton = {
            if (joined && !settings.shareLiveLocation) {
                TextButton(onClick = { vm.settings.update { it.copy(shareLiveLocation = true) }; vm.social.welcome.value = null }) {
                    Text(sp.t("Share my location", "Partajează locația"))
                }
            } else TextButton(onClick = { vm.social.welcome.value = null }) { Text("OK") }
        },
        dismissButton = if (joined && !settings.shareLiveLocation) {
            { TextButton(onClick = { vm.social.welcome.value = null }) { Text(sp.t("Not now", "Nu acum")) } }
        } else null)
}
