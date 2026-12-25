package app.pistio.android.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.Tab
import app.pistio.android.Usage
import app.pistio.android.data.rememberPhoto
import app.pistio.core.Time
import app.pistio.core.i18n.Speech
import app.pistio.core.social.BatteryGauge
import app.pistio.core.social.Bond
import app.pistio.core.social.FriendCard
import app.pistio.core.social.FriendLive
import app.pistio.core.social.QuickFriendNow
import app.pistio.core.social.QuickMeNow
import app.pistio.core.social.QuickMessages
import app.pistio.core.social.RequestPerson
import kotlinx.coroutines.launch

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
            // Sized by the circle, not by the phone's text size: the line's height too, or large text pushes the letters out of it.
            color = Color.White, fontFamily = PistioType.Display, maxLines = 1,
            fontSize = with(LocalDensity.current) { (size * 0.4f).dp.toSp() }, lineHeight = with(LocalDensity.current) { (size * 0.6f).dp.toSp() })
    }
}

/**
 * Tapping a friend (on the map or in Friends) opens their card ([FriendCardView]): where they are and how fresh that
 * is, the conversation, one-tap and typed messages, and the way to them.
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
    // Not a friend: someone from one of my groups.
    val member = vm.social.person(friendId)
    val picture = saved?.picture ?: member?.picture
    val name = live?.name ?: saved?.name ?: member?.name ?: ""
    // Ages ("1 min ago", the ETA) keep moving while the card is open.
    val tick by produceState(0) { while (true) { kotlinx.coroutines.delay(30_000); value++ } }
    val now = tick.let { Time.now() }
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
    ChatOnScreen(vm, app.pistio.core.social.ChatKey.person(friendId), msgVersion)

    val requests by vm.social.requests.collectAsStateWithLifecycle()
    var bondNote by remember { mutableStateOf<String?>(null) }
    val here by vm.onLocation.collectAsStateWithLifecycle()
    val seen = live?.takeIf { canSee }
    val card = FriendCardState(
        name = name, picture = picture, live = fresh,
        kicker = when {
            live == null -> FriendCard.nothingLive(friendId, graph, now, sp)
            live.sharingPaused -> FriendCard.paused(sp)
            else -> FriendCard.kicker(live.updatedAt, live.seenAt, now, live.isStale(now), sp)
        },
        distance = seen?.let { f -> rec.lastPoint?.coordinate?.let { FriendCard.distance(it.distanceTo(f.position), sp) } },
        place = seen?.let { FriendCard.place(it.currentWay, it.activity, sp) },
        placeLabel = seen?.let { FriendCard.placeLabel(it.currentWay, it.activity, it.updatedAt, it.seenAt, now, it.isStale(now), sp) }.orEmpty(),
        battery = seen?.battery, charging = seen?.charging == true,
        batteryTone = BatteryGauge.tone(seen?.battery ?: 0, seen?.updatedAt ?: now, now),
        batteryLabel = seen?.let { FriendCard.batteryLabel(it.updatedAt, now, sp) }.orEmpty(),
        heading = seen?.heading?.let { FriendLive.headingLine(it, now, sp) },
        messages = thread, suggestions = suggestions,
        way = route?.let { FriendCard.wayLine(it, sp) },
        // "Take me there": only when I'm at the ski area myself.
        canTakeMe = seen != null && here, canShowOnMap = seen != null,
        bond = if (friendId.startsWith("demo-") || name.isEmpty()) Bond.FRIENDS else FriendCard.bond(friendId, graph, requests), bondNote = bondNote,
    )
    val scope = rememberCoroutineScope()
    var writing by rememberSaveable(friendId) { mutableStateOf(false) }
    var askRules by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    val settings by vm.container.settings.state.collectAsStateWithLifecycle()
    val time = remember { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT) }

    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.statusBarsPadding(),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Brand.Powder,
        // The card's header draws the grabber.
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            FriendCardView(card, vm.userId, sp, { time.format(java.util.Date((it * 1000).toLong())) },
                onSend = { app.pistio.android.Usage.tap("friend_quick_message", mapOf("code" to it.code.name)); vm.container.messages.send(it, friendId) },
                onSendText = { app.pistio.android.Usage.tap("friend_typed_message"); vm.container.messages.sendText(it, friendId) },
                canWrite = { settings.messageRulesAgreed.also { if (!it) askRules = true } },
                writing = writing, setWriting = { writing = it },
                onAddFriend = {
                    app.pistio.android.Usage.tap("friend_card_add")
                    val asked = requests.incoming.firstOrNull { it.from?.id == friendId }
                    if (asked != null) vm.social.answer(asked, true, sp.lang)
                    else scope.launch {
                        val (ok, text) = vm.social.sendRequest(friendId, null, name, sp.lang)
                        bondNote = if (ok) null else text
                    }
                },
                onPin = { m, pin ->
                    vm.tab.value = Tab.SKI
                    onDismiss()
                    vm.navigator.navigateTo(pin, m.place ?: name, overview = true)
                },
                onTakeMe = {
                    app.pistio.android.Usage.tap("friend_take_me")
                    vm.tab.value = Tab.SKI
                    onDismiss()
                    seen?.let { vm.navigator.navigateTo(it.position, name, overview = true) }
                },
                onShowOnMap = {
                    vm.tab.value = Tab.SKI
                    onDismiss()
                    vm.showFriendOnMap.value = friendId
                },
                onReportOrBlock = { reporting = true },
                onRemove = if (saved != null) ({ removing = true }) else null,
                avatar = { PersonAvatar(name, picture, 76, if (fresh) Brand.Teal else Color.White.copy(alpha = 0.3f), 4) })
        }
    }
    if (askRules) MessageRulesDialog(sp, onAgree = {
        vm.container.settings.update { it.copy(messageRulesAgreed = true) }
        askRules = false
        writing = true
    }, onCancel = { askRules = false })
    if (removing) AlertDialog(onDismissRequest = { removing = false },
        title = { Text(sp.texts.removeQuestion(name)) },
        text = { Text(sp.texts.youllStopSeeingEachOther) },
        confirmButton = {
            TextButton(onClick = { Usage.tap("remove_friend_confirm"); vm.social.removeFriend(friendId); removing = false; onDismiss() }) { Text(sp.texts.removeFriend, color = Color(0xFFC22F14)) }
        },
        dismissButton = { TextButton(onClick = { Usage.tap("remove_friend_cancel"); removing = false }) { Text(FriendCard.cancel(sp)) } })
    if (reporting) ReportOrBlockDialog(vm, RequestPerson(friendId, name, picture), vm.container.messages.canReport(friendId), sp,
        onBlocked = { reporting = false; onDismiss() }, onClose = { reporting = false })
}

/** While [chat] is on screen (and the app in front) its messages are read (no red number, no notification) and my checkmarks there keep up. */
@Composable
internal fun ChatOnScreen(vm: AppViewModel, chat: String, version: Int) {
    var inFront by remember(chat) { mutableStateOf(false) }
    androidx.lifecycle.compose.LifecycleResumeEffect(chat) {
        vm.container.visibleChat = chat
        inFront = true
        onPauseOrDispose {
            if (vm.container.visibleChat == chat) vm.container.visibleChat = null
            inFront = false
        }
    }
    androidx.compose.runtime.LaunchedEffect(chat, version, inFront) { if (inFront) vm.container.messages.read(chat) }
    // My checkmarks: a new message (mine or theirs) starts the checks over.
    val last = remember(chat, version) { vm.container.messages.last(chat) }
    androidx.compose.runtime.LaunchedEffect(chat, last, inFront) { if (inFront) vm.container.messages.watchReceipts(chat) }
}

/** Before the first typed message on this phone (both stores ask for it): what's not OK, and the Terms. */
@Composable
internal fun MessageRulesDialog(sp: Speech, onAgree: () -> Unit, onCancel: () -> Unit) {
    TrackScreen("message_rules")
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    AlertDialog(onDismissRequest = onCancel,
        title = { Text(FriendCard.rulesTitle(sp)) },
        text = {
            Column {
                Text(FriendCard.rulesText(sp))
                TextButton(onClick = { Usage.tap("message_rules_read"); uri.openUri(app.pistio.android.data.TERMS_URL) }) { Text(FriendCard.rulesRead(sp)) }
            }
        },
        confirmButton = { TextButton(onClick = { Usage.tap("message_rules_agree"); onAgree() }, modifier = Modifier.testTag("agree_rules")) { Text(FriendCard.rulesAgree(sp), fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = { Usage.tap("message_rules_cancel"); onCancel() }) { Text(FriendCard.cancel(sp)) } })
}

/** "Report messages" (when they typed something) and "Block Matei". Both say at once if there's no signal. */
@Composable
private fun ReportOrBlockDialog(vm: AppViewModel, person: RequestPerson, canReport: Boolean, sp: Speech, onBlocked: () -> Unit, onClose: () -> Unit) {
    TrackScreen("report_or_block")
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var reported by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun run(call: suspend () -> Boolean, done: () -> Unit) {
        busy = true; failed = false
        scope.launch { val ok = call(); busy = false; if (ok) done() else failed = true }
    }
    AlertDialog(onDismissRequest = onClose,
        title = { Text(FriendCard.reportOrBlock(sp)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (reported) Text(FriendCard.reported(sp), fontWeight = FontWeight.Bold)
                else if (canReport) Text(FriendCard.reportText(sp))
                Text(FriendCard.blockText(sp))
                if (failed) Text(FriendCard.offline(sp), fontWeight = FontWeight.Bold)
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                if (canReport && !reported) TextButton(enabled = !busy, modifier = Modifier.testTag("report_messages"),
                    onClick = { Usage.tap("report_messages"); run({ vm.social.reportMessages(person.id) }) { reported = true } }) { Text(FriendCard.report(sp)) }
                TextButton(enabled = !busy, modifier = Modifier.testTag("block_person"), onClick = {
                    Usage.tap("block_person")
                    run({ vm.social.block(person) }) { vm.container.messages.forget(person.id); onBlocked() }
                }) { Text(FriendCard.block(person.name, sp), color = Color(0xFFC22F14)) }
                TextButton(onClick = { Usage.tap("report_or_block_close"); onClose() }) { Text(if (reported) sp.texts.done else FriendCard.cancel(sp)) }
            }
        })
}
