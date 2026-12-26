package app.pistio.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.Usage
import app.pistio.core.Time
import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay
import app.pistio.core.social.AcceptOutcome
import app.pistio.core.social.AliasScope
import app.pistio.core.social.ChatKey
import app.pistio.core.social.Crew
import app.pistio.core.social.FriendCard
import app.pistio.core.social.FriendLive
import app.pistio.core.social.GroupChat
import app.pistio.core.social.GroupMember
import app.pistio.core.social.SkiGroup
import kotlinx.coroutines.launch

/**
 * Friends (approved mockup, Dec 22): add a friend or meet up, groups with their last message (a tap opens the chat),
 * friends with an unseen message or where they are, and people I blocked.
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun FriendsScreen(vm: AppViewModel) {
    val graph by vm.social.graph.collectAsStateWithLifecycle()
    val live by vm.friends.friends.collectAsStateWithLifecycle()
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    val mapState by vm.mapState.collectAsStateWithLifecycle()
    val sp = vm.container.speech()
    val now = Time.now()
    val groups = graph.activeGroups(now)
    var newGroup by remember { mutableStateOf(false) }
    var meetUp by remember { mutableStateOf(false) }
    var shaking by remember { mutableStateOf(false) }
    ShakeHost(vm, sp, shaking) { shaking = false }
    var friendSheet by remember { mutableStateOf<String?>(null) }
    val openGroup by vm.groupChat.collectAsStateWithLifecycle()
    val mode by vm.social.mode.collectAsStateWithLifecycle()
    friendSheet?.let { id -> FriendSheet(vm, id, onDismiss = { friendSheet = null }) }
    // Requests and messages arrive as notifications: asked for once, when there's someone they can come from.
    val requests by vm.social.requests.collectAsStateWithLifecycle()
    val askNotifications = rememberNotificationsAsk("friends", once = true)
    val reachable = graph.friends.isNotEmpty() || groups.isNotEmpty() || !requests.isEmpty
    androidx.compose.runtime.LaunchedEffect(reachable) { if (reachable) askNotifications() }
    if (meetUp) { MeetUpScreen(vm, onBack = { meetUp = false }); return }
    // Screenshots, debug builds only: `adb shell setprop debug.pistio.demogroup 1`.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (app.pistio.android.BuildConfig.DEBUG && runCatching {
                Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                    .invoke(null, "debug.pistio.demogroup") as String == "1"
            }.getOrDefault(false)) {
            // Again after the launch sync (which replaces groups with the server's).
            repeat(3) { vm.social.debugGroup(vm.userId, vm.settings.current.displayName); vm.container.messages.seedDemoGroup(); kotlinx.coroutines.delay(3000) }
        }
    }
    openGroup?.let { id -> GroupChatScreen(vm, id, onBack = { vm.groupChat.value = null }); return }

    val crew = Crew.of(graph, mode, now)
    val nudgeState by vm.container.friendNudge.state.collectAsStateWithLifecycle()
    val recState by vm.tracker.state.collectAsStateWithLifecycle()
    val emptyState = vm.container.friendNudge.shows(app.pistio.core.social.FriendNudgePlace.FRIENDS, nudgeState, graph.friends.size, recState.isRecording)
    val store = vm.container.messages
    val version by store.version.collectAsStateWithLifecycle()
    val unread = remember(version) { store.unread() }
    val photo = personPhoto(vm)
    val map = mapState?.first
    // Friends at this ski area right now who aren't in the crew yet: "Ana and George are at Campiglio too".
    val here = live.filter { f -> !f.sharingPaused && !f.isStale(now) && map?.boundingBox?.contains(f.position) == true }.map { it.id }
    val suggestion = map?.let { Crew.suggestion(graph, mode, here, it.name, now, sp) }

    val refreshScope = androidx.compose.runtime.rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            Usage.tap("pull_to_refresh")
            refreshing = true
            refreshScope.launch { runCatching { vm.container.refreshFriends(null) }; refreshing = false }
        },
        modifier = Modifier.fillMaxSize(),
    ) {
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
        HeroHeader(null, sp.texts.skiTogether) {
            // The labels grow with the text size only as far as they fit on one line of a small phone (iPhone: the same).
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f))) {
                EvenButtons(Modifier.padding(top = 14.dp, end = 8.dp)) {
                    InviteButton(vm, sp, null, Modifier.heightIn(min = 48.dp), primary = true, onShake = { shaking = true })
                    Button(onClick = { Usage.tap("meet_up"); meetUp = true }, modifier = Modifier.heightIn(min = 48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22376B), contentColor = Color.White)) {
                        Text(GroupChat.meetUp(sp), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Spacer(Modifier.heightIn(min = 6.dp))
            // No friends yet: the friendly empty state comes first, with the three ways to add someone.
            if (emptyState) FriendsEmptyState(vm, sp, onShake = { shaking = true })
            FriendRequestsSection(vm, sp)
            suggestion?.let { s ->
                androidx.compose.material3.Card(Modifier.fillMaxWidth(), colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Look.soft)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(s.title, style = MaterialTheme.typography.titleMedium, color = Look.ink)
                        Text(s.text, style = MaterialTheme.typography.bodySmall)
                        Button(onClick = {
                            Usage.tap("start_crew")
                            if (crew != null) vm.social.addMembers(crew, s.friendIds)
                            else vm.social.createGroup(s.groupName, s.friendIds, vm.userId, vm.settings.current.displayName, activate = true)
                        }, colors = Look.blueButton()) {
                            Text(if (crew == null) sp.texts.startACrew else sp.texts.addToTheCrew)
                        }
                    }
                }
            }

            // At large text the button goes under the heading, so "Groupes" isn't split.
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Box(Modifier.align(Alignment.CenterVertically)) { FriendCardHeading(sp.texts.groups) }
                TextButton(onClick = { Usage.tap("new_group"); newGroup = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(sp.texts.aNewGroup) }
            }
            if (groups.isEmpty()) Text(sp.texts.yourCrewForTheTrip,
                style = MaterialTheme.typography.bodySmall)
            else RowCard {
                groups.sortedBy { it.name }.forEachIndexed { i, g ->
                    if (i > 0) RowLine()
                    val others = members(vm, g).filter { it.id != vm.userId }
                    val last = remember(version, g.id) { store.groupThread(g.id).lastOrNull() }
                    GroupRow(g.name, others.take(2), crew?.id == g.id,
                        last?.let { m -> GroupChat.preview(m, vm.userId, (others.firstOrNull { it.id == m.fromId } ?: vm.social.person(m.fromId))?.name, sp) }
                            ?: GroupChat.members(g.memberIds.size, sp),
                        unread[ChatKey.group(g.id)] ?: 0, sp, photo) { vm.groupChat.value = g.id }
                }
            }

            if (graph.friends.isNotEmpty() || !emptyState) FriendCardHeading(sp.texts.friends)
            if (graph.friends.isEmpty() && !emptyState) Text(sp.texts.noFriendsYetSendAn +
                (if (live.isNotEmpty()) sp.texts.untilThenTheSkiersOn(live.joinToString { it.name }) else ""),
                style = MaterialTheme.typography.bodySmall)
            else if (graph.friends.isNotEmpty()) RowCard {
                // Who wrote to me first, then by name.
                graph.friends.sortedWith(compareBy({ (unread[ChatKey.person(it.id)] ?: 0) == 0 }, { it.name })).forEachIndexed { i, f ->
                    if (i > 0) RowLine()
                    val l = live.firstOrNull { it.id == f.id }
                    val n = unread[ChatKey.person(f.id)] ?: 0
                    val said = if (n > 0) remember(version, f.id) { store.thread(f.id).lastOrNull { it.fromId == f.id } } else null
                    FriendRow(GroupMember(f.id, f.name, f.picture), l != null && !l.sharingPaused && !l.isStale(now), when {
                        said != null -> GroupChat.preview(said, vm.userId, f.name, sp)
                        l == null -> sp.texts.friendsSince(Format.day(f.since))
                        l.sharingPaused -> FriendCard.paused(sp)
                        l.isStale(now) -> FriendCard.kicker(l.updatedAt, l.seenAt, now, true, sp)
                        else -> "${FriendCard.placeWords(l.currentWay, l.activity, sp)} · ${FriendLive.ago(now - l.updatedAt, sp)}"
                    }, n, sp, photo) { friendSheet = f.id }
                }
            }

            BlockedSection(vm, sp)

            Text(sp.texts.whileYouSkiFriendsAtThe,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 12.dp))
            if (!settings.shareLiveLocation) Button(onClick = { Usage.tap("share_my_live_location"); vm.settings.update { it.copy(shareLiveLocation = true) } }, colors = Look.blueButton()) {
                Text(sp.texts.shareMyLiveLocation)
            }
            Spacer(Modifier.heightIn(min = 24.dp))
        }
    }
    NightStatusBar(scroll)
    }

    if (newGroup) NewGroupDialog(vm, sp, onDismiss = { newGroup = false }) { id -> newGroup = false; vm.groupChat.value = id }
}

@Composable
fun InviteButton(vm: AppViewModel, sp: Speech, group: SkiGroup?, modifier: Modifier = Modifier, primary: Boolean = false, onShake: () -> Unit) {
    val context = LocalContext.current
    var askNearby by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    val shareLink: () -> Unit = { shareInvite(context, vm, sp, group) }
    // Adding a friend: shake phones if they're right here, otherwise (and always) a link.
    val onClick: () -> Unit = { if (group == null) { askNearby = true } else { shareLink() } }
    if (primary) {
        Button(onClick = { Usage.tap("add_friend"); onClick() }, modifier = modifier, colors = ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy)) {
            Icon(Icons.Filled.PersonAdd, null); Text("  " + sp.texts.addAFriend, fontWeight = FontWeight.Bold)
        }
    } else {
        TextButton(onClick = { Usage.tap("invite"); onClick() }, modifier = modifier) { Icon(Icons.Filled.Share, null); Text("  " + sp.texts.invite) }
    }
    if (askNearby) AlertDialog(onDismissRequest = { askNearby = false },
        title = { Text(sp.texts.itIsYourFriendNextTo) },
        text = { Text(sp.texts.ifTheyAreYouBoth) },
        // Three answers of the same size, one under the other: they never fit side by side.
        confirmButton = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { Usage.tap("add_friend_shake"); askNearby = false; onShake() }, Modifier.fillMaxWidth().heightIn(min = 48.dp), colors = Look.blueButton()) {
                    Text(sp.texts.yesShakePhones, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(onClick = { Usage.tap("add_friend_find"); askNearby = false; finding = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(sp.texts.noFindThemOnPistio)
                }
                OutlinedButton(onClick = { Usage.tap("add_friend_link"); askNearby = false; shareLink() }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(sp.texts.noSendALink)
                }
            }
        })
    if (finding) FindFriendDialog(vm, sp, onDismiss = { finding = false }, sendLink = { shareLink() })
}

/** What you (or your group) call this lift or slope: add a name, change one or remove it. Opened from its card only. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun NicknameDialog(vm: AppViewModel, sp: Speech, way: MapWay, onDismiss: () -> Unit) {
    TrackScreen("nickname")
    val graph by vm.social.graph.collectAsStateWithLifecycle()
    val aliases by vm.social.aliases.collectAsStateWithLifecycle()
    // From the names as they are now: [sp] was made before the last change to them.
    val existing = remember(aliases, way.id) { vm.container.speech().aliases?.forWay(way.id).orEmpty() }
    val groups = graph.activeGroups(Time.now())
    var phrase by remember { mutableStateOf("") }
    var groupId by remember { mutableStateOf(groups.maxByOrNull { it.createdAt }?.id) }
    // The name being changed; null: a new one.
    var editing by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(sp.texts.whatDoYouCall(sp.shortName(way))) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(phrase, { phrase = it }, Modifier.fillMaxWidth().testTag("nickname"), singleLine = true,
                    placeholder = { Text(sp.texts.n1TheYellowBubble) })
                Text(sp.texts.whoUsesThisName, style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(groupId == null, { Usage.tap("invite_for", mapOf("group" to false)); groupId = null }, { Text(sp.texts.justMeTitle) })
                    groups.forEach { g -> FilterChip(groupId == g.id, { Usage.tap("invite_for", mapOf("group" to true)); groupId = g.id }, { Text(g.name) }) }
                }
                if (existing.isNotEmpty()) {
                    Text(sp.texts.alreadyCalled, style = MaterialTheme.typography.labelMedium)
                    existing.forEach { a ->
                        val mine = a.ownerId == vm.userId
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // Mine: a tap puts it in the field above to change it, the x removes it.
                            Column(Modifier.weight(1f).heightIn(min = 48.dp)
                                .clickable(enabled = mine) { Usage.tap("nickname_edit"); editing = a.id; phrase = a.phrase; groupId = a.groupId }, verticalArrangement = Arrangement.Center) {
                                Text("“${a.phrase}”", fontWeight = FontWeight.Bold, color = if (editing == a.id) Look.link else MaterialTheme.colorScheme.onSurface)
                                Text(listOfNotNull(
                                    if (a.scope == AliasScope.PERSONAL) sp.texts.justMe else graph.groups.firstOrNull { it.id == a.groupId }?.name ?: sp.texts.group,
                                    a.ownerName?.takeIf { !mine }).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (mine) IconButton(onClick = {
                                Usage.tap("nickname_remove")
                                vm.social.removeAlias(a.id)
                                if (editing == a.id) { editing = null; phrase = "" }
                            }) { Icon(Icons.Filled.Close, sp.texts.remove) }
                        }
                    }
                }
                Text(sp.texts.sayTakeMeToN1, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = phrase.isNotBlank(), onClick = {
                Usage.tap("nickname_save")
                val m = vm.map ?: return@TextButton
                editing?.let { vm.social.removeAlias(it) }
                vm.social.addAlias(m.id, way.id, phrase, if (groupId == null) AliasScope.PERSONAL else AliasScope.GROUP, groupId, vm.userId, vm.settings.current.displayName)
                onDismiss()
            }) { Text(sp.texts.save) }
        },
        dismissButton = { TextButton(onClick = { Usage.tap("nickname_cancel"); onDismiss() }) { Text(sp.texts.cancel) } })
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
        title = { Text(if (joined) (if (welcome.invite.link) welcome.invite.groupName.orEmpty() else sp.texts.youreSkiingWith(welcome.invite.fromName)) else sp.texts.inviteTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(welcome.text)
                val who = if (welcome.invite.link) sp.texts.theGroup else welcome.invite.fromName
                if (joined && !settings.shareLiveLocation) Text(sp.texts.shareYourLocationSoCan(who))
            }
        },
        confirmButton = {
            if (joined && !settings.shareLiveLocation) {
                TextButton(onClick = { Usage.tap("invite_share_location"); vm.settings.update { it.copy(shareLiveLocation = true) }; vm.social.welcome.value = null }) {
                    Text(sp.texts.shareMyLocation)
                }
            } else TextButton(onClick = { Usage.tap("invite_ok"); vm.social.welcome.value = null }) { Text("OK") }
        },
        dismissButton = if (joined && !settings.shareLiveLocation) {
            { TextButton(onClick = { Usage.tap("invite_not_now"); vm.social.welcome.value = null }) { Text(sp.texts.notNow) } }
        } else null)
}
