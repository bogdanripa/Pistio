package app.pistio.android.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.core.Time
import app.pistio.core.i18n.Speech
import app.pistio.core.social.FriendCard
import app.pistio.core.social.GroupMember
import app.pistio.core.social.SkiGroup
import app.pistio.core.social.SkiMode
import kotlinx.coroutines.launch

/**
 * A group's page: who's in it (friends or not), "Ski with this group", add friends, share the group's
 * link, and for the creator: remove people, rename, a new link or none.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupScreen(vm: AppViewModel, groupId: String, onBack: () -> Unit) {
    TrackScreen("group")
    BackHandler(onBack = onBack)
    val graph by vm.social.graph.collectAsStateWithLifecycle()
    val mode by vm.social.mode.collectAsStateWithLifecycle()
    val requests by vm.social.requests.collectAsStateWithLifecycle()
    val note by vm.social.groupNote.collectAsStateWithLifecycle()
    val sp = vm.container.speech()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val g = graph.groups.firstOrNull { it.id == groupId }
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var requested by remember { mutableStateOf(setOf<String>()) }
    // A tap on someone opens their card (friend or not: "Add friend" is there too).
    var card by remember { mutableStateOf<String?>(null) }
    card?.let { id -> FriendSheet(vm, id, onDismiss = { card = null }) }
    fun share(reset: Boolean) {
        val group = g ?: return
        scope.launch {
            val text = vm.social.groupLinkMessage(group, reset, sp.lang) ?: return@launch
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            app.pistio.android.Usage.tap("group_share")
            context.startActivity(Intent.createChooser(send, sp.t("Share the group link", "Trimite linkul grupului")))
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(g?.name ?: "") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, sp.t("Back", "Înapoi")) }
        })
        if (g == null) {
            Text(sp.t("You're no longer in this group.", "Nu mai ești în grupul ăsta."), Modifier.padding(16.dp))
            return@Column
        }
        val owner = g.isOwner(vm.userId)
        val skiing = SkiMode.group(graph, mode, Time.now())?.id == g.id
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(sp.t("Ski with this group", "Schiez cu grupul ăsta"), fontWeight = FontWeight.SemiBold)
                    Text(sp.t("The map shows only them, even if you have more friends around. Stays on while you ski; after 3 days without skiing you're back to friends nearby.",
                        "Harta îi arată doar pe ei, chiar dacă mai ai prieteni prin zonă. Rămâne pornit cât schiezi; după 3 zile fără schi revii la prietenii din jur."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(skiing, { vm.social.choose(if (it) g.id else null) }, colors = SwitchDefaults.colors(checkedTrackColor = Brand.Teal))
            }
            HorizontalDivider()
            SectionTitle(sp.t("Members", "Membri") + " · ${g.memberIds.size}")
            members(vm, g).forEach { m ->
                val me = m.id == vm.userId
                val friend = graph.isFriend(m.id)
                val pending = m.id in requested || requests.outgoing.any { it.to?.id == m.id }
                Row(Modifier.fillMaxWidth().then(if (me) Modifier else Modifier.clickable { card = m.id }).testTag("group_member").padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    PersonAvatar(m.name, m.picture ?: graph.friends.firstOrNull { it.id == m.id }?.picture, 38)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(if (me) sp.t("${m.name} (you)", "${m.name} (tu)") else m.name, fontWeight = FontWeight.Medium)
                        if (m.id == g.ownerId) Text(sp.t("Made the group", "A făcut grupul"), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!me && !friend) {
                        if (pending) Text(FriendCard.requestSent(sp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else TextButton(onClick = {
                            requested = requested + m.id
                            scope.launch {
                                val (ok, text) = vm.social.sendRequest(m.id, null, "", sp.lang)
                                if (!ok) { requested = requested - m.id; vm.social.groupNote.value = text }
                            }
                        }) { Text(FriendCard.addFriend(sp)) }
                    }
                    if (owner && !me) TextButton(onClick = { vm.social.removeMember(g, m.id, sp.lang) }) {
                        Text(sp.t("Remove", "Scoate"), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            OutlinedButton(onClick = { adding = true }) { Text(sp.t("Add friends", "Adaugă prieteni")) }
            OutlinedButton(onClick = { share(false) }) { Text(sp.t("Share group link", "Trimite linkul grupului")) }
            Text(sp.t("Anyone with the link can join (post it in your WhatsApp group). Members see each other at the same ski area, friends or not.",
                "Oricine are linkul poate intra (pune-l pe grupul de WhatsApp). Membrii se văd la aceeași stațiune, prieteni sau nu."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (owner) {
                HorizontalDivider()
                SectionTitle(sp.t("You made this group", "Tu ai făcut grupul"))
                TextButton(onClick = { renaming = true }) { Text(sp.t("Rename", "Redenumește")) }
                TextButton(onClick = { share(true) }) { Text(sp.t("New link (the old one stops working)", "Link nou (cel vechi nu mai merge)")) }
                if (g.hasLink) TextButton(onClick = { vm.social.turnOffLink(g, sp.lang) }) {
                    Text(sp.t("Turn off the link", "Oprește linkul"), color = MaterialTheme.colorScheme.error)
                }
            }
            HorizontalDivider()
            TextButton(onClick = { leaving = true }) { Text(sp.t("Leave ${g.name}", "Ieși din ${g.name}"), color = MaterialTheme.colorScheme.error) }
            Spacer(Modifier.heightIn(min = 24.dp))
        }
        if (adding) FriendPickerDialog(vm, sp, sp.t("Add to ${g.name}", "Adaugă în ${g.name}"), sp.t("Add", "Adaugă"), g.memberIds.toSet(),
            onDismiss = { adding = false }) { vm.social.addMembers(g, it, sp.lang); adding = false }
        if (renaming) {
            var name by remember { mutableStateOf(g.name) }
            AlertDialog(onDismissRequest = { renaming = false }, title = { Text(sp.t("Rename the group", "Redenumește grupul")) },
                text = { OutlinedTextField(name, { name = it }, singleLine = true) },
                confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { vm.social.rename(g, name.trim(), sp.lang); renaming = false }) { Text(sp.t("Save", "Salvează")) } },
                dismissButton = { TextButton(onClick = { renaming = false }) { Text(sp.t("Cancel", "Anulează")) } })
        }
        if (leaving) AlertDialog(onDismissRequest = { leaving = false }, title = { Text(sp.t("Leave ${g.name}?", "Ieși din ${g.name}?")) },
            confirmButton = { TextButton(onClick = { leaving = false; vm.social.leaveGroup(g.id); onBack() }) { Text(sp.t("Leave", "Ieși"), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { leaving = false }) { Text(sp.t("Cancel", "Anulează")) } })
    }
    note?.let { n ->
        AlertDialog(onDismissRequest = { vm.social.groupNote.value = null }, text = { Text(n) },
            confirmButton = { TextButton(onClick = { vm.social.groupNote.value = null }) { Text("OK") } })
    }
}

/** The server's member list (with names of non-friends); for a group not synced yet, my friends in it. */
private fun members(vm: AppViewModel, g: SkiGroup): List<GroupMember> =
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
