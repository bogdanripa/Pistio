package app.pistio.android.ui

import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.heightIn

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.DownhillSkiing
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.Tab
import app.pistio.android.data.rememberPhoto
import app.pistio.core.Time
import app.pistio.core.activity.ActivityKind
import app.pistio.core.social.QuickCode
import app.pistio.core.social.QuickFriendNow
import app.pistio.core.social.QuickMeNow
import app.pistio.core.social.QuickMessage
import app.pistio.core.social.QuickMessages
import app.pistio.core.social.QuickSuggestion
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Place

/** A person's round picture: their photo, or their initial on a colour that's always theirs. */
@Composable
fun PersonAvatar(name: String, picture: String?, size: Int = 38, ring: Color? = null, ringWidth: Int = 3) {
    val photo = rememberPhoto(picture)
    val clean = name.removeSuffix(" (demo)")
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(Color(friendColor(clean)))
            .then(if (ring != null) Modifier.border(ringWidth.dp, ring, CircleShape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (photo != null) Image(photo, null, Modifier.size(size.dp).clip(CircleShape), contentScale = ContentScale.Crop)
        else Text(clean.split(" ").filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" },
            color = Color.White, fontFamily = PistioType.Display, fontSize = (size * 0.4).sp)
    }
}

/**
 * Tapping a friend (on the map or in Friends): where they are, how fresh that is, their battery,
 * how far away, one tap to get a route to them, and one-tap messages ("You OK?", "Wait for me") with the
 * conversation underneath.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FriendSheet(vm: AppViewModel, friendId: String, onDismiss: () -> Unit) {
    TrackScreen("friend_sheet")
    val graph by vm.social.graph.collectAsStateWithLifecycle()
    val liveAll by vm.friends.friends.collectAsStateWithLifecycle()
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val sp = vm.container.speech()
    val saved = graph.friends.firstOrNull { it.id == friendId }
    val live = liveAll.firstOrNull { it.id == friendId }
    val name = live?.name ?: saved?.name ?: ""
    val now = Time.now()
    val canSee = live != null && !live.sharingPaused

    val fresh = canSee && live?.isStale(now) == false
    // The way to them, for "≈ 6 min · 1.2 km · 1 lift" under the button.
    val route = remember(live?.position, rec.lastPoint?.coordinate) {
        val (map, router) = vm.mapState.value ?: return@remember null
        val me = rec.lastPoint?.coordinate ?: return@remember null
        val node = live?.takeIf { canSee }?.let { map.nearestNode(it.position) } ?: return@remember null
        if (map.boundingBox?.contains(me) != true) null
        else router.directions(me, vm.navigator.ridingLift(me), node, vm.navigator.profile(), vm.container.conditions())
    }

    // Read here so a message sent or received redraws the thread (a delegated state that's never read doesn't).
    val msgVersion by vm.container.messages.version.collectAsStateWithLifecycle()
    val active by vm.navigator.active.collectAsStateWithLifecycle()
    val thread = remember(msgVersion, friendId) { vm.container.messages.thread(friendId) }
    val suggestions = run {
        val toFriend = active?.let { it.title == name && it.state != app.pistio.core.routing.RouteProgress.State.ARRIVED && !it.awaitingStart } == true
        val me = QuickMeNow(
            position = rec.lastPoint?.coordinate,
            activity = if (rec.isRecording) rec.state else null,
            stillForS = if (rec.isRecording) QuickMessages.stillFor((rec.track.takeLast(150) + listOfNotNull(rec.lastPoint)).distinctBy { it.time }, now) else null,
            route = active?.takeIf { !toFriend && !it.awaitingStart && it.previewArea == null }?.route,
            navigatingToFriend = toFriend,
            etaToFriendS = if (toFriend) active?.remainingSeconds else route?.duration,
            heading = vm.container.headingTo(),
        )
        val friend = QuickFriendNow(
            position = live?.takeIf { canSee }?.position, activity = live?.takeIf { canSee }?.activity, fresh = fresh,
            stillForS = live?.takeIf { canSee }?.stillSince?.let { now - it }, heading = live?.takeIf { canSee }?.heading,
        )
        QuickMessages.suggest(vm.map, me, friend, thread, vm.userId, now, sp)
    }
    val question = QuickMessages.pendingQuestion(thread, vm.userId, now)
    androidx.compose.runtime.DisposableEffect(friendId) {
        vm.container.visibleFriendSheet = friendId
        onDispose { if (vm.container.visibleFriendSheet == friendId) vm.container.visibleFriendSheet = null }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 18.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // Hero: who, and what they're doing right now.
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Brand.hero).padding(18.dp),
                verticalAlignment = Alignment.CenterVertically) {
                PersonAvatar(name, saved?.picture, 68, if (fresh) Brand.Teal else Color.White.copy(alpha = 0.3f))
                Column(Modifier.padding(start = 14.dp)) {
                    FitText(name.uppercase(), fontFamily = PistioType.Display, fontSize = 28.sp, color = Color.White, maxLines = 2, minScale = 0.6f)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (fresh) { Box(Modifier.size(8.dp).background(Brand.Teal, CircleShape)); Text("  ", fontSize = 4.sp) }
                        Text(when {
                            live == null -> saved?.let { sp.t("Not sharing location right now · friends since ${Format.day(it.since)}",
                                "Nu își partajează locația acum · prieteni din ${Format.day(it.since)}") }.orEmpty()
                            live.sharingPaused -> sp.t("Location paused", "Locație pe pauză")
                            live.isStale(now) -> sp.t("Last seen ${sp.minutes(now - live.updatedAt)} ago", "Văzut ultima dată acum ${sp.minutes(now - live.updatedAt)}")
                            else -> sp.t("Live · updated ${sp.minutes(now - live.updatedAt)} ago", "Live · actualizat acum ${sp.minutes(now - live.updatedAt)}")
                        }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.8f))
                    }
                }
            }
            if (name.isNotEmpty()) QuickMessageBar(name, suggestions, question, sp) { app.pistio.android.Usage.tap("friend_quick_message"); vm.container.messages.send(it, friendId) }
            if (live != null && canSee) live.heading?.let { FriendHeadingRow(it, live.updatedAt, sp) }
            // "Take me to <friend>": only when I'm on location myself.
            val here by vm.onLocation.collectAsStateWithLifecycle()
            if (live != null && canSee) {
                // Facts: equal columns.
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                    .padding(vertical = 14.dp)) {
                    FriendStat(Icons.Filled.DownhillSkiing, live.currentWay ?: when (live.activity) {
                        ActivityKind.SKIING -> sp.t("Skiing", "Schiază")
                        ActivityKind.LIFT -> sp.t("On a lift", "Pe teleschi")
                        else -> sp.t("Paused", "Pauză")
                    }, sp.t("Now", "Acum"), Modifier.weight(1f))
                    rec.lastPoint?.coordinate?.let { me ->
                        FriendStat(Icons.Filled.NearMe, sp.distance(me.distanceTo(live.position)), sp.t("Away", "Distanță"), Modifier.weight(1f))
                    }
                    live.battery?.let {
                        Column(Modifier.weight(1f).padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            BatteryGlyph(it, live.charging, live.updatedAt, sp, height = 13.dp)
                            Spacer(Modifier.height(4.dp))
                            Text(sp.t("Battery", "Baterie").uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (here) Button(onClick = {
                    app.pistio.android.Usage.tap("friend_take_me")
                    vm.tab.value = Tab.SKI
                    onDismiss()
                    vm.navigator.navigateTo(live.position, name, overview = true)
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Night)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Directions, null)
                            Text("  " + sp.t("Take me to $name", "Du-mă la $name"), fontWeight = FontWeight.Bold)
                        }
                        route?.let {
                            Text(app.pistio.core.routing.RouteAdvice.about(it.duration) + " · " + app.pistio.core.routing.RouteAdvice.detailLine(it, sp),
                                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            ShowOnMapButton(enabled = canSee, stale = live?.isStale(now) == true,
                ago = live?.let { sp.minutes(now - it.updatedAt) } ?: "", sp = sp) {
                vm.tab.value = Tab.SKI
                onDismiss()
                vm.showFriendOnMap.value = friendId
            }
            if (thread.isNotEmpty()) QuickThread(thread, vm.userId, sp) { m, pin ->
                vm.tab.value = Tab.SKI
                onDismiss()
                vm.navigator.navigateTo(pin, m.place ?: name, overview = true)
            } else if (name.isNotEmpty()) Text(QuickMessages.emptyLine(name, sp), Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "You OK? 🙂" "ETA?" "Wait for me": one tap each. Replies to their open question come first, in teal, under it. */
@Composable
private fun QuickMessageBar(name: String, suggestions: List<QuickSuggestion>, question: QuickMessage?, sp: app.pistio.core.i18n.Speech, send: (QuickSuggestion) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (question != null) {
            Text("${app.pistio.core.social.FriendsSkiing.firstName(name)}: ${QuickMessages.text(question, sp)}",
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2,
                color = if (question.quickCode == QuickCode.NEED_HELP) Color(0xFFD32F2F) else MaterialTheme.colorScheme.onSurface)
        } else {
            Text(QuickMessages.sectionTitle(sp).uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            suggestions.forEach { s ->
                val help = s.isReply && s.code == QuickCode.NEED_HELP
                val bg = when { help -> Color(0xFFD32F2F); s.isReply -> Brand.Teal; else -> MaterialTheme.colorScheme.surfaceVariant }
                val fg = when { help -> Color.White; s.isReply -> Brand.Night; else -> MaterialTheme.colorScheme.onSurface }
                Row(Modifier.testTag("quick_suggestion").clip(RoundedCornerShape(50)).background(bg).clickable { send(s) }.padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (s.code == QuickCode.HERE || (s.spot != null && s.code != QuickCode.NEED_HELP)) {
                        Icon(Icons.Filled.Place, null, Modifier.size(14.dp), tint = fg); Spacer(Modifier.width(4.dp))
                    }
                    Text(s.label, color = fg, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                }
            }
        }
    }
}

/** The conversation, slim: mine on the right in teal, theirs on the left; a pinned one opens the way there. */
@Composable
private fun QuickThread(messages: List<QuickMessage>, meId: String, sp: app.pistio.core.i18n.Speech, go: (QuickMessage, app.pistio.core.Coordinate) -> Unit) {
    val fmt = remember { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        messages.takeLast(8).forEach { m ->
            val mine = m.fromId == meId
            val help = m.quickCode == QuickCode.NEED_HELP
            Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                Column(Modifier.fillMaxWidth(0.8f), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                    val bg = when { help -> Color(0xFFD32F2F); mine -> Brand.Teal.copy(alpha = if (m.isPending) 0.5f else 0.9f); else -> MaterialTheme.colorScheme.surfaceVariant }
                    val fg = when { help -> Color.White; mine -> Brand.Night; else -> MaterialTheme.colorScheme.onSurface }
                    Row(Modifier.clip(RoundedCornerShape(16.dp)).background(bg)
                        .then(m.pin?.let { p -> Modifier.clickable { go(m, p) } } ?: Modifier)
                        .padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (m.pin != null) { Icon(Icons.Filled.Place, null, Modifier.size(14.dp), tint = fg); Spacer(Modifier.width(4.dp)) }
                        Text(QuickMessages.text(m, sp), color = fg, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    }
                    Text(listOfNotNull(fmt.format(java.util.Date((m.at * 1000).toLong())), if (mine) QuickMessages.stateLine(m, sp) else null).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall, color = if (m.isFailed) Color(0xFFD32F2F) else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun FriendStat(icon: ImageVector, value: String, label: String, modifier: Modifier, tint: Color = MaterialTheme.colorScheme.onSurface) {
    Column(modifier.padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(18.dp), tint = Brand.Blue)
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = tint, maxLines = 2,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
