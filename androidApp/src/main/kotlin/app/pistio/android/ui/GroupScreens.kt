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
import androidx.compose.foundation.layout.size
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
import app.pistio.android.Usage
import app.pistio.core.Time
import app.pistio.core.i18n.Speech
import app.pistio.core.social.Bond
import app.pistio.core.social.ChatKey
import app.pistio.core.social.FriendCard
import app.pistio.core.social.GroupChat
import app.pistio.core.social.GroupMember
import app.pistio.core.social.MeetUps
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
    BackHandler { Usage.tap("system_back", mapOf("from" to "group")); if (page) page = false else onBack() }
    LightStatusBarIcons()
    val graph by vm.social.graph.collectAsStateWithLifecycle()
    val sp = vm.container.speech()
    val g = graph.activeGroups(Time.now()).firstOrNull { it.id == groupId }
    if (g == null) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            IconButton(onClick = { Usage.tap("group_chat_back"); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, sp.texts.back) }
            Text(sp.texts.youreNoLongerInThis, Modifier.padding(16.dp))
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
    val meetUps by vm.container.meetUps.view.collectAsStateWithLifecycle()
    var writing by rememberSaveable(groupId) { mutableStateOf(false) }
    var askRules by remember { mutableStateOf(false) }
    val time = remember { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT) }
    GroupChatView(
        GroupChatState(g.name, GroupChat.hereLine(people, group, current, here, sp), people,
            GroupChat.lines(thread, vm.userId, newFrom, fresh, group.members + graph.friends.map { GroupMember(it.id, it.name, it.picture) }, sp),
            QuickMessages.suggestGroup(vm.map, me, thread, vm.userId, now, sp),
            elsewhere = remember(version) { store.unread().filterKeys { it != ChatKey.group(groupId) }.values.sum() },
            canShow = current?.id != g.id,
            goNow = thread.filter { MeetUps.fromChat(meetUps, it, now) != null }.map { it.id }.toSet()),
        sp, { time.format(java.util.Date((it * 1000).toLong())) }, personPhoto(vm),
        writing = writing, setWriting = { writing = it },
        canWrite = { settings.messageRulesAgreed.also { if (!it) askRules = true } },
        onSend = { app.pistio.android.Usage.tap("group_quick_message"); store.sendGroup(it, groupId) },
        onSendText = { app.pistio.android.Usage.tap("group_typed_message"); store.sendGroupText(it, groupId) },
        onPin = { m, pin ->
            vm.tab.value = Tab.SKI
            // A meet-up that's on: I'm coming, and my phone guides me there.
            MeetUps.fromChat(meetUps, m, Time.now())?.let { vm.container.meetUps.go(it) }
                ?: vm.navigator.navigateTo(pin, m.place ?: g.name, overview = true)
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
    if (meeting) { MeetUpScreen(vm, group = g, onBack = { meeting = false }); return }
    fun share(reset: Boolean) {
        scope.launch {
            val text = vm.social.groupLinkMessage(g, reset, sp.lang) ?: return@launch
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            Usage.shareOpened("group")
            context.startActivity(Intent.createChooser(send, sp.texts.shareTheGroupLink))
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
    if (adding) FriendPickerDialog(vm, sp, sp.texts.addTo(g.name), sp.texts.add, g.memberIds.toSet(),
        onDismiss = { adding = false }) { vm.social.addMembers(g, it); adding = false }
    if (renaming) {
        var name by remember { mutableStateOf(g.name) }
        AlertDialog(onDismissRequest = { renaming = false }, title = { Text(sp.texts.renameTheGroup) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { Usage.tap("group_rename_save"); vm.social.rename(g, name.trim()); renaming = false }) { Text(sp.texts.save) } },
            dismissButton = { TextButton(onClick = { Usage.tap("group_rename_cancel"); renaming = false }) { Text(sp.texts.cancel) } })
    }
    removing?.let { m ->
        AlertDialog(onDismissRequest = { removing = null }, title = { Text(sp.texts.removeFromTheGroup(m.name)) },
            confirmButton = { TextButton(onClick = { Usage.tap("member_remove_confirm"); removing = null; vm.social.removeMember(g, m.id) }) { Text(sp.texts.removeFromGroup, color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { Usage.tap("member_remove_cancel"); removing = null }) { Text(sp.texts.cancel) } })
    }
    if (leaving) AlertDialog(onDismissRequest = { leaving = false }, title = { Text(sp.texts.leave(g.name)) },
        confirmButton = { TextButton(onClick = { Usage.tap("group_leave_confirm"); leaving = false; vm.social.leaveGroup(g.id); onLeft() }) { Text(sp.texts.leaveTitle, color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { Usage.tap("group_leave_cancel"); leaving = false }) { Text(sp.texts.cancel) } })
    note?.let { n ->
        AlertDialog(onDismissRequest = { vm.social.groupNote.value = null }, text = { Text(n) },
            confirmButton = { TextButton(onClick = { Usage.tap("group_note_ok"); vm.social.groupNote.value = null }) { Text("OK") } })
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
    TrackScreen("friend_picker")
    val graph by vm.social.graph.collectAsStateWithLifecycle()
    var picked by remember { mutableStateOf(setOf<String>()) }
    val friends = graph.friends.filter { it.id !in exclude }.sortedBy { it.name }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = { FriendChecklist(sp, friends.map { GroupMember(it.id, it.name, it.picture) }, picked) { picked = it } },
        confirmButton = { TextButton(enabled = picked.isNotEmpty(), onClick = { Usage.tap("pick_friends_done", mapOf("n" to picked.size)); onPick(picked.toList()) }) {
            Text(if (picked.isEmpty()) action else "$action (${picked.size})")
        } },
        dismissButton = { TextButton(onClick = { Usage.tap("pick_friends_cancel"); onDismiss() }) { Text(sp.texts.cancel) } })
}

@Composable
private fun FriendChecklist(sp: Speech, people: List<GroupMember>, picked: Set<String>, onChange: (Set<String>) -> Unit) {
    Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
        if (people.isEmpty()) Text(sp.texts.noFriendsToAddShare,
            style = MaterialTheme.typography.bodySmall)
        people.forEach { p ->
            val on = p.id in picked
            Row(Modifier.fillMaxWidth().clickable { Usage.tap("pick_friend", mapOf("on" to !on)); onChange(if (on) picked - p.id else picked + p.id) }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                PersonAvatar(p.name, p.picture, 34)
                Text(p.name, Modifier.weight(1f).padding(start = 12.dp))
                Checkbox(on, { Usage.tap("pick_friend", mapOf("on" to !on)); onChange(if (on) picked - p.id else picked + p.id) })
            }
        }
    }
}

/** A new lasting group: a name and friends from my list (more can join later by link). */
@Composable
fun NewGroupDialog(vm: AppViewModel, sp: Speech, onDismiss: () -> Unit, onCreated: (String) -> Unit) {
    TrackScreen("new_group")
    val graph by vm.social.graph.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(setOf<String>()) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(sp.texts.aNewGroup) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(sp.texts.nameEGMadonnaCrew) })
                Text(sp.texts.friendsInIt + if (picked.isEmpty()) "" else " · ${picked.size}", style = MaterialTheme.typography.labelMedium)
                FriendChecklist(sp, graph.friends.sortedBy { it.name }.map { GroupMember(it.id, it.name, it.picture) }, picked) { picked = it }
                Text(sp.texts.groupsLastKeepOneFor,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                Usage.tap("new_group_create", mapOf("members" to picked.size))
                onCreated(vm.social.createGroup(name.trim(), picked.toList(), vm.userId, vm.settings.current.displayName))
            }) { Text(sp.texts.create) }
        },
        dismissButton = { TextButton(onClick = { Usage.tap("new_group_cancel"); onDismiss() }) { Text(sp.texts.cancel) } })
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
        // Same shape and height as the other chips in its row (Report, Toilets, Food).
        val ink = if (current != null) Color.White else MaterialTheme.colorScheme.onSurface
        androidx.compose.material3.AssistChip(onClick = { Usage.tap("mode_open"); open = true },
            modifier = Modifier.heightIn(min = MAP_CHIP), shape = androidx.compose.foundation.shape.CircleShape,
            label = { Text(current?.name ?: sp.texts.friendsNearbyFilter, fontWeight = if (current != null) FontWeight.Bold else FontWeight.Normal, maxLines = 1, softWrap = false) },
            leadingIcon = { Icon(if (current != null) Icons.Filled.Groups else Icons.Filled.People, null, Modifier.size(18.dp)) },
            colors = androidx.compose.material3.AssistChipDefaults.assistChipColors(
                containerColor = if (current != null) Look.pair(Brand.Navy, Brand.Blue) else MaterialTheme.colorScheme.surface, labelColor = ink, leadingIconContentColor = ink),
            elevation = androidx.compose.material3.AssistChipDefaults.assistChipElevation(elevation = 3.dp), border = null)
        DropdownMenu(open, { open = false }, border = Look.menuEdge) {
            DropdownMenuItem(text = { Text(sp.texts.friendsNearbyFilter) },
                leadingIcon = { if (current == null) Icon(Icons.Filled.Check, null) else Icon(Icons.Filled.People, null) },
                onClick = { Usage.tap("mode_friends_nearby"); vm.social.choose(null); open = false })
            groups.forEach { g ->
                DropdownMenuItem(text = { Text(g.name) },
                    leadingIcon = { if (current?.id == g.id) Icon(Icons.Filled.Check, null) else Icon(Icons.Filled.Groups, null) },
                    onClick = { Usage.tap("mode_group"); vm.social.choose(g.id); open = false })
            }
        }
    }
}
