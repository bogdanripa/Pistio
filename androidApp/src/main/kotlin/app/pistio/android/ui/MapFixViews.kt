package app.pistio.android.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.Usage
import app.pistio.core.community.Contribution
import app.pistio.core.community.MissingWay
import app.pistio.core.community.NewSlopes
import app.pistio.core.community.SpotRow
import app.pistio.core.i18n.Speech
import app.pistio.core.map.LiftType
import app.pistio.core.map.MapWay
import app.pistio.core.map.PisteDifficulty
import kotlinx.coroutines.launch

/**
 * A row that swipes left to a red "Not here": a short swipe shows the button, a long one does it. TalkBack offers it
 * as an action. [content] keeps its own background, or the button would show through.
 */
@Composable
internal fun SwipeAway(label: String, onAway: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    // The button is as wide as its words need at this text size.
    val open = with(density) { (112.dp * density.fontScale.coerceIn(1f, 1.5f)).toPx() }
    var x by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableFloatStateOf(1f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    fun away() {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        x = 0f
        onAway()
    }
    Box(modifier.fillMaxWidth().clipToBounds().semantics { customActions = listOf(CustomAccessibilityAction(label) { Usage.tap("not_here", mapOf("swiped" to false)); away(); true }) }) {
        if (x < 0f) Box(Modifier.matchParentSize().background(Brand.Signal), contentAlignment = Alignment.CenterEnd) {
            Box(Modifier.fillMaxHeight().width(with(density) { open.toDp() }).clickable(role = Role.Button, onClick = { Usage.tap("not_here", mapOf("swiped" to true)); away() }).testTag("not_here")
                .padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                Text(label, color = Brand.Night, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, textAlign = TextAlign.Center)
            }
        }
        Box(Modifier.offset { IntOffset(x.toInt(), 0) }.draggable(rememberDraggableState { x = (x + it).coerceIn(-width, 0f) }, Orientation.Horizontal,
            onDragStopped = { v ->
                if (x < -width * 0.6f) { Usage.tap("not_here", mapOf("swiped" to true, "whole" to true)); away() }
                else { val to = if (x < -open / 2 || v < -1500f) -open else 0f; scope.launch { animate(x, to) { value, _ -> x = value } } }
            }).fillMaxWidth().onSizeChanged { width = it.width.toFloat() }) { content() }
    }
}

/** What the map has at the end of a slope or lift, one line each: tap opens it, a swipe says it isn't there. Under them, "Something missing?". */
@Composable
internal fun SpotRows(rows: List<SpotRow>, sp: Speech, badge: @Composable (MapWay) -> Unit, onPick: (MapWay) -> Unit, onAway: (SpotRow) -> Unit,
                      onUndo: (Contribution) -> Unit, onMissing: () -> Unit) {
    val large = undoBelow()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (rows.isNotEmpty()) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface).testTag("spot_rows")) {
            rows.forEachIndexed { i, r ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = 14.dp))
                // The whole row moves with what it stands for: a row made outside the key keeps the name of its old place.
                androidx.compose.runtime.key(r.ways.firstOrNull()?.id ?: r.said?.id) {
                    val said = r.said
                    val line: @Composable () -> Unit = {
                        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                            .then(if (r.ways.isNotEmpty()) Modifier.clickable { Usage.tap("spot_row"); onPick(r.ways.first()) } else Modifier)
                            .heightIn(min = 56.dp).padding(start = 14.dp, end = if (said == null) 14.dp else 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.alpha(if (said != null && r.missing == null) 0.45f else 1f)) { badge(r.ways.firstOrNull() ?: r.missing!!.way("")) }
                            Column(Modifier.weight(1f)) {
                                Text(r.title, fontFamily = PistioType.Body, fontWeight = FontWeight.Bold, fontSize = 15.sp, lineHeight = 20.sp,
                                    color = if (said != null && r.missing == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                                Text(r.detail, fontFamily = PistioType.Body, fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (said != null && large) UndoLink(sp) { onUndo(said) }
                            }
                            if (said != null && !large) UndoLink(sp) { onUndo(said) }
                        }
                    }
                    if (said == null) SwipeAway(sp.texts.notHere, { onAway(r) }, Modifier.testTag("spot_row")) { line() } else line()
                }
            }
        }
        if (rows.any { it.said == null }) FixHint(sp.texts.notHereHint)
        MissingLink("something_missing", sp.texts.somethingMissing, onMissing)
    }
}

@Composable
internal fun FixHint(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.padding(horizontal = 4.dp), fontFamily = PistioType.Body, fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** At large text Undo goes under the words: beside them, a long name would break letter by letter. */
@Composable
private fun undoBelow() = LocalDensity.current.fontScale >= 1.3f

/** A row that can be undone. */
@Composable
internal fun WithUndo(sp: Speech, onUndo: () -> Unit, row: @Composable (Modifier) -> Unit) {
    if (undoBelow()) Column(Modifier.fillMaxWidth()) { row(Modifier.fillMaxWidth()); UndoLink(sp, onUndo) }
    else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { row(Modifier.weight(1f)); UndoLink(sp, onUndo) }
}

@Composable
internal fun UndoLink(sp: Speech, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = { Usage.tap("fix_undo"); onClick() }).padding(horizontal = 12.dp).testTag("fix_undo"),
        contentAlignment = Alignment.Center) {
        Text(sp.texts.undo, color = Look.link, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
    }
}

@Composable
internal fun MissingLink(control: String, text: String, onClick: () -> Unit) {
    Row(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { Usage.tap(control); onClick() }.padding(horizontal = 4.dp).testTag("something_missing"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Filled.Add, null, tint = Look.link, modifier = Modifier.size(20.dp))
        Text(text, color = Look.link, fontFamily = PistioType.Body, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}

/** [MissingForm] in its own sheet, above the keyboard. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun MissingSheet(sp: Speech, where: String?, onDismiss: () -> Unit, onSend: (MissingWay) -> Unit) {
    TrackScreen("missing_sheet")
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding().padding(bottom = 16.dp)) {
            MissingForm(sp, where) { onSend(it); onDismiss() }
        }
    }
}

/**
 * "What do you see?": a slope with its colour, or a lift with its kind, and what the sign says. [where] is where it starts,
 * as a sentence; null when they aren't there, and then it's asked in words.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MissingForm(sp: Speech, where: String?, onSend: (MissingWay) -> Unit) {
    var lift by remember { mutableStateOf(false) }
    var colour by remember { mutableStateOf<PisteDifficulty?>(null) }
    var kind by remember { mutableStateOf<LiftType?>(null) }
    var label by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    val ready = (if (lift) kind != null else colour != null) && (where != null || note.isNotBlank())
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column {
            Text(sp.texts.somethingMissing.uppercase(), fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp, letterSpacing = 1.5.sp, color = Look.link)
            Text(sp.texts.whatDoYouSee.uppercase(), fontFamily = PistioType.Display, fontSize = 30.sp, lineHeight = 38.sp, color = MaterialTheme.colorScheme.onSurface)
            where?.let { Text(it, fontFamily = PistioType.Body, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 21.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Pick("missing_slope", sp.texts.aSlopeChoice, !lift, Brand.Blue, Modifier.testTag("missing_slope")) { lift = false }
            Pick("missing_lift", sp.texts.aLiftChoice, lift, Brand.Blue, Modifier.testTag("missing_lift")) { lift = true }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (lift) for (t in listOf(LiftType.CHAIR_LIFT, LiftType.GONDOLA, LiftType.DRAG_LIFT, LiftType.CABLE_CAR, LiftType.MAGIC_CARPET))
                Pick("missing_kind_${t.name}", sp.liftKind(t).replaceFirstChar { it.uppercase() }, kind == t, Brand.Blue, Modifier.testTag("missing_kind_${t.name}")) { kind = t }
            else for (d in listOf(PisteDifficulty.NOVICE, PisteDifficulty.EASY, PisteDifficulty.INTERMEDIATE, PisteDifficulty.ADVANCED))
                Pick("missing_colour_${d.name}", sp.colour(d).replaceFirstChar { it.uppercase() }, colour == d, Color(app.pistio.core.map.PisteMapStyle.pisteColor(d).toInt()), Modifier.testTag("missing_colour_${d.name}"), dot = true) { colour = d }
        }
        OutlinedTextField(label, { label = it.take(60) }, Modifier.fillMaxWidth().testTag("missing_label"), singleLine = true, shape = RoundedCornerShape(16.dp),
            placeholder = { Text(sp.texts.missingName) })
        if (where == null) OutlinedTextField(note, { note = it.take(300) }, Modifier.fillMaxWidth().testTag("missing_note"), minLines = 2, shape = RoundedCornerShape(16.dp),
            placeholder = { Text(sp.texts.missingWhere) })
        FixHint(if (where == null) sp.texts.missingFar else if (lift) sp.texts.missingDrawsLift else sp.texts.missingDraws)
        Button(onClick = { Usage.tap("missing_send", mapOf("lift" to lift)); onSend(MissingWay(lift, colour.takeIf { !lift }, kind.takeIf { lift }, label.trim(), note.trim(), placed = where != null)) },
            enabled = ready, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("missing_send"),
            colors = Look.blueButton()) {
            Text(sp.texts.addToMap, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
        }
    }
}

/** One choice as a chunky pill: its colour fills it once picked. */
@Composable
internal fun Pick(control: String, text: String, on: Boolean, color: Color, modifier: Modifier, dot: Boolean = false, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(modifier.heightIn(min = 52.dp).clip(shape).background(if (on) color else MaterialTheme.colorScheme.surface)
        .border(2.dp, if (on) color else MaterialTheme.colorScheme.outlineVariant, shape).selectable(on, role = Role.RadioButton) { Usage.tap(control, mapOf("on" to !on)); onClick() }
        .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (on) Icon(Icons.Filled.CheckCircle, null, tint = Color.White, modifier = Modifier.size(18.dp))
        else if (icon != null) Icon(icon, null, tint = Look.link, modifier = Modifier.size(18.dp))
        else if (dot) Box(Modifier.size(18.dp).background(color, RoundedCornerShape(9.dp)).border(1.dp, Look.badgeEdge, RoundedCornerShape(9.dp)))
        Text(text, color = if (on) Color.White else MaterialTheme.colorScheme.onSurface, fontFamily = PistioType.Body, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

/** "You skied off our map": said once, before the first such stretch is sent. Never on a ski day. */
@Composable
fun NewSlopesNote(vm: AppViewModel) {
    val waiting by vm.container.newSlopes.waiting.collectAsStateWithLifecycle()
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    if (waiting == null || rec.isRecording) return
    val sp = vm.container.speech()
    AlertDialog(
        // It has to be answered: closing it by accident would be a yes nobody gave.
        onDismissRequest = {},
        title = { Text(NewSlopes.title(sp)) },
        text = { Text(NewSlopes.text(sp), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = { Usage.tap("new_slopes_ok"); vm.container.newSlopes.answer(send = true) }, modifier = Modifier.testTag("new_slopes_ok")) { Text("OK") } },
        dismissButton = { TextButton(onClick = { Usage.tap("new_slopes_dont_send"); vm.container.newSlopes.answer(send = false) }) { Text(NewSlopes.dontSend(sp)) } },
    )
}

/** What Pistio's team can see: said once to whoever had an account before the privacy page said it. Never on a ski day. */
@Composable
fun StaffAccessNote(vm: AppViewModel) {
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    val slopes by vm.container.newSlopes.waiting.collectAsStateWithLifecycle()
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val demo by vm.demoStaffAccess.collectAsStateWithLifecycle()
    if (rec.isRecording || slopes != null) return
    if (!demo && (settings.staffAccessTold || vm.container.account.isGuest)) return
    val sp = vm.container.speech()
    val uri = LocalUriHandler.current
    fun told() { vm.demoStaffAccess.value = false; vm.settings.update { it.copy(staffAccessTold = true) } }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(sp.texts.staffAccessTitle) },
        text = { Text(sp.texts.staffAccessText, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = { Usage.tap("staff_access_ok"); told() }, modifier = Modifier.testTag("staff_access_ok")) { Text("OK") } },
        dismissButton = { TextButton(onClick = { Usage.tap("staff_access_privacy"); told(); uri.openUri("${app.pistio.android.data.PRIVACY_URL}#staff") }) { Text(sp.texts.privacyPolicy) } },
    )
}
