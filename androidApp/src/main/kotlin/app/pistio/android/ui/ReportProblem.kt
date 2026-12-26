package app.pistio.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.pistio.android.AppViewModel
import app.pistio.android.BuildConfigShim
import app.pistio.android.Usage
import app.pistio.android.data.Connectivity
import app.pistio.core.Time
import app.pistio.core.community.ClosedAnswer
import app.pistio.core.community.ClosedForGood
import app.pistio.core.community.ProblemKind
import app.pistio.core.community.ProblemReport
import app.pistio.core.map.MapWay
import app.pistio.core.map.PointOfInterest

/**
 * "Report a problem": wrong map, danger, wrong hut info, a bad community report or name, offensive
 * content, or the app misbehaving. About a slope or lift, a hut, or in general.
 * "Closed for good" is one of the choices for a slope or lift, from anywhere: it's gone from my map at once, with Undo here.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReportProblemSheet(vm: AppViewModel, way: MapWay? = null, poi: PointOfInterest? = null, contributionId: String? = null, onDone: () -> Unit) {
    TrackScreen("report_problem")
    val sp = vm.container.speech()
    val kinds = when {
        way != null -> ProblemReport.forWay
        poi != null -> ProblemReport.forPoi
        else -> ProblemReport.general
    }
    var kind by remember { mutableStateOf<ProblemKind?>(if (contributionId != null) ProblemKind.BAD_REPORT else null) }
    // "Closed for good" is picked instead of a kind.
    var closed by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var sent by remember { mutableStateOf(false) }
    // Sent without signal: it waits on this phone and goes out once there's a connection.
    var sentOffline by remember { mutableStateOf(false) }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val all by vm.contributions.all.collectAsStateWithLifecycle()
    val online by Connectivity.online.collectAsStateWithLifecycle()
    val said = all.filter { it.resortId == vm.map?.id }
    fun say(way: MapWay, answer: ClosedAnswer) {
        vm.closedForGood(way, answer)
        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
        if (answer == ClosedAnswer.UNDO) { sent = false; closed = false }
    }
    val closedForGood: @Composable (MapWay) -> Unit = { w ->
        ClosedForGoodView(ClosedForGood.card(w, said, online, Time.now(), sp),
            onClosed = { say(w, ClosedAnswer.CLOSED) }, onRuns = { say(w, ClosedAnswer.RUNS) }, onUndo = { say(w, ClosedAnswer.UNDO) })
    }
    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Header like Contribute: kicker, title, what it's about.
        Column {
            Text(sp.texts.reportAProblem.uppercase(), style = MaterialTheme.typography.labelMedium,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = Brand.Blue, letterSpacing = 1.5.sp)
            Text(sp.texts.whatsWrong.uppercase(), style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface)
            // Large text: the name goes on a line of its own.
            if (way != null) FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(sp.texts.aboutPart.trim(), Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                WayBadge(way, sp)
            } else poi?.let {
                Text(sp.texts.aboutPart + sp.poiName(it, vm.map), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (sent) {
            if (closed && way != null) closedForGood(way) else {
                val k = remember { androidx.compose.animation.core.Animatable(0.6f) }
                LaunchedEffect(Unit) { k.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.45f, stiffness = 400f)) }
                Row(Modifier.fillMaxWidth().background(Brand.hero, RoundedCornerShape(22.dp)).padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.CheckCircle, null, Modifier.size(44.dp).graphicsLayer { scaleX = k.value; scaleY = k.value }, tint = Brand.Teal)
                    androidx.compose.foundation.layout.Spacer(Modifier.width(14.dp))
                    Column {
                        Text(sp.texts.thanks.uppercase(), style = MaterialTheme.typography.headlineSmall, color = Color.White)
                        Text(if (sentOffline) sp.texts.savedOfflineWellSendIt else sp.texts.reportsLikeThisKeepPistio,
                            style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.85f))
                    }
                }
            }
            Button(onClick = { Usage.tap("problem_done"); onDone() }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Brand.Blue)) { Text(sp.texts.done, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) }
            androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
            return@Column
        }
        fun tick() = haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
        kinds.forEach { k ->
            ProblemChoice(k.icon, k.label(sp), k.hint(sp), kind == k, danger = k == ProblemKind.DANGER) { Usage.tap("problem_kind", mapOf("kind" to k.name)); kind = k; closed = false; tick() }
            if (k == ProblemKind.MAP_WRONG && way != null) {
                if (ClosedForGood.about(way, said) == null) {
                    ProblemChoice(Icons.Filled.Block, sp.texts.closedForGood, sp.texts.closedForGoodInvite, closed,
                        Modifier.testTag("closed_for_good_choice")) { Usage.tap("problem_kind", mapOf("kind" to "closed_for_good")); kind = null; closed = true; tick() }
                } else closedForGood(way) // someone said so already: what's known, and my answer
            }
        }
        // "Closed for good" needs no words, and where I am doesn't matter.
        if (!closed) OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), minLines = 3, shape = RoundedCornerShape(16.dp),
            placeholder = { Text(sp.texts.tellUsMoreOptional) })
        Button(enabled = kind != null || closed, modifier = Modifier.fillMaxWidth().testTag("send_report").heightIn(min = 52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Brand.Blue), onClick = {
            Usage.tap("problem_send", mapOf("kind" to kind?.name, "closed" to closed))
            if (closed && way != null) {
                say(way, ClosedAnswer.CLOSED)
                sent = true
                return@Button
            }
            val k = kind ?: return@Button
            val map = vm.mapState.value?.first
            vm.container.problems.submit(ProblemReport.create(k, text, vm.container.userId, Time.now(), map?.id, way?.id, poi?.id,
                contributionId, vm.tracker.state.value.lastPoint?.coordinate ?: poi?.coordinate ?: way?.geometry?.firstOrNull(),
                "android ${BuildConfigShim.VERSION}"))
            // Something someone added is wrong or offensive: stop showing it to me right away.
            if (contributionId != null && (k == ProblemKind.OFFENSIVE || k == ProblemKind.BAD_REPORT)) {
                vm.contributions.dispute(contributionId, vm.container.userId)
            }
            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
            sentOffline = !Connectivity.online.value
            sent = true
        }) { Text(sp.texts.sendReport, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) }
        if (!closed) Text(sp.texts.yourLocationIsAttachedSo,
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
    }
}

private val ProblemKind.icon: ImageVector
    get() = when (this) {
        ProblemKind.MAP_WRONG -> Icons.Filled.Map
        ProblemKind.DANGER -> Icons.Filled.Warning
        ProblemKind.HUT_INFO -> Icons.Filled.Home
        ProblemKind.BAD_REPORT -> Icons.Filled.Flag
        ProblemKind.OFFENSIVE -> Icons.Filled.Block
        ProblemKind.APP_BUG -> Icons.Filled.BugReport
        else -> Icons.Filled.MoreHoriz
    }

/** One kind of problem as a card: icon, label, and (when picked) what it covers. */
@Composable
private fun ProblemChoice(icon: ImageVector, label: String, hint: String, selected: Boolean, modifier: Modifier = Modifier,
                          danger: Boolean = false, pick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surface)
        .border(if (selected) 2.dp else 1.dp, if (selected) Brand.Blue else MaterialTheme.colorScheme.outlineVariant, shape)
        // usage: logged by the caller
        .selectable(selected, onClick = pick).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).background(if (selected) Brand.Blue else Brand.Blue.copy(alpha = 0.1f), RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp), tint = if (selected) Color.White else if (danger) Brand.Signal else Brand.Blue)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface)
            if (selected && hint.isNotEmpty()) {
                Text(hint, style = MaterialTheme.typography.bodySmall, color = if (danger) Brand.Signal else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Icon(if (selected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, null,
            tint = if (selected) Brand.Blue else MaterialTheme.colorScheme.outline)
    }
}
