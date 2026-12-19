package app.pistio.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.data.Connectivity
import app.pistio.android.data.Friend
import app.pistio.core.Time
import app.pistio.core.activity.ActivityKind
import app.pistio.core.i18n.Speech
import app.pistio.core.social.BatteryGauge
import app.pistio.core.social.FriendLive
import app.pistio.core.social.HeadingTo
import app.pistio.core.social.OfflineState

/**
 * Under the search bar: this ski area works with no signal ("Available offline"), or there is no signal right now
 * and what still works ("Offline · map on phone · 2 to sync").
 */
@Composable
fun OfflineBadge(vm: AppViewModel, sp: Speech) {
    val map by vm.mapState.collectAsStateWithLifecycle()
    val online by Connectivity.online.collectAsStateWithLifecycle()
    val pending by vm.container.uploads.pending.collectAsStateWithLifecycle()
    val id = map?.first?.id ?: return
    val state = OfflineState.of(online, vm.resorts.isSaved(id))
    val ok = state == OfflineState.AVAILABLE_OFFLINE || state == OfflineState.OFFLINE_READY
    val tint = if (online) Brand.Teal else if (ok) MaterialTheme.colorScheme.onSurface else Color(0xFFE08A00)
    Row(Modifier.testTag("offlineBadge").clip(RoundedCornerShape(50))
        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)).padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(if (!online) Icons.Filled.WifiOff else if (ok) Icons.Filled.CloudDone else Icons.Filled.CloudDownload, null,
            Modifier.size(16.dp), tint = tint)
        Spacer(Modifier.width(6.dp))
        Text(state.label(sp, pending), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = tint, maxLines = 1)
    }
}

/** In a friend's sheet: where they're heading and when they should get there, as their phone last said. */
@Composable
fun FriendHeadingRow(heading: HeadingTo, updatedAt: Double, sp: Speech) {
    var now by remember { mutableStateOf(Time.now()) }
    LaunchedEffect(heading) { while (true) { now = Time.now(); kotlinx.coroutines.delay(30_000) } }
    Row(Modifier.fillMaxWidth().testTag("friendHeading").clip(RoundedCornerShape(20.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Flag, null, Modifier.size(36.dp).clip(CircleShape).background(Brand.Blue.copy(alpha = 0.12f)).padding(8.dp), tint = Brand.Blue)
        Column(Modifier.padding(start = 12.dp)) {
            Text(FriendLive.headingTitle(heading, sp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2)
            Text(listOfNotNull(FriendLive.etaText(heading, now, sp),
                sp.t("said ${FriendLive.ago(now - updatedAt, sp)}", "spus ${FriendLive.ago(now - updatedAt, sp)}")).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * On the map, for the friend whose sheet is open: their way to where they're heading (worked out on this phone, so it
 * shows with no signal too) and a pin at the end.
 */
fun headingItems(vm: AppViewModel, f: Friend): List<MapItem> {
    val h = f.heading ?: return emptyList()
    val (map, router) = vm.mapState.value ?: return emptyList()
    val line = runCatching {
        if (map.boundingBox?.contains(f.position) != true) return@runCatching null
        val node = map.nearestNode(h.coordinate) ?: return@runCatching null
        val riding = if (f.activity == ActivityKind.LIFT) map.nearestWay(f.position, 30.0)?.takeIf { it.isLift } else null
        router.directions(f.position, riding, node, vm.navigator.profile(), vm.container.conditions())?.geometry
    }.getOrNull() ?: listOf(f.position, h.coordinate)
    return listOf(
        MapItem.Line(line, Brand.Blue.copy(alpha = 0.75f), 10f, dash = floatArrayOf(18f, 14f)),
        MapItem.Pin(h.coordinate, FriendLive.headingTitle(h, vm.container.speech())),
    )
}

/**
 * A friend's battery as it really is: the cell fills to their %, green / amber / red by level,
 * a bolt when the phone is plugged in, and grey with its age when the reading is old.
 */
@Composable
fun BatteryGlyph(percent: Int, charging: Boolean?, updatedAt: Double, sp: Speech, height: Dp = 14.dp, showLabel: Boolean = true) {
    var now by remember { mutableStateOf(Time.now()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(60_000); now = Time.now() } }
    val tone = BatteryGauge.tone(percent, updatedAt, now)
    val color = batteryColor(tone)
    val level = BatteryGauge.level(percent).toFloat()
    val bolt = charging == true
    Row(verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.semantics(mergeDescendants = true) {
            contentDescription = "Battery $percent%" + if (bolt) ", charging" else ""
        }) {
        Canvas(Modifier.size(width = height * 2.05f, height = height)) {
            val h = size.height
            val bodyW = size.width - h * 0.16f
            val stroke = maxOf(1.2f, h * 0.1f)
            drawRoundRect(color, topLeft = Offset(stroke / 2, stroke / 2), size = Size(bodyW - stroke, h - stroke),
                cornerRadius = CornerRadius(h * 0.28f), style = Stroke(stroke))
            val pad = h * 0.18f
            val fillW = maxOf(h * 0.12f, (bodyW - 2 * pad) * level)
            drawRoundRect(color, topLeft = Offset(pad, pad), size = Size(fillW, h - 2 * pad), cornerRadius = CornerRadius(h * 0.14f))
            drawRoundRect(color, topLeft = Offset(bodyW + h * 0.02f, h * 0.29f), size = Size(h * 0.14f, h * 0.42f), cornerRadius = CornerRadius(h * 0.06f))
            if (bolt) {
                val cx = bodyW / 2; val t = h * 0.12f; val b = h * 0.88f
                val p = Path().apply {
                    moveTo(cx + h * 0.08f, t); lineTo(cx - h * 0.22f, h * 0.55f); lineTo(cx - h * 0.01f, h * 0.55f)
                    lineTo(cx - h * 0.08f, b); lineTo(cx + h * 0.22f, h * 0.45f); lineTo(cx + h * 0.01f, h * 0.45f); close()
                }
                drawPath(p, Color.Black.copy(alpha = 0.35f), style = Stroke(h * 0.08f))
                drawPath(p, Color.White)
            }
        }
        if (showLabel) {
            Spacer(Modifier.width(5.dp))
            Text(BatteryGauge.label(percent, updatedAt, now, sp), fontWeight = FontWeight.Bold, maxLines = 1,
                style = MaterialTheme.typography.titleSmall,
                color = if (tone == BatteryGauge.Tone.STALE) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
        }
    }
}

fun batteryColor(tone: BatteryGauge.Tone): Color = when (tone) {
    BatteryGauge.Tone.GOOD -> Color(0xFF29B35C)
    BatteryGauge.Tone.LOW -> Color(0xFFF59E12)
    BatteryGauge.Tone.CRITICAL -> Color(0xFFE02E29)
    BatteryGauge.Tone.STALE -> Color.Gray
}

/** "Show on map" on a friend's sheet: off when there's no position to show; says how old an old one is. */
@Composable
fun ShowOnMapButton(enabled: Boolean, stale: Boolean, ago: String, sp: Speech, onClick: () -> Unit) {
    androidx.compose.material3.OutlinedButton(onClick = onClick, enabled = enabled,
        modifier = Modifier.fillMaxWidth().testTag("showOnMap"),
        colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = Brand.Blue)) {
        Icon(Icons.Filled.Map, null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(sp.t("Show on map", "Arată pe hartă"), fontWeight = FontWeight.Bold)
        if (enabled && stale) Text("  · " + sp.t("last seen $ago ago", "văzut acum $ago"),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}
