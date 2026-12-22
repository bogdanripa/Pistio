package app.pistio.android.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.semantics.Role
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
 * Waze for the mountain: big tiles you can hit with gloves on, one tap sends. The report is pinned to the
 * lift or slope you're on (or just the spot) and expires by itself. Below: what others reported nearby, with
 * "still there" / "gone" so stale reports die quickly.
 */
@Composable
fun LiveReportSheet(vm: AppViewModel, sp: Speech, onDone: () -> Unit) {
    TrackScreen("live_report")
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val map = vm.map
    val here = rec.lastPoint?.coordinate
    val pinned = remember(map, here) { if (map != null && here != null) LiveReports.pin(map, here) else null }

    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState()).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            Text(sp.t("Live report · one tap", "Raport live · o atingere").uppercase(), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary, letterSpacing = 1.5.sp)
            Text(sp.t("What's happening?", "Ce se întâmplă?").uppercase(), style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface)
            NearLine(here != null, pinned, sp)
        }
        ReportTiles(vm, sp, onSent = { onDone() })
        NearbyReports(vm, sp, sp.t("Reported near you", "Raportat lângă tine"))
        Text(sp.t("Shared with skiers at this resort, without your name or position. No signal? It's sent later.",
            "Se văd de schiorii din stațiune, fără numele sau poziția ta. Fără semnal? Se trimite mai târziu."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
    }
}

/** "Near [lift badge]" under a sheet title. */
@Composable
internal fun NearLine(hasFix: Boolean, way: MapWay?, sp: Speech) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        when {
            !hasFix -> Text(sp.t("Waiting for GPS…", "Se caută GPS…"), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            way != null -> {
                Text(sp.t("Near", "Lângă"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(6.dp)); WayBadge(way, sp)
            }
            else -> {
                Icon(Icons.Filled.Place, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(4.dp))
                Text(sp.t("At your spot", "Unde ești acum"), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** A lift or slope as a small coloured pill: slope colour (or lift navy) with its short name. */
@Composable
internal fun WayBadge(way: MapWay, sp: Speech) {
    Row(Modifier.background(way.color, RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(way.icon, null, Modifier.size(14.dp), tint = Color.White)
        Spacer(Modifier.width(4.dp))
        Text(sp.shortName(way), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = Color.White,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** The 2-column one-tap tiles, with a haptic and a "Sent" card that replaces them for a moment. */
@Composable
internal fun ReportTiles(vm: AppViewModel, sp: Speech, onSent: (() -> Unit)? = null) {
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val map = vm.map
    val here = rec.lastPoint?.coordinate
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var sent by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) { if (notice != null) { kotlinx.coroutines.delay(3_000); notice = null } }
    LaunchedEffect(sent) { if (sent != null) { kotlinx.coroutines.delay(2_500); sent = null; onSent?.invoke() } }
    androidx.compose.animation.AnimatedContent(sent, label = "tiles") { done ->
        if (done != null) {
            val k = remember { androidx.compose.animation.core.Animatable(0.6f) }
            LaunchedEffect(Unit) { k.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.45f, stiffness = 400f)) }
            Row(Modifier.fillMaxWidth().background(Brand.hero, RoundedCornerShape(22.dp)).padding(20.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CheckCircle, null, Modifier.size(44.dp).graphicsLayer { scaleX = k.value; scaleY = k.value }, tint = Brand.Teal)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(sp.t("Saved", "Salvat").uppercase(), style = MaterialTheme.typography.headlineSmall, color = Color.White)
                    Text(done, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.85f))
                }
            }
        } else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // A tap that can't send says why instead of doing nothing.
            androidx.compose.animation.AnimatedVisibility(notice != null) {
                Row(Modifier.fillMaxWidth().background(Brand.Blue, RoundedCornerShape(14.dp)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Info, null, Modifier.size(20.dp), tint = Color.White)
                    Spacer(Modifier.width(8.dp))
                    Text(notice ?: "", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
            ContributionKind.liveReports.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { k ->
                        ReportTile(k, sp, enabled = true, modifier = Modifier.weight(1f)) {
                            val r = vm.report(k)
                            val way = r.way
                            if (!r.sent) {
                                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                notice = r.problem
                            } else {
                                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                val mins = (k.lifetime / 60).toInt()
                                sent = LiveReportStyle.title(k, sp) + (way?.let { " · " + sp.shortName(it) } ?: "") +
                                    sp.t(" · fades in $mins min unless others confirm", " · dispare în $mins min dacă nu confirmă alții")
                            }
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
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
                                c.evidence?.takeIf { c.queuedVote == null && it.confirmations > 1 }?.let { sp.t("${it.confirmations} skiers", "${it.confirmations} schiori") })
                                .joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (wayId == null) way?.let { WayBadge(it, sp) }
                    }
                    if (mine || canReport) Row(verticalAlignment = Alignment.CenterVertically) {
                        if (mine) {
                            Text(sp.t("Your report", "Raportul tău"), style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                            OutlinedButton(onClick = { vm.contributions.dispute(c.id, vm.userId) }, Modifier.heightIn(min = 44.dp)) {
                                Text(sp.t("Remove", "Șterge"))
                            }
                        } else {
                            Text(sp.t("Still true?", "Încă e așa?"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                            FilledTonalButton(onClick = { vm.contributions.confirm(c.id, vm.userId) }, Modifier.heightIn(min = 44.dp),
                                enabled = vm.userId !in c.confirmations) { Text(sp.t("Yes", "Da")) }
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(onClick = { vm.contributions.dispute(c.id, vm.userId) }, Modifier.heightIn(min = 44.dp),
                                enabled = vm.userId !in c.disputes) { Text(sp.t("Gone", "Nu mai e")) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportTile(kind: ContributionKind, sp: Speech, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val bg = kind.reportColor.copy(alpha = if (enabled) 1f else 0.4f)
    val fg = kind.onReportColor
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.94f else 1f, label = "press")
    Column(modifier.graphicsLayer { scaleX = scale; scaleY = scale }.heightIn(min = 104.dp).background(bg, RoundedCornerShape(22.dp))
        .clickable(press, indication = androidx.compose.material3.ripple(), enabled = enabled, role = Role.Button, onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween) {
        Icon(kind.reportIcon, null, Modifier.size(32.dp), tint = fg)
        Spacer(Modifier.height(8.dp))
        Text(LiveReportStyle.title(kind, sp).uppercase(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold,
            color = fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(LiveReportStyle.hint(kind, sp), style = MaterialTheme.typography.labelMedium, color = fg.copy(alpha = 0.9f),
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
