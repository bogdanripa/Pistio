package app.pistio.android.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.People
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.Tab
import app.pistio.core.Time
import app.pistio.core.i18n.Speech
import app.pistio.core.social.Bond
import app.pistio.core.social.ChatKey
import app.pistio.core.social.FriendCard
import app.pistio.core.social.GroupChat
import app.pistio.core.social.GroupMember
import app.pistio.core.social.QuickMeNow
import app.pistio.core.social.QuickMessages
import app.pistio.core.social.SkiGroup
import app.pistio.core.social.SkiMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A group's chat, full screen in Friends: everyone in it reads and writes here, whatever the map shows me. The button
 * on top opens the members page. Reached from Friends and from a message's notification.
 */
@Composable
fun GroupChatScreen(vm: AppViewModel, groupId: String, onBack: () -> Unit) {
    TrackScreen("group_chat")
    var page by rememberSaveable(groupId) { mutableStateOf(false) }
    var card by remember { mutableStateOf<String?>(null) }
    BackHandler { if (page) page = false else onBack() }
    LightStatusBarIcons()
    val graph by vm.social.graph.collectAsStateWithLifecycle()
    val sp = vm.container.speech()
    val g = graph.activeGroups(Time.now()).firstOrNull { it.id == groupId }
    if (g == null) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, sp.t("Back", "Înapoi")) }
            Text(sp.t("You're no longer in this group.", "Nu mai ești în grupul ăsta."), Modifier.padding(16.dp))
        }
        return
    }
    // A tap on someone opens their card (friend or not: "Add friend" is there too).
    card?.let { id -> FriendSheet(vm, id, onDismiss = { card = null }) }
    if (page) { GroupMembersScreen(vm, g, onPerson = { card = it }, onBack = { page = false }, onLeft = onBack); return }

    val store = vm.container.messages
    val version by store.version.collectAsStateWithLifecycle()
    // Before anything here is marked as read: where "3 new" goes, for as long as the chat is open.
    val (newFrom, fresh) = remember(groupId) { store.fresh(ChatKey.group(groupId)) }
    if (card == null) ChatOnScreen(vm, ChatKey.group(groupId), version)
    val mode by vm.social.mode.collectAsStateWithLifecycle()
    val live by vm.friends.friends.collectAsStateWithLifecycle()
    val here by vm.onLocation.collectAsStateWithLifecycle()
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val settings by vm.container.settings.state.collectAsStateWithLifecycle()
    // "12 min ago" keeps moving while the chat is open.
    val tick by produceState(0) { while (true) { delay(30_000); value++ } }
    val now = tick.let { Time.now() }
    val group = g.copy(members = members(vm, g))
    val current = SkiMode.group(graph, mode, now)
    val people = GroupChat.people(group, live.map { it.seen(now, sp) }, graph, current, here, vm.userId, sp)
    val thread = remember(version, groupId) { store.groupThread(groupId) }
    val me = QuickMeNow(position = rec.lastPoint?.coordinate, activity = if (rec.isRecording) rec.state else null, stillForS = null, route = null,
        navigatingToFriend = false, etaToFriendS = null, heading = vm.container.headingTo())
    var writing by rememberSaveable(groupId) { mutableStateOf(false) }
    var askRules by remember { mutableStateOf(false) }
    val time = remember { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT) }
    GroupChatView(
        GroupChatState(g.name, GroupChat.hereLine(people, group, current, here, sp), people,
            GroupChat.lines(thread, vm.userId, newFrom, fresh, group.members + graph.friends.map { GroupMember(it.id, it.name, it.picture) }, sp),
            QuickMessages.suggestGroup(vm.map, me, thread, vm.userId, now, sp),
            elsewhere = remember(version) { store.unread().filterKeys { it != ChatKey.group(groupId) }.values.sum() },
            canShow = current?.id != g.id),
        sp, { time.format(java.util.Date((it * 1000).toLong())) }, personPhoto(vm),
        writing = writing, setWriting = { writing = it },
        canWrite = { settings.messageRulesAgreed.also { if (!it) askRules = true } },
        onSend = { app.pistio.android.Usage.tap("group_quick_message"); store.sendGroup(it, groupId) },
        onSendText = { app.pistio.android.Usage.tap("group_typed_message"); store.sendGroupText(it, groupId) },
        onPin = { m, pin ->
            vm.tab.value = Tab.SKI
            vm.navigator.navigateTo(pin, m.place ?: g.name, overview = true)
        },
        onPerson = { card = it }, onMembers = { page = true },
        onShow = { vm.social.choose(g.id) }, onBack = onBack,
        modifier = Modifier.windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
    )
    if (askRules) MessageRulesDialog(sp, onAgree = {
        vm.container.settings.update { it.copy(messageRulesAgreed = true) }
        askRules = false
        writing = true
    }, onCancel = { askRules = false })
}

/** Where someone on the map is, for the row of people on top of a chat. */
internal fun app.pistio.android.data.Friend.seen(now: Double, sp: Speech): GroupChat.Seen =
    GroupChat.seen(id, currentWay, activity, updatedAt, isStale(now), sharingPaused, now, sp)

internal fun personPhoto(vm: AppViewModel): PersonPhoto = { m, size, ring ->
    PersonAvatar(m.name, m.picture ?: vm.social.person(m.id)?.picture, size, ring)
}

/**
 * A group's members page: "Ski with this group", meet up, add friends, share the group's link, who's in it (friends
 * or not), and for the creator: remove people, rename, a new link or none.
 */
@Composable
private fun GroupMembersScreen(vm: AppViewModel, g: SkiGroup, onPerson: (String) -> Unit, onBack: () -> Unit, onLeft: () -> Unit) {
    TrackScreen("group")
    val graph by vm.social.graph.collectAsStateWithLifecycle()
    val mode by vm.social.mode.collectAsStateWithLifecycle()
    val requests by vm.social.requests.collectAsStateWithLifecycle()
    val note by vm.social.groupNote.collectAsStateWithLifecycle()
    val live by vm.friends.friends.collectAsStateWithLifecycle()
    val here by vm.onLocation.collectAsStateWithLifecycle()
    val sp = vm.container.speech()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<GroupMember?>(null) }
    var meeting by remember { mutableStateOf(false) }
    if (meeting) { MeetUpScreen(vm, crew = group.memberIds.toSet(), onBack = { meeting = false }); return }
    fun share(reset: Boolean) {
        scope.launch {
            val text = vm.social.groupLinkMessage(g, reset, sp.lang) ?: return@launch
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            app.pistio.android.Usage.tap("group_share")
            context.startActivity(Intent.createChooser(send, sp.t("Share the group link", "Trimite linkul grupului")))
        }
    }
    val now = Time.now()
    val owner = g.isOwner(vm.userId)
    val current = SkiMode.group(graph, mode, now)
    val group = g.copy(members = members(vm, g))
    val others = GroupChat.people(group, live.map { it.seen(now, sp) }, graph, current, here, vm.userId, sp)
    val mine = group.members.filter { it.id == vm.userId }.map {
        MemberLine(it, true, if (owner) GroupChat.madeIt(sp) else null, here, Bond.FRIENDS, false)
    }
    GroupMembersView(
        GroupMembersState(g.name, current?.id == g.id, mine + others.map { p ->
            MemberLine(p.member, false, p.place ?: GroupChat.madeIt(sp).takeIf { p.member.id == g.ownerId }, p.here,
                if (p.member.id.startsWith("demo-") && graph.isFriend(p.member.id)) Bond.FRIENDS else FriendCard.bond(p.member.id, graph, requests), owner)
        }, owner, g.hasLink),
        sp, personPhoto(vm),
        GroupMembersActions(
            back = onBack,
            setOnMap = { vm.social.choose(if (it) g.id else null) },
            meetUp = { meeting = true },
            showOnMap = { vm.social.choose(g.id); vm.tab.value = Tab.SKI },
            addFriends = { adding = true }, shareLink = { share(false) },
            open = onPerson,
            befriend = { id ->
                val asked = requests.incoming.firstOrNull { it.from?.id == id }
                if (asked != null) vm.social.answer(asked, true, sp.lang)
                else scope.launch {
                    val (ok, text) = vm.social.sendRequest(id, null, "", sp.lang)
                    if (!ok) vm.social.groupNote.value = text
                }
            },
            remove = { removing = it }, rename = { renaming = true }, newLink = { share(true) },
            linkOff = { vm.social.turnOffLink(g, sp.lang) }, leave = { leaving = true },
        ), Modifier.navigationBarsPadding(),
    )
    if (adding) FriendPickerDialog(vm, sp, sp.t("Add to ${g.name}", "Adaugă în ${g.name}"), sp.t("Add", "Adaugă"), g.memberIds.toSet(),
        onDismiss = { adding = false }) { vm.social.addMembers(g, it, sp.lang); adding = false }
    if (renaming) {
        var name by remember { mutableStateOf(g.name) }
        AlertDialog(onDismissRequest = { renaming = false }, title = { Text(sp.t("Rename the group", "Redenumește grupul")) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { vm.social.rename(g, name.trim(), sp.lang); renaming = false }) { Text(sp.t("Save", "Salvează")) } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(sp.t("Cancel", "Anulează")) } })
    }
    removing?.let { m ->
        AlertDialog(onDismissRequest = { removing = null }, title = { Text(sp.t("Remove ${m.name} from the group?", "Scoți pe ${m.name} din grup?")) },
            confirmButton = { TextButton(onClick = { removing = null; vm.social.removeMember(g, m.id, sp.lang) }) { Text(sp.t("Remove", "Scoate"), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(sp.t("Cancel", "Anulează")) } })
    }
    if (leaving) AlertDialog(onDismissRequest = { leaving = false }, title = { Text(sp.t("Leave ${g.name}?", "Ieși din ${g.name}?")) },
        confirmButton = { TextButton(onClick = { leaving = false; vm.social.leaveGroup(g.id); onLeft() }) { Text(sp.t("Leave", "Ieși"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { leaving = false }) { Text(sp.t("Cancel", "Anulează")) } })
    note?.let { n ->
        AlertDialog(onDismissRequest = { vm.social.groupNote.value = null }, text = { Text(n) },
            confirmButton = { TextButton(onClick = { vm.social.groupNote.value = null }) { Text("OK") } })
    }
}

/** The server's member list (with names of non-friends); for a group not synced yet, my friends in it. */
internal fun members(vm: AppViewModel, g: SkiGroup): List<GroupMember> =
    g.members.ifEmpty {
        g.memberIds.map { id -> GroupMember(id, if (id == vm.userId) vm.settings.current.displayName else vm.social.person(id)?.name ?: "…") }
    }

/** Pick friends (several at once). */
@Composable
fun FriendPickerDialog(vm: AppViewModel, sp: Speech, title: String, action: String, exclude: Set<String>,
                       onDismiss: () -> Unit, onPick: (List<String>) -> Unit) {
    val graph by vm.social.graph.collectAsStateWithLifecycle()
    var picked by remember { mutableStateOf(setOf<String>()) }
    val friends = graph.friends.filter { it.id !in exclude }.sortedBy { it.name }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = { FriendChecklist(sp, friends.map { GroupMember(it.id, it.name, it.picture) }, picked) { picked = it } },
        confirmButton = { TextButton(enabled = picked.isNotEmpty(), onClick = { onPick(picked.toList()) }) {
            Text(if (picked.isEmpty()) action else "$action (${picked.size})")
        } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(sp.t("Cancel", "Anulează")) } })
}

@Composable
private fun FriendChecklist(sp: Speech, people: List<GroupMember>, picked: Set<String>, onChange: (Set<String>) -> Unit) {
    Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
        if (people.isEmpty()) Text(sp.t("No friends to add. Share the group link instead.", "Nu ai prieteni de adăugat. Trimite linkul grupului."),
            style = MaterialTheme.typography.bodySmall)
        people.forEach { p ->
            val on = p.id in picked
            Row(Modifier.fillMaxWidth().clickable { onChange(if (on) picked - p.id else picked + p.id) }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                PersonAvatar(p.name, p.picture, 34)
                Text(p.name, Modifier.weight(1f).padding(start = 12.dp))
                Checkbox(on, { onChange(if (on) picked - p.id else picked + p.id) })
            }
        }
    }
}

/** A new lasting group: a name and friends from my list (more can join later by link). */
@Composable
fun NewGroupDialog(vm: AppViewModel, sp: Speech, onDismiss: () -> Unit, onCreated: (String) -> Unit) {
    val graph by vm.social.graph.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(setOf<String>()) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(sp.t("New group", "Grup nou")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(sp.t("Name, e.g. Madonna crew", "Nume, de ex. Gașca de la Sinaia")) })
                Text(sp.t("Friends in it", "Prieteni în grup") + if (picked.isEmpty()) "" else " · ${picked.size}", style = MaterialTheme.typography.labelMedium)
                FriendChecklist(sp, graph.friends.sortedBy { it.name }.map { GroupMember(it.id, it.name, it.picture) }, picked) { picked = it }
                Text(sp.t("Groups last: keep one for the yearly trip. Anyone in it can add friends or share its link.",
                    "Grupurile rămân: păstrează unul pentru tura de fiecare an. Oricine din grup poate adăuga prieteni sau trimite linkul."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                onCreated(vm.social.createGroup(name.trim(), picked.toList(), vm.userId, vm.settings.current.displayName))
            }) { Text(sp.t("Create", "Creează")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(sp.t("Cancel", "Anulează")) } })
}

/** On the Ski screen: "Friends nearby" or one group. Only when I'm in a group. */
@Composable
fun SkiModeChip(vm: AppViewModel, modifier: Modifier = Modifier) {
    val graph by vm.social.graph.collectAsStateWithLifecycle()
    val mode by vm.social.mode.collectAsStateWithLifecycle()
    val sp = vm.container.speech()
    val groups = graph.activeGroups(Time.now()).sortedBy { it.name }
    if (groups.isEmpty()) return
    val current = SkiMode.group(graph, mode, Time.now())
    var open by remember { mutableStateOf(false) }
    Column(modifier) {
        androidx.compose.material3.FilledTonalButton(onClick = { open = true },
            colors = androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(
                containerColor = if (current != null) Brand.Navy else MaterialTheme.colorScheme.surface,
                contentColor = if (current != null) Color.White else MaterialTheme.colorScheme.onSurface)) {
            Icon(if (current != null) Icons.Filled.Groups else Icons.Filled.People, null)
            Text("  " + (current?.name ?: sp.t("Friends nearby", "Prietenii din jur")), fontWeight = if (current != null) FontWeight.Bold else FontWeight.Normal, maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text(sp.t("Friends nearby", "Prietenii din jur")) },
                leadingIcon = { if (current == null) Icon(Icons.Filled.Check, null) else Icon(Icons.Filled.People, null) },
                onClick = { vm.social.choose(null); open = false })
            groups.forEach { g ->
                DropdownMenuItem(text = { Text(g.name) },
                    leadingIcon = { if (current?.id == g.id) Icon(Icons.Filled.Check, null) else Icon(Icons.Filled.Groups, null) },
                    onClick = { vm.social.choose(g.id); open = false })
            }
        }
    }
}
