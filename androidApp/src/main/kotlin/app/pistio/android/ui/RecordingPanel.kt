@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.pistio.android.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import app.pistio.android.Usage
import app.pistio.android.data.texts
import androidx.compose.runtime.produceState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DownhillSkiing
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloat
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.core.Time
import app.pistio.core.i18n.Speech

/** A live number with a smaller unit beside it; three equal columns. */
@Composable
private fun LiveStat(value: String, unit: String, label: String, modifier: Modifier, color: Color = Color.White) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, fontFamily = PistioType.Display, fontSize = 30.sp, color = color, maxLines = 1)
            if (unit.isNotEmpty()) Text(" $unit", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                color = color.copy(alpha = 0.75f), modifier = Modifier.padding(bottom = 5.dp), maxLines = 1)
        }
        // The gap keeps "PRZEWYŻSZENIE" off its neighbour.
        FitText(label.uppercase(), Modifier.padding(end = 8.dp), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp,
            color = Color.White.copy(alpha = 0.6f), maxLines = 1)
    }
}

/** The closed drawer: the clock and the day's three numbers on one row, their units in the labels. */
@Composable
private fun PeekNumbers(clock: String, since: String, st: app.pistio.core.activity.SkiDayStats, sp: Speech) {
    @Composable fun androidx.compose.foundation.layout.RowScope.number(value: String, label: String, share: Float, color: Color = Color.White, end: Int = 8) =
        Column(Modifier.weight(share).padding(end = end.dp)) {
            FitText(value, fontFamily = PistioType.Display, fontSize = 26.sp, style = MaterialTheme.typography.headlineSmall, color = color, maxLines = 1, minScale = 0.6f)
            FitText(label.uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.65f), maxLines = 1, minScale = 0.6f)
        }
    Row(Modifier.padding(top = 2.dp).testTag("peek_numbers")) {
        number(clock, since, 1.4f)
        if (st.runs > 0) {
            number("${st.runs}", sp.texts.runs, 1.05f)
            number(Format.speedNumber(st.topSpeed), sp.texts.maxKmh, 1.05f, Brand.Teal)
            number(Format.distanceNumber(st.downhillDistance), Format.distanceUnit(st.downhillDistance), 0.8f, end = 0)
        }
    }
}

/** Recording: a red dot that breathes. */
@Composable
private fun PulsingDot() {
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "rec")
    val k by t.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1400)), label = "pulse")
    Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(10.dp).graphicsLayer { scaleX = 1 + 1.2f * k; scaleY = scaleX; alpha = 1 - k }.background(Brand.Signal.copy(alpha = 0.5f), CircleShape))
        Box(Modifier.size(10.dp).background(Brand.Signal, CircleShape))
    }
}

/**
 * Live day, as a drawer: peek (what I'm doing, then the clock and three numbers on one row), half (all numbers, Finish), full (all the way
 * up: today's runs and lifts, scrolling, with Pause and Finish kept at the bottom). [stop]: 0 peek, 1 half, 2 full.
 */
@Composable
internal fun RecordingPanel(vm: AppViewModel, sp: Speech, stop: Int, onStop: (Int) -> Unit, modifier: Modifier = Modifier) {
    val s by vm.tracker.state.collectAsStateWithLifecycle()
    val mapState by vm.mapState.collectAsStateWithLifecycle()
    var now by remember { mutableDoubleStateOf(Time.now()) }
    var confirm by remember { mutableStateOf(false) }
    var confirmUndo by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    val currentStop by androidx.compose.runtime.rememberUpdatedState(stop)
    LaunchedEffect(Unit) { while (true) { now = Time.now(); kotlinx.coroutines.delay(1000) } }
    val label = Color.White.copy(alpha = 0.6f)
    val st = s.liveStats
    Box(modifier.testTag("recording_panel").offset { androidx.compose.ui.unit.IntOffset(0, drag.coerceAtLeast(-60f).toInt()) }
        .pointerInput(Unit) {
            detectVerticalDragGestures(
                onDragEnd = {
                    val stop = currentStop
                    if (drag < -120f) onStop((stop + if (drag < -500f) 2 else 1).coerceAtMost(2))
                    else if (drag > 120f) onStop((stop - if (drag > 500f) 2 else 1).coerceAtLeast(0))
                    drag = 0f
                },
                onDragCancel = { drag = 0f },
            ) { change, dy -> change.consume(); drag += dy }
        }
        .animateContentSize()) {
    NightPanel(fill = stop == 2, low = stop == 0) {
        Box(Modifier.fillMaxWidth().padding(bottom = 6.dp).clickable(
            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null,
            onClickLabel = sp.texts.showMoreOrLess) { Usage.tap("drawer_handle"); onStop((stop + 1) % 3) }.testTag("drawer_handle"),
            contentAlignment = Alignment.Center) {
            Box(Modifier.size(44.dp, 5.dp).background(Color.White.copy(alpha = 0.4f), RoundedCornerShape(3.dp)))
        }
        // One status line: pulsing dot, "Recording · Skiing" / "· On Chairlift 56" / "· Paused"; altitude on the right.
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (s.isPaused) Box(Modifier.size(10.dp).background(Color.White.copy(alpha = 0.5f), CircleShape)) else PulsingDot()
            Spacer(Modifier.width(8.dp))
            // On a lift: its icon ahead of "On Chairlift 56", white on the night panel.
            app.pistio.core.activity.LiveStatus.liftKind(s.state, s.pause, mapState?.first, s.lastPoint?.coordinate)?.let { k ->
                Icon(k.imageVector, k.spokenName, tint = Color.White, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
            }
            if (stop == 0) FitText(app.pistio.core.activity.LiveStatus.peek(s.state, s.pause, mapState?.first, s.lastPoint?.coordinate, sp),
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f).testTag("live_status"))
            else Text(app.pistio.core.activity.LiveStatus.line(s.state, s.pause, mapState?.first, s.lastPoint?.coordinate, sp),
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = Color.White,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            app.pistio.core.activity.LiveStatus.altitude(s.altitude ?: s.lastPoint?.altitude, sp)?.let {
                Text(it, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.ExtraBold, color = Brand.Teal)
            }
        }
        if (stop == 0) PeekNumbers(s.startedAt?.let { Format.clock(now - it) } ?: "0:00", s.startedAt?.let { sp.texts.since + Format.time(it) }.orEmpty(), st, sp)
        else Row(verticalAlignment = Alignment.Bottom) {
            Text(s.startedAt?.let { Format.clock(now - it) } ?: "0:00",
                style = if (stop == 1) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineLarge, color = Color.White)
            Spacer(Modifier.width(10.dp))
            s.startedAt?.let { Text(sp.texts.since + Format.time(it), style = MaterialTheme.typography.labelSmall, color = label,
                letterSpacing = 0.8.sp, modifier = Modifier.padding(bottom = 6.dp)) }
        }
        if (stop > 0) Spacer(Modifier.height(10.dp))
        // Undo stands in for the hint, the last run and the queue: the closed drawer has no room for one line more.
        val undo = remember(now.toLong(), s.startedAt) { vm.container.presence.undo(s.startedAt) }
        val canUndo = undo != app.pistio.core.presence.AutoStart.Undo.HIDDEN
        val undoLine = @Composable {
            StartedByItself(sp) {
                if (undo == app.pistio.core.presence.AutoStart.Undo.ASK) confirmUndo = true
                else vm.container.presence.undoAutoStart("app")
            }
        }
        if (canUndo && st.runs == 0) undoLine()
        // At a peek the numbers stand beside the clock, and what's still to come waits until it's pulled up.
        else if (stop == 0) Unit
        else if (st.runs == 0) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                Icon(Icons.Filled.DownhillSkiing, null, tint = Brand.Teal)
                Spacer(Modifier.width(10.dp))
                Text(sp.texts.yourStatsShowUpAfter,
                    style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.85f))
            }
        } else Row {
            LiveStat("${st.runs}", "", sp.texts.runs, Modifier.weight(1f))
            LiveStat(Format.speedNumber(st.topSpeed), "km/h", sp.texts.topSpeed, Modifier.weight(1f), Brand.Teal)
            LiveStat(Format.distanceNumber(st.downhillDistance), Format.distanceUnit(st.downhillDistance), sp.texts.skiedTitle, Modifier.weight(1f))
        }
        // The run just finished.
        if (canUndo) { if (st.runs > 0) undoLine() }
        else if (stop == 1) app.pistio.core.activity.DayTimeline.lastRun(s.runs, s.state == app.pistio.core.activity.ActivityKind.SKIING, sp)?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.testTag("last_run"))
        }
        if (stop >= 1) {
            Spacer(Modifier.height(10.dp))
            if (st.runs > 0) Row {
                LiveStat(Format.speedNumber(st.averageSpeed), "km/h", sp.texts.typicalSpeed, Modifier.weight(1f))
                LiveStat(Format.distanceNumber(st.verticalDescent), Format.distanceUnit(st.verticalDescent), sp.texts.vertical, Modifier.weight(1f))
                LiveStat("${st.liftRides}", "", sp.texts.lifts, Modifier.weight(1f))
            }
            val queue by vm.container.lastQueue.collectAsStateWithLifecycle()
            // Past tense, and gone 10 min after that ride: not "you're queueing" while you sit in a hut.
            val now by androidx.compose.runtime.produceState(System.currentTimeMillis() / 1000.0) {
                while (true) { kotlinx.coroutines.delay(30_000); value = System.currentTimeMillis() / 1000.0 }
            }
            queue?.takeIf { !canUndo }?.let { q -> q.drawerLine(now, sp, mapState?.first?.ways?.get(q.liftId))?.let { line -> q to line } }?.let { (q, line) ->
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).background(q.level.color, CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text(line,
                        style = MaterialTheme.typography.labelLarge, color = Color.White,
                        modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Text(sp.texts.shared, style = MaterialTheme.typography.labelSmall, color = Brand.Teal)
                }
            }
        }
        if (stop == 2) {
            // Runs and lift rides as they happened, newest on top; the list takes the rest of the screen and scrolls.
            Spacer(Modifier.height(12.dp))
            Text(sp.texts.todayCaps, style = MaterialTheme.typography.labelMedium, color = Brand.Teal, letterSpacing = 1.2.sp)
            if (s.timeline.isEmpty()) {
                Text(sp.texts.yourRunsAndLiftsShow,
                    style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.75f))
                Spacer(Modifier.weight(1f))
            } else androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f)) {
                items(s.timeline.asReversed(), key = { it.id }) { item ->
                    item.run?.let { LiveRunRow(it) }
                    item.lift?.let { LiveLiftRow(it, sp) }
                    HorizontalDivider(color = Color.White.copy(alpha = 0.15f))
                }
            }
        }
        if (stop >= 1) {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // Pause saves battery (low-power location, nothing recorded); an automatic pause resumes on its own.
                if (!s.demo) OutlinedButton(onClick = { app.pistio.android.Usage.tap(if (s.isPaused) "resume" else "pause"); if (s.isPaused) vm.tracker.resume() else vm.tracker.pause() }, Modifier.weight(1f).heightIn(min = 52.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Brand.Teal),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Brand.Teal)) {
                    Icon(if (s.isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (s.isPaused) sp.texts.resume else sp.texts.pause)
                }
                // Once a day, and never by accident: plain words beside Pause, not a second loud button.
                TextButton(onClick = { Usage.tap("finish"); confirm = true }, Modifier.weight(1f).heightIn(min = 52.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = Color.White.copy(alpha = 0.85f))) {
                    FitText(sp.texts.finishSkiDay, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        }
    }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(sp.texts.finishYourSkiDay) },
        text = { Text(sp.texts.itsSavedToYourLogbook) },
        confirmButton = { TextButton(onClick = { app.pistio.android.Usage.tap("finish", mapOf("points" to vm.tracker.state.value.pointCount)); confirm = false; vm.container.finishByHand() }) { Text(sp.texts.finish) } },
        dismissButton = { TextButton(onClick = { Usage.tap("finish_keep_recording"); confirm = false }) { Text(sp.texts.keepRecording) } },
    )
    if (confirmUndo) AlertDialog(
        onDismissRequest = { confirmUndo = false },
        title = { Text(sp.texts.dropThisRecording) },
        text = { Text(sp.texts.whatsRecordedSoFarIsnt) },
        confirmButton = { TextButton(onClick = { Usage.tap("undo_day_confirm"); confirmUndo = false; vm.container.presence.undoAutoStart("app") }) { Text(sp.texts.dropIt) } },
        dismissButton = { TextButton(onClick = { Usage.tap("undo_day_keep_recording"); confirmUndo = false }) { Text(sp.texts.keepRecording) } },
    )
}

/** "Started by itself   Undo": on one line, or Undo underneath when the text is too large for that. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun StartedByItself(sp: Speech, onUndo: () -> Unit) {
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
            Text(sp.texts.startedByItself, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                color = Color.White.copy(alpha = 0.85f), modifier = Modifier.testTag("started_by_itself"))
        }
        TextButton(onClick = { Usage.tap("undo_day"); onUndo() }, Modifier.heightIn(min = 48.dp).testTag("undo_auto_start"),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp)) {
            Text(sp.texts.undo, color = Brand.Teal, fontWeight = FontWeight.ExtraBold)
        }
    }
}

/** "3  1.2 km · 340 m down · 4 min   62 km/h" */
@Composable
private fun LiveRunRow(run: app.pistio.core.activity.RunSummary) {
    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
            Text("${run.number}", color = TrackColor, fontWeight = FontWeight.Black, fontSize = 18.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            // Counted by the pressure sensor alone: no distance or speed to show.
            Text((if (run.distance > 0) "${Format.distance(run.distance)} · " else "") + "${Format.distance(run.vertical)} ↓", color = Color.White,
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text("${Format.time(run.start)} · ${Format.duration(run.duration)}", color = Color.White.copy(alpha = 0.65f),
                style = MaterialTheme.typography.bodySmall)
        }
        Text(if (run.topSpeed > 0) Format.speed(run.topSpeed) else "–", color = Brand.Teal, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
    }
}

/**
 * A lift ride in the "Today" list, quieter than a run: its icon in a thin ring, muted text, the climb on the right.
 * "Gondola 37 Spinale  10:42 · 6 min · queue 3 min   ↑ 600 m"
 */
@Composable
private fun LiveLiftRow(ride: app.pistio.core.activity.LiftRide, sp: Speech) {
    val details = listOfNotNull(Format.time(ride.start), Format.duration(ride.duration), app.pistio.core.activity.DayTimeline.waitLabel(ride, sp))
        .joinToString(" · ")
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).background(Color.White.copy(alpha = 0.08f), CircleShape).drawBehind {
            val w = 1.5.dp.toPx()
            drawCircle(Color.White.copy(alpha = 0.45f), radius = size.minDimension / 2 - w / 2,
                style = androidx.compose.ui.graphics.drawscope.Stroke(w))
        }, contentAlignment = Alignment.Center) {
            Icon(ride.kind.imageVector, ride.kind.spokenName, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(app.pistio.core.activity.DayTimeline.title(ride, sp), color = Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(details, color = Color.White.copy(alpha = 0.55f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text("↑ ${Format.distance(ride.vertical)}", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.ExtraBold)
    }
}
