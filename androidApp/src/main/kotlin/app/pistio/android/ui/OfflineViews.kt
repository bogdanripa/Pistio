package app.pistio.android.ui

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
import androidx.compose.ui.graphics.Color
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
