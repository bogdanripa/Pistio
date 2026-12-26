package app.pistio.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pistio.android.AppViewModel
import app.pistio.android.Usage
import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortMap
import app.pistio.core.routing.Itinerary
import app.pistio.core.routing.PreviewProblem
import app.pistio.core.routing.PreviewSpot
import app.pistio.core.routing.PreviewState
import app.pistio.core.routing.PreviewStep
import app.pistio.core.routing.RouteAdvice
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

/** Warnings on the night panel. */
private val Amber = Color(0xFFFFC46B)

/** What a preview draws on the map: where it goes, where it would start, the way between them. */
internal fun previewItems(p: PreviewState, map: ResortMap?, sp: Speech): List<MapItem> = buildList {
    // The slope or lift the question is about.
    if (p.step == PreviewStep.ASK) p.wayId?.let { map?.ways?.get(it) }?.let { add(MapItem.Line(it.geometry, Brand.Teal.copy(alpha = 0.55f), 26f)) }
    if (p.step == PreviewStep.SHOW) p.route?.let { addAll(routeItems(it, map?.ways.orEmpty(), null)) }
    add(MapItem.End(p.destination, start = false, p.destinationName(sp)))
    if (p.step == PreviewStep.PICK && p.spot == PreviewSpot.READY) p.proposal?.let { add(MapItem.Snap(it.at)) }
    if (p.step == PreviewStep.SHOW) p.start?.let { add(MapItem.End(it.at, start = true, "")) }
}

/**
 * Previewing a route from afar (issue 227), over the map: the question, the start under a pin that stays still while the
 * map moves, the route. One panel at the bottom; nothing here starts guidance.
 */
@Composable
internal fun PreviewLayer(vm: AppViewModel, sp: Speech, p: PreviewState, map: ResortMap?, control: MapControl) = BoxWithConstraints(Modifier.fillMaxSize()) {
    // Over the map the words stop growing, sooner on a short phone: bigger, they would cover all of it. The steps follow every size.
    val own = LocalDensity.current
    val capped = Density(own.density, own.fontScale.coerceAtMost(if (maxHeight < 640.dp) 1.3f else 1.6f))
    CompositionLocalProvider(LocalDensity provides capped) { PreviewOver(vm, sp, p, map, control, own) }
}

/** [sheets]: the skier's own text size, for the steps. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PreviewOver(vm: AppViewModel, sp: Speech, p: PreviewState, map: ResortMap?, control: MapControl, sheets: Density) {
    TrackScreen("route_preview")
    val preview = vm.preview
    // The view the question was asked over: Cancel goes back to it.
    val before = remember { if (p.step == PreviewStep.ASK) control.save() else null }
    var hintEnds by remember { mutableFloatStateOf(0f) }
    var panelStarts by remember { mutableFloatStateOf(0f) }
    var pinY by remember { mutableStateOf<Float?>(null) }
    var steps by remember { mutableStateOf(false) }
    var arrows by rememberSaveable { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current

    fun cancel() {
        control.restore(before)
        preview.cancel()
        // Back to the card they came from.
        p.wayId?.let { id -> vm.selectedWay.value = map?.ways?.get(id) }
        p.poiId?.let { id -> vm.selectedPoi.value = map?.pointsOfInterest?.firstOrNull { it.id == id } }
    }
    BackHandler { Usage.previewTap("system_back"); if (p.step == PreviewStep.ASK) cancel() else preview.back() }

    BoxWithConstraints(Modifier.fillMaxSize().testTag("route_preview")) {
        val density = LocalDensity.current
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        // The panel's words scroll before it covers the hint, the map's buttons or the last strip of map.
        val mapRoom = if (p.step == PreviewStep.PICK) with(density) { hintEnds.toDp() } + (if (arrows) 172.dp else 132.dp) else 72.dp
        val short = maxHeight < 640.dp
        val panelRoom = (maxHeight - mapRoom).coerceAtLeast(220.dp)

        // The camera, once the panel of this step has its place.
        LaunchedEffect(p.step, height) {
            if (p.step != PreviewStep.PICK) pinY = null
            if (p.step == PreviewStep.SHOW) return@LaunchedEffect
            steps = false
            delay(80)
            if (p.step == PreviewStep.ASK) {
                // The destination under the panel, or off the screen: into view.
                val at = control.pixel(p.destination)
                val edge = with(density) { 60.dp.toPx() }
                if (at == null || at.x < 0 || at.x > width || at.y < edge || at.y > panelStarts) control.put(p.destination, panelStarts * 0.6f, 13.0)
            } else {
                val y = (hintEnds + panelStarts) / 2 + with(density) { PIN_HEIGHT.toPx() } / 2
                pinY = y
                control.put(p.pickAt, y, 14.5)
            }
        }
        LaunchedEffect(p.step, pinY) {
            val y = pinY
            if (p.step != PreviewStep.PICK || y == null) return@LaunchedEffect
            control.moves.collectLatest {
                preview.moving()
                delay(300)
                control.at(width / 2, y)?.let(preview::settled)
            }
        }
        LaunchedEffect(p.step, p.start, p.route?.geometry, height, steps) {
            if (p.step != PreviewStep.SHOW || steps) return@LaunchedEffect
            delay(120)
            control.frame(p.frame, with(density) { 32.dp.toPx() }, panelStarts)
        }

        if (p.step == PreviewStep.PICK) {
            Text(p.hint(sp), style = MaterialTheme.typography.titleSmall, color = Color.White, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.TopCenter).onGloballyPositioned { hintEnds = it.positionInRoot().y + it.size.height }
                    .statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth()
                    .background(Brand.Navy.copy(alpha = 0.94f), RoundedCornerShape(20.dp)).padding(horizontal = 18.dp, vertical = 14.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }.testTag("preview_hint"))
            pinY?.let { y -> StartPin(width, y, up = p.spot == PreviewSpot.MOVING) }
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            if (p.step == PreviewStep.PICK) MapButtons(sp, arrows, { arrows = !arrows }, onZoom = { by -> pinY?.let { control.zoom(by, width / 2, it) } }, onPan = control::pan)
            Box(Modifier.heightIn(max = panelRoom).onGloballyPositioned { panelStarts = it.positionInRoot().y }) {
                NightPanel {
                    when (p.step) {
                        PreviewStep.ASK -> Ask(sp, p, onIgnore = preview::ignoreClosed, onChoose = preview::choose, onClose = ::cancel)
                        PreviewStep.PICK -> Pick(sp, p, startOnly = arrows && short && density.fontScale >= 1.15f, onClose = ::cancel) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            preview.confirm()
                        }
                        PreviewStep.SHOW -> Show(vm, sp, p) { steps = true }
                    }
                }
            }
        }

        val route = p.route
        if (steps && route != null) {
            var focused by remember(route) { mutableStateOf<Int?>(null) }
            // Half the screen has no room for a step under the heading at the largest sizes. The phone's own size: the sheet
            // follows it, while the Ski screen under it stops growing sooner.
            val textSize = LocalConfiguration.current.fontScale
            var tall by remember { mutableStateOf(textSize > 1.3f) }
            // Reading on keeps the map above the steps: only the handle, pulled up, makes the sheet taller. (Half open, Material's
            // own sheet grows with the first scroll, so it's always fully open here and the list has the height.)
            val room by animateDpAsState(LocalConfiguration.current.screenHeightDp.dp * (if (tall) 0.9f else 0.5f) - 48.dp, label = "steps")
            CompositionLocalProvider(LocalDensity provides sheets) { ModalBottomSheet(onDismissRequest = { steps = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), dragHandle = { StepsHandle(sp, { steps = false }) { tall = true } }) {
                Column(Modifier.testTag("preview_steps").heightIn(max = room).verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding()) {
                    // They've just read this: the room is for the steps, which follow every size.
                    CompositionLocalProvider(LocalDensity provides Density(sheets.density, sheets.fontScale.coerceAtMost(1.3f))) { Column {
                    Text(sp.texts.previewLabel.uppercase(), style = MaterialTheme.typography.labelMedium, color = Brand.Blue, letterSpacing = 1.5.sp)
                    Text(p.destinationName(sp).replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.titleLarge)
                    Text(p.fromLine(sp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    p.closedWarning(sp)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Color(0xFFB45309), modifier = Modifier.padding(top = 6.dp)) }
                    } }
                    Spacer(Modifier.padding(6.dp))
                    RouteSteps(route, map?.ways.orEmpty(), focused, sp, closedNow = p::isClosed) { leg ->
                        focused = leg
                        // That part of the way above the sheet; tapped again, the whole way.
                        val part = leg?.let { Itinerary.legs(route, map?.ways.orEmpty(), sp).getOrNull(it) }
                            ?.let { route.geometry.subList(it.startIndex, minOf(it.endIndex + 1, route.geometry.size)) }
                        control.frame(part ?: p.frame, with(density) { 32.dp.toPx() }, height * 0.45f)
                    }
                }
            } }
        }
    }
}

/** The sheet's own handle with an X beside it, which also tells when it's pulled up. Pulled down, it closes the sheet as always. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StepsHandle(sp: Speech, onClose: () -> Unit, onUp: () -> Unit) {
    Box(Modifier.fillMaxWidth().testTag("preview_steps_handle").pointerInput(Unit) {
        awaitEachGesture {
            val start = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position.y
            while (true) {
                val now = awaitPointerEvent(PointerEventPass.Initial).changes.first()
                if (start - now.position.y > 16.dp.toPx()) { onUp(); break }
                if (!now.pressed) break
            }
        }
    }, contentAlignment = Alignment.Center) {
        BottomSheetDefaults.DragHandle()
        IconButton({ Usage.previewTap("preview_steps_close"); onClose() }, Modifier.align(Alignment.CenterEnd).padding(end = 8.dp).testTag("preview_steps_close")) { Icon(Icons.Filled.Close, sp.texts.close) }
    }
}

private val PIN_HEIGHT = 54.dp

/** The start pin: its tip stays on one point of the screen, and lifts off a little while the map moves under it. */
@Composable
private fun StartPin(width: Float, tip: Float, up: Boolean) {
    val density = LocalDensity.current
    val picture = remember(density.density) { routePin(density.density, start = true).asImageBitmap() }
    val lift by androidx.compose.animation.core.animateFloatAsState(if (up) with(density) { 10.dp.toPx() } else 0f, label = "pin")
    Box(Modifier.offset { IntOffset((width / 2).roundToInt() - 4.dp.roundToPx(), tip.roundToInt() - 4.dp.roundToPx()) }.size(8.dp)
        .background(Brand.Navy.copy(alpha = 0.55f), CircleShape))
    Image(picture, null, Modifier.offset { IntOffset(((width - picture.width) / 2).roundToInt(), (tip - picture.height - lift).roundToInt()) }.testTag("preview_pin"))
}

/** Zoom, and the map moved by buttons for those who can't drag it: the arrows open around their button. */
@Composable
private fun MapButtons(sp: Speech, arrows: Boolean, onArrows: () -> Unit, onZoom: (Double) -> Unit, onPan: (Float, Float) -> Unit) {
    val step = with(LocalDensity.current) { 48.dp.toPx() }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (arrows) MapButton(Icons.Filled.KeyboardArrowUp, sp.texts.previewMoveUp, "preview_up") { onPan(0f, -step) }
            Row {
                if (arrows) MapButton(Icons.Filled.KeyboardArrowLeft, sp.texts.previewMoveLeft, "preview_left") { onPan(-step, 0f) }
                MapButton(Icons.Filled.OpenWith, sp.texts.previewMoveArrows, "preview_arrows", on = arrows, onClick = onArrows)
                if (arrows) MapButton(Icons.Filled.KeyboardArrowRight, sp.texts.previewMoveRight, "preview_right") { onPan(step, 0f) }
            }
            if (arrows) MapButton(Icons.Filled.KeyboardArrowDown, sp.texts.previewMoveDown, "preview_down") { onPan(0f, step) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MapButton(Icons.Filled.Add, sp.texts.previewZoomIn, "preview_zoom_in") { onZoom(1.0) }
            MapButton(Icons.Filled.Remove, sp.texts.previewZoomOut, "preview_zoom_out") { onZoom(-1.0) }
        }
    }
}

@Composable
private fun MapButton(icon: ImageVector, says: String, tag: String, on: Boolean = false, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).background(if (on) Brand.Teal else Brand.Navy.copy(alpha = 0.88f)).clickable { Usage.previewTap(tag); onClick() }.testTag(tag)
        .semantics { contentDescription = says; role = Role.Button }, contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = if (on) Brand.Navy else Color.White, modifier = Modifier.size(24.dp))
    }
}

/** The words of a step: they scroll when the text is big, and the buttons under them stay. */
@Composable
private fun ColumnScope.Words(content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    Column(Modifier.weight(1f, fill = false).fillMaxWidth().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        // More below: the last line fades out instead of being cut.
        val fade = 28.dp.toPx()
        if (scroll.canScrollForward) drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), size.height - fade, size.height), blendMode = BlendMode.DstIn)
    }.verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
}

@Composable
private fun ColumnScope.Ask(sp: Speech, p: PreviewState, onIgnore: (Boolean) -> Unit, onChoose: () -> Unit, onClose: () -> Unit) {
    Row(Modifier.weight(1f, fill = false).fillMaxWidth()) {
        Column(Modifier.weight(1f)) { Words {
            FitText(p.title(sp), style = MaterialTheme.typography.titleLarge, color = Color.White, maxLines = 4, modifier = Modifier.semantics { heading() }.testTag("preview_ask"))
            Text(p.intro(sp), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.8f))
        } }
        CloseCorner(sp, onClose)
    }
    IgnoreClosed(sp, p.ignoreClosed, onIgnore)
    Spacer(Modifier.size(8.dp))
    Primary(sp.texts.previewChooseStart, "preview_choose", onClick = onChoose)
}

@Composable
private fun ColumnScope.Pick(sp: Speech, p: PreviewState, startOnly: Boolean, onClose: () -> Unit, onConfirm: () -> Unit) {
    Row(Modifier.weight(1f, fill = false).fillMaxWidth()) {
        Column(Modifier.weight(1f)) { Words {
            End(sp.texts.previewStart, p.startLine(sp), Brand.Teal, "preview_start")
            // With the arrows open on a short phone there's only room for the start; the flag is on the map.
            if (!startOnly) End(sp.texts.previewDestination, p.destinationName(sp).replaceFirstChar { it.uppercase() }, Color.White, "preview_destination")
        } }
        CloseCorner(sp, onClose)
    }
    Spacer(Modifier.size(12.dp))
    Primary(sp.texts.previewGetDirections, "preview_directions", enabled = p.spot == PreviewSpot.READY, onClick = onConfirm)
}

/** The X in the panel's top corner. */
@Composable
private fun CloseCorner(sp: Speech, onClick: () -> Unit) = IconButton({ Usage.previewTap("preview_close"); onClick() }, Modifier.offset(x = 10.dp, y = (-10).dp).testTag("preview_close")) {
    Box(Modifier.size(36.dp).background(Color.White.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Close, sp.texts.close, Modifier.size(20.dp), tint = Color.White)
    }
}

/** "START / Near Chalet Kaya". */
@Composable
private fun End(label: String, name: String, color: Color, tag: String) {
    Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.testTag(tag)) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = color.copy(alpha = 0.85f), letterSpacing = 1.2.sp)
        FitText(name, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 3)
    }
}

@Composable
private fun ColumnScope.Show(vm: AppViewModel, sp: Speech, p: PreviewState, onSteps: () -> Unit) {
    val preview = vm.preview
    val route = p.route
    // Under the time; beside the X while there is none.
    val destination: @Composable () -> Unit = { FitText(p.destinationName(sp).replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 3) }
    // The way out stays in its corner while the words under it scroll.
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(sp.texts.previewLabel.uppercase(), style = MaterialTheme.typography.labelMedium, color = Brand.Teal, letterSpacing = 1.5.sp, modifier = Modifier.testTag("preview_label"))
            if (route != null) Text(RouteAdvice.about(route.duration), fontFamily = PistioType.Display, fontSize = 30.sp, lineHeight = 38.sp, color = Color.White, modifier = Modifier.testTag("preview_time"))
            else destination()
        }
        CloseCorner(sp, preview::done)
    }
    Words {
        if (route != null) {
            Text(RouteAdvice.detailLine(route, sp), style = MaterialTheme.typography.titleSmall, color = Color.White)
            p.closedWarning(sp)?.let { Warning(it, "preview_closed_warning") }
        }
        if (route != null) destination()
        Text(p.fromLine(sp), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.8f))
        if (route != null) {
            RouteAdvice.avoidedLine(route, sp)?.let { Warning(it, "preview_avoided") }
            RouteAdvice.closedLine(route, sp)?.let { Warning(it, "preview_hours") }
        } else if (p.working) Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), color = Brand.Teal, strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text(sp.texts.previewWorking, style = MaterialTheme.typography.bodyMedium, color = Color.White)
        }
        p.problemLine(sp)?.let { Text(it, style = MaterialTheme.typography.titleSmall, color = Amber, modifier = Modifier.padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("preview_problem")) }
        p.liveNote(sp)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.7f), modifier = Modifier.testTag("preview_live_note")) }
        if (p.arrived) Text(sp.texts.previewYoureHere, style = MaterialTheme.typography.titleSmall, color = Brand.Teal)
    }
    // Never scrolled away: it's what they compare with. No way there with closures counted: the big button turns it back on.
    if (p.problem != PreviewProblem.CLOSED_NOW) IgnoreClosed(sp, p.ignoreClosed, preview::ignoreClosed)
    Spacer(Modifier.size(8.dp))
    // The next thing they'd want: the real way, now that they're here; the way out of a problem; the steps.
    // Another start is offered only where this one leads nowhere.
    val fixesItself = p.problem == PreviewProblem.SAME_PLACE || p.problem == PreviewProblem.NO_WAY
    // Side by side on a short phone, where one under the other leaves only a strip of map.
    if (p.problem == null && !p.arrived && p.routes.size > 1 && LocalConfiguration.current.screenHeightDp < 700 && LocalDensity.current.fontScale < 1.15f) {
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Primary(sp.texts.previewShowSteps, "preview_show_steps", Modifier.weight(1f).fillMaxHeight(), route != null, onSteps)
            Second(sp.texts.previewOtherWay, "preview_other_way", Modifier.weight(1f).fillMaxHeight()) { preview.choose((p.chosen + 1) % p.routes.size) }
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (p.arrived) Primary(sp.texts.previewNavigateNow, "preview_navigate", onClick = vm::navigateFromPreview)
        when {
            p.problem == PreviewProblem.CLOSED_NOW -> Primary(sp.texts.previewUseClosed, "preview_use_closed", onClick = preview::useClosed)
            fixesItself -> Primary(sp.texts.previewChangeStart, "preview_change", onClick = preview::changeStart)
            p.problem != null -> Primary(sp.texts.tryAgain, "preview_retry", onClick = preview::retry)
            p.arrived -> Second(sp.texts.previewShowSteps, "preview_show_steps", Modifier.fillMaxWidth(), route != null, onSteps)
            else -> Primary(sp.texts.previewShowSteps, "preview_show_steps", enabled = route != null, onClick = onSteps)
        }
        if (p.routes.size > 1) Second(sp.texts.previewOtherWay, "preview_other_way", Modifier.fillMaxWidth()) { preview.choose((p.chosen + 1) % p.routes.size) }
    }
}

@Composable
private fun Warning(text: String, tag: String) = Text("⚠ $text", style = MaterialTheme.typography.bodyMedium, color = Amber, modifier = Modifier.testTag(tag))

/** The whole row is the switch. */
@Composable
private fun IgnoreClosed(sp: Speech, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(on, role = Role.Switch, onValueChange = { Usage.previewTap("preview_ignore_closed"); onChange(it) }).testTag("preview_ignore_closed"),
        verticalAlignment = Alignment.CenterVertically) {
        Text(sp.texts.previewIgnoreClosed, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = Color.White, modifier = Modifier.weight(1f).padding(end = 12.dp))
        // usage: the row is the switch
        Switch(on, null, colors = SwitchDefaults.colors(checkedTrackColor = Brand.Teal, checkedThumbColor = Brand.Navy,
            uncheckedTrackColor = Color.White.copy(alpha = 0.12f), uncheckedThumbColor = Color.White, uncheckedBorderColor = Color.White.copy(alpha = 0.6f)))
    }
}

@Composable
private fun Primary(label: String, tag: String, modifier: Modifier = Modifier.fillMaxWidth(), enabled: Boolean = true, onClick: () -> Unit) =
    Button({ Usage.previewTap(tag); onClick() }, modifier.heightIn(min = 56.dp).testTag(tag), enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy,
            disabledContainerColor = Color.White.copy(alpha = 0.16f), disabledContentColor = Color.White.copy(alpha = 0.6f))) {
        Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
    }

@Composable
private fun Second(label: String, tag: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    OutlinedButton({ Usage.previewTap(tag); onClick() }, modifier.heightIn(min = 48.dp).testTag(tag), enabled = enabled, border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.6f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)) { Text(label, fontWeight = FontWeight.Bold) }
