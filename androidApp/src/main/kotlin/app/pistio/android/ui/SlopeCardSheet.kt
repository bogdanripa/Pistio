package app.pistio.android.ui

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SouthEast
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.Usage
import app.pistio.core.Time
import app.pistio.core.community.ClosedAnswer
import app.pistio.core.community.ClosedForGood
import app.pistio.core.community.ContributionKind
import app.pistio.core.community.LiveReportStyle
import app.pistio.core.community.LiveReports
import app.pistio.core.community.MapFixes
import app.pistio.core.community.SlopeCard
import app.pistio.core.community.QueueTimes
import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay
import app.pistio.core.map.PointOfInterest
import app.pistio.core.map.Provenance
import app.pistio.core.map.WayDetails
import app.pistio.core.routing.WayEnd

/** The live-line box: dark navy glass, so the header stripe never sits behind white text. */
private val LiveGlass = Color(0xD11A2338)

/**
 * A tapped slope or lift: the slope card (approved mockup, Dec 22). Dark header in the slope's colour with its
 * name and a live line, TAKE ME TO (from afar it previews the way), "How is it right now?" one-tap tiles (only on location),
 * "Closed for good?" (from anywhere), what's at the bottom, huts, and a quiet footer (nickname, fix the map, report a problem, source).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun WaySheet(vm: AppViewModel, sp: Speech, way: MapWay, map: app.pistio.core.map.ResortMap,
                      onPick: (MapWay) -> Unit, onPoi: (PointOfInterest) -> Unit, onDone: () -> Unit) {
    TrackScreen("way_sheet")
    val d = remember(way.id, map) { WayDetails.of(way, map, sp) }
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val aliases by vm.social.aliases.collectAsStateWithLifecycle()
    val all by vm.contributions.all.collectAsStateWithLifecycle()
    var naming by remember { mutableStateOf(false) }
    var correcting by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var thanks by remember(way.id) { mutableStateOf<String?>(null) }
    // From the names as they are now: [sp] was made before the last change to them.
    val names = remember(aliases, way.id) { vm.container.speech().aliases?.forWay(way.id).orEmpty() }
    val canReport = remember(rec.lastPoint, map.id) { vm.canReport() }
    val accent = if (way.isLift) Brand.Blue else way.color
    val now = Time.now()
    val large = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.3f

    // Another slope picked from this card opens at its top, not where the last one was scrolled to.
    val scroll = androidx.compose.runtime.key(way.id) { rememberScrollState() }
    Column(Modifier.verticalScroll(scroll).navigationBarsPadding()) {
        // Header: night navy, the slope's colour stripe and a thin white one, badge, name, live line.
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)).background(Brand.Night)
            .drawBehind {
                // Snowboard-graphic stripes, drawn (not laid out) so they never change the header's height.
                fun stripe(color: Color, right: Float, top: Float, width: Float) {
                    val w = width.dp.toPx(); val h = 320.dp.toPx()
                    val x = size.width - right.dp.toPx() - w; val y = top.dp.toPx()
                    rotate(28f, pivot = Offset(x + w / 2, y + h / 2)) { drawRect(color, Offset(x, y), Size(w, h)) }
                }
                // Not at the largest font sizes: the name then runs into the stripes' corner.
                if (!large) {
                    // A long name takes more lines, down where the stripes lean in: then they stand further right.
                    val aside = if (d.title.length > 20) 50f else 0f
                    stripe(accent.copy(alpha = 0.9f), -110f - aside, -40f, 160f)
                    stripe(Color.White.copy(alpha = 0.9f), 56f - aside, -60f, 14f)
                }
            }) {
            Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                val badge: @Composable () -> Unit = {
                    Box(Modifier.size(72.dp).background(accent, RoundedCornerShape(18.dp)).border(3.dp, Color.White, RoundedCornerShape(18.dp)),
                        contentAlignment = Alignment.Center) {
                        val ref = way.ref
                        if (ref != null && !way.isLift) Text(ref, fontFamily = PistioType.Display, color = Color.White,
                            fontSize = if (ref.length > 2) 26.sp else 40.sp, maxLines = 1, softWrap = false)
                        else Icon(way.icon, null, tint = Color.White, modifier = Modifier.size(38.dp))
                    }
                }
                val facts: @Composable () -> Unit = {
                    Text(SlopeCard.kicker(d.facts), color = Brand.Teal, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold,
                        fontSize = 12.sp, letterSpacing = 1.6.sp)
                }
                val called: @Composable () -> Unit = {
                    if (names.isNotEmpty()) Text(sp.texts.youCallIt + names.joinToString(", ") { "“${it.phrase}”" },
                        color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                }
                // Large text: the name gets the card's whole width, under the badge (and clear of Close), and comes first.
                if (large) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    badge()
                    WholeWords(d.title.uppercase(), CardTitle, Modifier.semantics { heading() })
                    facts()
                    called()
                } else Row(verticalAlignment = Alignment.Top) {
                    badge()
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f).padding(end = 60.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { // clear of the white stripe
                        facts()
                        WholeWords(d.title.uppercase(), CardTitle, Modifier.semantics { heading() })
                        called()
                    }
                }
                val live = SlopeCard.hasLive(way, all, now)
                Row(Modifier.fillMaxWidth().background(LiveGlass, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("slope_live_line"), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(if (live) Brand.Teal else Color.White.copy(alpha = 0.4f), CircleShape))
                    Spacer(Modifier.width(10.dp))
                    Text(SlopeCard.liveLine(way, all, now, canReport, sp), color = Color.White, fontFamily = PistioType.Body,
                        fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
            }
            IconButton(onClick = { Usage.tap("way_close"); onDone() }, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)
                .semantics { contentDescription = SlopeCard.close(sp) }.testTag("way_close")) {
                Box(Modifier.size(32.dp).background(Brand.Night.copy(alpha = 0.6f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Close, null, tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }

        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            val boards by vm.container.boards.byArea.collectAsStateWithLifecycle()
            val board = boards[map.id]?.board
            if (way.isLift) LiftWaits(vm, map, way, board, sp, all, now)
            else board?.card(way, now, sp)?.let {
                BoardLine(it, Modifier.clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface).padding(14.dp))
            }

            // Top or bottom? Each with how long it takes from here; from afar there's no "from here", and it previews the way.
            val afar by vm.fromAfar.collectAsStateWithLifecycle()
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.testTag("take_me_to")) {
                CardHeading(SlopeCard.takeMeTo(sp))
                val ends by produceState(emptyList<app.pistio.core.routing.EndOption>(), way.id, afar) {
                    value = if (afar) emptyList() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { vm.navigator.endOptions(way) }
                }
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (end in listOf(WayEnd.TOP, WayEnd.BOTTOM)) {
                        val o = ends.firstOrNull { it.end == end }
                        val primary = if (way.isLift) end == WayEnd.BOTTOM else end == WayEnd.TOP
                        val label = o?.label ?: app.pistio.core.routing.WayEnds.label(way, end, sp)
                        val time = if (afar) null else o?.route?.let { app.pistio.core.routing.RouteAdvice.about(it.duration) }
                            ?: if (ends.isEmpty()) "…" else SlopeCard.fromTheLifts(sp)
                        val fg = if (primary) Color.White else Look.link
                        Column(Modifier.weight(1f).fillMaxHeight().heightIn(min = if (afar) 80.dp else 104.dp).clip(RoundedCornerShape(20.dp))
                            .background(if (primary) Brand.Blue else MaterialTheme.colorScheme.surface)
                            .border(2.dp, if (primary) Color.Transparent else Look.link, RoundedCornerShape(20.dp))
                            .clickable { Usage.tap("way_take_me", mapOf("end" to end.name)); vm.navigateTo(way, end); onDone() }
                            .padding(16.dp).testTag(if (end == WayEnd.TOP) "take_me_top" else "take_me_bottom"),
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(if (end == WayEnd.TOP) Icons.Filled.Landscape else Icons.Filled.SouthEast, null, tint = fg, modifier = Modifier.size(26.dp))
                            Text(label.uppercase(), color = fg, fontFamily = PistioType.Display, fontSize = 28.sp, lineHeight = 36.sp)
                            // Half a phone wide: "remontées" would break at the largest text.
                            if (time != null) WholeWords(time, TextStyle(color = fg.copy(alpha = 0.85f), fontFamily = PistioType.Body,
                                fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp))
                        }
                    }
                }
            }

            if (canReport) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { CardHeading(SlopeCard.howIsIt(sp)) }
                    Spacer(Modifier.width(8.dp))
                    Text(SlopeCard.oneTap(sp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val haptic = LocalHapticFeedback.current
                // At large text one per row, so a word like "Crowded" isn't split.
                val perRow = if (androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f) 1 else 2
                SlopeCard.reportOrder.chunked(perRow).forEach { pair ->
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { k ->
                            val on = LiveReports.mine(all, vm.userId, map.id, way.id, k, now) != null
                            ReportLine(k, sp, on = on, modifier = Modifier.weight(1f).fillMaxHeight()) {
                                Usage.tap("live_report", mapOf("kind" to k.name, "way" to way.id))
                                if (!on) {
                                    vm.submit(k, way, "")
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                            }
                        }
                    }
                }
                SentReport(vm, way, sp)
            }

            NearbyReports(vm, sp, sp.texts.skierReports, way.id)

            // Said under "Report a problem"; here only once someone has, so that others can agree and I can undo.
            val said = remember(all, map.id) { all.filter { it.resortId == map.id } }
            if (ClosedForGood.about(way, said) != null) {
                val online by app.pistio.android.data.Connectivity.online.collectAsStateWithLifecycle()
                val tick = LocalHapticFeedback.current
                fun say(what: ClosedAnswer) { vm.closedForGood(way, what); tick.performHapticFeedback(HapticFeedbackType.LongPress) }
                ClosedForGoodView(ClosedForGood.card(way, said, online, now, sp),
                    onClosed = { say(ClosedAnswer.CLOSED) }, onRuns = { say(ClosedAnswer.RUNS) }, onUndo = { say(ClosedAnswer.UNDO) })
            }

            // What the map has at the end of it. Another one there, or one too many: said here.
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CardHeading(d.leadsToLabel.uppercase())
                val rows = remember(d, map, said, sp) { MapFixes.rows(d, map, said, sp) }
                SpotRows(rows, sp, { MiniBadge(it) }, onPick = onPick, onAway = { r -> vm.notHere(r.ways.first(), way.geometry.last(), way) },
                    onUndo = { vm.undoFix(it) }, onMissing = { adding = true })
            }

            listOf(d.reachedFromLabel to d.reachedFrom).filter { it.second.isNotEmpty() }.forEach { (label, ways) ->
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CardHeading(label.uppercase())
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // Several unnamed blue slopes read as one chip ("Blue slope ×3").
                        ways.groupBy { sp.shortName(it) }.forEach { (name, same) ->
                            val w = same.first()
                            Row(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surface)
                                .clickable { Usage.tap("way_other", mapOf("way" to w.id)); onPick(w) }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                MiniBadge(w)
                                Spacer(Modifier.width(8.dp))
                                Text(if (same.size > 1) "$name ×${same.size}" else name, fontFamily = PistioType.Body, fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }

            if (d.huts.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CardHeading(sp.texts.hutsAndBarsOnThe.uppercase())
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface)) {
                    d.huts.take(5).forEachIndexed { i, p ->
                        if (i > 0) HorizontalDivider(Modifier.padding(start = 14.dp))
                        Row(Modifier.fillMaxWidth().clickable { Usage.tap("way_place", mapOf("poi" to p.id)); onPoi(p) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(sp.poiName(p, vm.map), style = MaterialTheme.typography.titleSmall)
                                Text(listOfNotNull(
                                    if (p.servesFood) sp.texts.foodLower else if (p.servesDrinks) sp.texts.drinks else null,
                                    when {
                                        p.toiletsAtSlopeLevel -> sp.texts.wcAtSlopeLevel
                                        p.hasToilets -> "WC"
                                        else -> null
                                    }).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            // Quiet footer: nickname, fix the map, report a problem, then the map's source.
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                HorizontalDivider()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FooterLink("way_nickname", SlopeCard.nickname(sp)) { naming = true }
                    FooterLink("way_fix_map", SlopeCard.fixMap(sp)) { correcting = true }
                    FooterLink("report_problem", SlopeCard.problem(sp)) { problem = true }
                }
                thanks?.let { Text(it, color = Look.link, style = MaterialTheme.typography.bodySmall) }
                // OpenStreetMap, where nearly all come from, is credited in More only (Bogdan, 28 Dec 2026).
                when (way.provenance) {
                    Provenance.OPEN_STREET_MAP -> null; Provenance.OFFICIAL -> sp.texts.resort
                    Provenance.COMMUNITY -> sp.texts.pistioCommunity; Provenance.INFERRED -> sp.texts.inferredNotVerified
                }?.let { Text(sp.texts.map + it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
    if (naming) NicknameDialog(vm, sp, way) { naming = false }
    if (problem) ModalBottomSheet(onDismissRequest = { problem = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { ReportProblemSheet(vm, way = way) { problem = false } }
    if (adding) MissingSheet(sp, if (way.isLift) sp.texts.missingStartsAt(sp.shortName(way)) else sp.texts.missingStartsBelow(sp.shortName(way)),
        onDismiss = { adding = false }) { vm.addMissing(it, way.geometry.last()) }
    if (correcting) AlertDialog(
        onDismissRequest = { correcting = false },
        title = { Text(sp.texts.correct(sp.shortName(way))) },
        text = { CorrectionForm(way) { kind, value -> vm.submit(kind, way, value); correcting = false
            thanks = sp.texts.thanksWeCheckItBefore } },
        confirmButton = {}, dismissButton = { TextButton(onClick = { Usage.tap("correction_cancel"); correcting = false }) { Text(sp.texts.cancel) } },
    )
}

/** A lift's opening hours, its queue now (skiers' waits in the last half hour), the waits the router counts on, and "busier than usual". */
@Composable
private fun LiftWaits(vm: AppViewModel, map: app.pistio.core.map.ResortMap, way: MapWay, board: app.pistio.core.live.LiveBoard?, sp: Speech, all: List<app.pistio.core.community.Contribution>, now: Double) {
    val estimate = QueueTimes.estimate(all, way.id, now)
    val busy = vm.conditions().busyLine(way.id, sp)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        board?.card(way, now, sp)?.let { BoardLine(it) }
        Row(Modifier.testTag("lift_hours"), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Schedule, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(app.pistio.core.routing.LiftHours.today(map, now, board).liftLine(way, sp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        estimate?.let { e ->
            val level = app.pistio.core.activity.QueueLevel.of(e.seconds)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(level.color, CircleShape))
                Spacer(Modifier.width(8.dp))
                Text(sp.texts.queueNow + LiveReportStyle.wait(e.seconds, sp), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(8.dp))
                Text(LiveReportStyle.age(now - e.latestAt, sp) + if (e.samples > 1) sp.texts.skiersPart(e.samples) else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        LiftQueueInfo(vm, way, sp)
        // "Busier than usual today (×1.4)", from today's waits against the usual ones.
        busy?.let {
            Text(it, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** One line: colour icon square + name; once sent it fills with its colour and shows a ✓. */
@Composable
private fun ReportLine(k: ContributionKind, sp: Speech, on: Boolean, modifier: Modifier, onTap: () -> Unit) {
    val title = LiveReportStyle.title(k, sp)
    val shape = RoundedCornerShape(20.dp)
    Row(modifier.scale(if (on) 1.03f else 1f).heightIn(min = 60.dp).clip(shape)
        .background(if (on) k.reportColor else MaterialTheme.colorScheme.surface)
        .border(if (on) 3.dp else 0.dp, if (on) Look.pair(Brand.Night, Color.White) else Color.Transparent, shape)
        .clickable(onClick = onTap) // usage: logged by the caller
        .semantics { contentDescription = title; if (on) stateDescription = sp.texts.sent }
        .testTag("slope_report_${k.name}")
        .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).background(if (on) Color.White.copy(alpha = 0.25f) else k.reportColor, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center) {
            Icon(k.reportIcon, null, tint = k.onReportColor, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(10.dp))
        Text(title.uppercase(), color = if (on) k.onReportColor else MaterialTheme.colorScheme.onSurface,
            fontFamily = PistioType.Display, fontSize = 18.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f))
        if (on) Text("✓", color = k.onReportColor, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
    }
}

/** Section titles on the slope card: Anton. */
@Composable
private fun CardHeading(text: String) {
    Text(text, fontFamily = PistioType.Display, fontSize = 20.sp, lineHeight = 24.sp, letterSpacing = 0.6.sp,
        color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.semantics { heading() })
}

/** A way's small badge: its number on its colour, or a lift icon. */
@Composable
private fun MiniBadge(way: MapWay) {
    // Grows with the text at large font sizes, both ways: the number is never cut and the badge stays a square.
    val side = with(androidx.compose.ui.platform.LocalDensity.current) { 22.sp.toDp() }.coerceAtLeast(22.dp)
    Box(Modifier.defaultMinSize(side, side).background(if (way.isLift) Brand.Blue else way.color, RoundedCornerShape(6.dp)).border(1.dp, Look.badgeEdge, RoundedCornerShape(6.dp))
        .padding(horizontal = 3.dp), contentAlignment = Alignment.Center) {
        val ref = way.ref
        if (ref != null && !way.isLift) Text(ref, color = Color.White, fontFamily = PistioType.Display, fontSize = if (ref.length > 2) 9.sp else 13.sp, lineHeight = 18.sp, maxLines = 1, softWrap = false)
        else Icon(way.icon, null, tint = Color.White, modifier = Modifier.size(side * 0.64f))
    }
}

@Composable
private fun FooterLink(control: String, text: String, onClick: () -> Unit) {
    TextButton(onClick = { Usage.tap(control); onClick() }, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(text, color = Look.link, fontFamily = PistioType.Body, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}

/** The card's name. */
private val CardTitle = TextStyle(color = Color.White, fontFamily = PistioType.Display, fontSize = 30.sp, lineHeight = 32.sp)

/** A text that gets a little smaller when a long word (PANORAMAABFAHRT) would otherwise break mid-word. */
@Composable
private fun WholeWords(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    var scale by remember(text) { mutableStateOf(1f) }
    var ready by remember(text) { mutableStateOf(false) }
    Text(text, style = LocalTextStyle.current.merge(style), fontSize = style.fontSize * scale, lineHeight = style.lineHeight * scale,
        modifier = modifier.drawWithContent { if (ready) drawContent() },
        onTextLayout = { r ->
            val split = (0 until r.lineCount - 1).any { i ->
                val e = r.getLineEnd(i)
                e in 1 until text.length && !text[e - 1].isWhitespace() && !text[e].isWhitespace()
            }
            if (split && scale > 0.6f) scale -= 0.08f else ready = true
        })
}
