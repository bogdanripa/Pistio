package app.pistio.android.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import app.pistio.android.Usage
import app.pistio.core.map.MapWay
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.filled.PersonalInjury
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.core.Time
import app.pistio.core.activity.QueueLevel
import app.pistio.core.community.ContributionKind
import app.pistio.core.community.LiveReportStyle
import app.pistio.core.community.LiveReports
import app.pistio.core.community.SlopeCard
import app.pistio.core.i18n.Speech

val ContributionKind.reportIcon: ImageVector
    get() = when (this) {
        ContributionKind.CROWDING -> Icons.Filled.Groups
        ContributionKind.LONG_QUEUE -> Icons.Filled.HourglassBottom
        ContributionKind.ACCIDENT -> Icons.Filled.PersonalInjury
        ContributionKind.ICY -> Icons.Filled.AcUnit
        ContributionKind.CLOSURE -> Icons.Filled.Block
        ContributionKind.FOG -> Icons.Filled.Cloud
        ContributionKind.GREAT_SNOW -> Icons.Filled.AutoAwesome
        ContributionKind.QUEUE_TIME -> Icons.Filled.Timer
        else -> Icons.Filled.Warning
    }

val ContributionKind.reportColor: Color get() = Color(LiveReportStyle.color(this))
val ContributionKind.onReportColor: Color get() = Color(LiveReportStyle.onColor(this))
val QueueLevel.color: Color get() = Color(LiveReportStyle.queueColor(this))

/**
 * Waze for the mountain: big tiles you can hit with gloves on, one tap sends. The title is what the report is
 * about: the lift or slope you're on (or just the spot), with what else is close by when GPS picked the wrong one.
 * The tapped tile stays ticked with where the report is now and an Undo. Below: what others reported nearby, with
 * "still there" / "gone" so stale reports die quickly.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun LiveReportSheet(vm: AppViewModel, sp: Speech) {
    TrackScreen("live_report")
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val map = vm.map
    val here = rec.lastPoint?.coordinate
    val pinned = remember(map, here) { if (map != null && here != null) LiveReports.pin(map, here) else null }
    // Picked instead of what GPS says: kept until the sheet closes.
    var picked by remember { mutableStateOf<MapWay?>(null) }
    val way = picked ?: pinned
    val others = remember(map, here, way?.id) { if (map != null && here != null) LiveReports.others(map, here, way) else emptyList() }

    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState()).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            Text(SlopeCard.reportAt(sp), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary, letterSpacing = 1.5.sp)
            Text((if (here == null) sp.texts.waitingForGps else way?.let { sp.shortName(it) } ?: SlopeCard.yourSpot(sp)).uppercase(),
                style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("report_destination").semantics { heading() })
        }
        if (others.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(SlopeCard.notThere(sp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                others.forEach { w ->
                    Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) {
                        Usage.tap("report_destination", mapOf("way" to w.id))
                        picked = w
                    }.testTag("report_other"), contentAlignment = Alignment.Center) { WayBadge(w, sp) }
                }
            }
        }
        ReportTiles(vm, way, sp)
        NearbyReports(vm, sp, sp.texts.reportedNearYou)
        AddPlaceRow(vm, sp, sp.texts.addPlaceHere)
        Text(sp.texts.sharedWithSkiersAtThis,
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
    }
}

/** "Near [lift badge]" under a sheet title. */
@Composable
internal fun NearLine(hasFix: Boolean, way: MapWay?, sp: Speech) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        when {
            !hasFix -> Text(sp.texts.waitingForGps, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            way != null -> {
                Text(sp.texts.near, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(6.dp)); WayBadge(way, sp)
            }
            else -> {
                Icon(Icons.Filled.Place, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(4.dp))
                Text(sp.texts.atYourSpot, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private val LiftPill = Color(0xFF1D3A80)

/** A lift or slope as a small coloured pill: slope colour (or lift navy) with its short name. */
@Composable
internal fun WayBadge(way: MapWay, sp: Speech) {
    Row(Modifier.background(if (way.isLift) Look.pair(way.color, LiftPill) else way.color, RoundedCornerShape(14.dp)).border(1.dp, Look.badgeEdge, RoundedCornerShape(14.dp)).padding(horizontal = 9.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        // Grows with the text beside it.
        Icon(way.icon, null, Modifier.size(with(LocalDensity.current) { 14.sp.toDp() }), tint = Color.White)
        Spacer(Modifier.width(4.dp))
        Text(sp.shortName(way), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = Color.White)
    }
}

/** The 2-column one-tap tiles about [way] (null: the spot). A sent one stays ticked; the line above says where it is now. */
@Composable
internal fun ReportTiles(vm: AppViewModel, way: MapWay?, sp: Speech) {
    val all by vm.contributions.all.collectAsStateWithLifecycle()
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) { if (notice != null) { kotlinx.coroutines.delay(3_000); notice = null } }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // A tap that can't send says why instead of doing nothing.
        androidx.compose.animation.AnimatedVisibility(notice != null) {
            Row(Modifier.fillMaxWidth().background(Brand.Blue, RoundedCornerShape(14.dp)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Info, null, Modifier.size(20.dp), tint = Color.White)
                Spacer(Modifier.width(8.dp))
                Text(notice ?: "", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
        SentReport(vm, way, sp)
        LiveReports.order(way).chunked(2).forEach { row ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { k ->
                    val on = LiveReports.mine(all, vm.userId, vm.map?.id, way?.id, k, Time.now()) != null
                    ReportTile(k, sp, on, Modifier.weight(1f).fillMaxHeight()) {
                        Usage.tap("live_report", mapOf("kind" to k.name, "way" to way?.id))
                        val r = vm.report(k, way)
                        haptics.performHapticFeedback(if (r.sent) androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
                            else androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                        notice = if (r.sent) null else r.problem
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/**
 * My newest report about [way] (null: the spot): where it is now (with the others, or still on this phone) and Undo.
 * It comes from the saved report, so it's still there when the sheet opens again, and it changes once it's sent.
 */
@Composable
internal fun SentReport(vm: AppViewModel, way: MapWay?, sp: Speech) {
    val all by vm.contributions.all.collectAsStateWithLifecycle()
    val online by app.pistio.android.data.Connectivity.online.collectAsStateWithLifecycle()
    val c = LiveReports.latestMine(all, vm.userId, vm.map?.id, way?.id, Time.now())
    androidx.compose.animation.AnimatedVisibility(c != null) {
        // The last one while it fades out after Undo.
        val shown = remember { mutableStateOf(c) }.also { if (c != null) it.value = c }.value ?: return@AnimatedVisibility
        Row(Modifier.fillMaxWidth().background(Brand.Navy, RoundedCornerShape(16.dp)).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
            .testTag("report_thanks"), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CheckCircle, null, Modifier.size(24.dp), tint = Brand.Teal)
            Spacer(Modifier.width(12.dp))
            Text(SlopeCard.sentLine(shown, way, online, sp), color = Color.White, fontFamily = PistioType.Body, fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp, modifier = Modifier.weight(1f).padding(vertical = 8.dp)
                    .semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite })
            androidx.compose.material3.TextButton(onClick = {
                Usage.tap("live_report_undo", mapOf("kind" to shown.kind.name))
                app.pistio.android.Diag.log("report", "undo", mapOf("kind" to shown.kind.name, "way" to shown.wayId))
                vm.contributions.dispute(shown.id, vm.userId)
            }, Modifier.heightIn(min = 48.dp).testTag("report_undo")) {
                Text(SlopeCard.undo(sp), color = Brand.Teal, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

/** What others reported nearby, as cards: colour stripe, what and where, and "still true?" Yes / Gone. */
@Composable
internal fun NearbyReports(vm: AppViewModel, sp: Speech, title: String, wayId: String? = null) {
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val all by vm.contributions.all.collectAsStateWithLifecycle()
    val map = vm.map
    val here = rec.lastPoint?.coordinate
    val now = Time.now()
    val nearby = LiveReports.nearby(all, map?.id, if (wayId == null) here else null, now)
        .filter { wayId == null || it.wayId == wayId }.take(if (wayId == null) 6 else 8)
    if (nearby.isEmpty()) return
    val canReport = remember(rec.lastPoint, map?.id) { vm.canReport() }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(title)
        nearby.forEach { c ->
            val way = c.wayId?.let { map?.ways?.get(it) }
            val mine = c.authorId == vm.userId
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                .height(IntrinsicSize.Min)) {
                Box(Modifier.width(6.dp).fillMaxHeight().background(c.kind.reportColor, RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp)))
                Column(Modifier.padding(12.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(36.dp).background(c.kind.reportColor, CircleShape), contentAlignment = Alignment.Center) {
                            Icon(c.kind.reportIcon, null, Modifier.size(20.dp), tint = c.kind.onReportColor)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(LiveReportStyle.reportLabel(c, now, sp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface)
                            Text(listOfNotNull(LiveReportStyle.confidence(c, now, sp),
                                c.evidence?.takeIf { c.queuedVote == null && it.confirmations > 1 }?.let { sp.texts.skiers(it.confirmations) })
                                .joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (wayId == null) way?.let { WayBadge(it, sp) }
                    }
                    if (mine || canReport) Row(verticalAlignment = Alignment.CenterVertically) {
                        if (mine) {
                            Text(sp.texts.yourReport, style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                            OutlinedButton(onClick = { Usage.tap("report_gone", mapOf("kind" to c.kind.name, "mine" to true)); vm.contributions.dispute(c.id, vm.userId) }, Modifier.heightIn(min = 48.dp)) {
                                Text(sp.texts.remove)
                            }
                        } else {
                            Text(sp.texts.stillTrue, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                            FilledTonalButton(onClick = { Usage.tap("report_still_true", mapOf("kind" to c.kind.name)); vm.contributions.confirm(c.id, vm.userId) }, Modifier.heightIn(min = 48.dp),
                                enabled = vm.userId !in c.confirmations) { Text(sp.texts.yesLabel) }
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(onClick = { Usage.tap("report_gone", mapOf("kind" to c.kind.name, "mine" to false)); vm.contributions.dispute(c.id, vm.userId) }, Modifier.heightIn(min = 48.dp),
                                enabled = vm.userId !in c.disputes) { Text(sp.texts.gone) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportTile(kind: ContributionKind, sp: Speech, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val bg = kind.reportColor
    val fg = kind.onReportColor
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.94f else 1f, label = "press")
    Column(modifier.graphicsLayer { scaleX = scale; scaleY = scale }.heightIn(min = 104.dp).background(bg, RoundedCornerShape(22.dp))
        .border(if (on) 4.dp else 0.dp, if (on) Brand.Teal else Color.Transparent, RoundedCornerShape(22.dp))
        // usage: logged by the caller
        .clickable(press, indication = androidx.compose.material3.ripple(), role = Role.Button, onClick = onClick)
        .semantics { if (on) stateDescription = sp.texts.sent }.testTag("report_${kind.name}").padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Icon(kind.reportIcon, null, Modifier.size(32.dp), tint = fg)
            if (on) Icon(Icons.Filled.CheckCircle, null, Modifier.size(28.dp), tint = fg)
        }
        Spacer(Modifier.height(8.dp))
        FitText(LiveReportStyle.title(kind, sp).uppercase(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold,
            color = fg, maxLines = 2, minScale = 0.6f)
        Text(LiveReportStyle.hint(kind, sp), style = MaterialTheme.typography.labelMedium, color = fg.copy(alpha = 0.9f),
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
