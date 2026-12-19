package app.pistio.android.ui

import androidx.compose.foundation.layout.heightIn

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.DownhillSkiing
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.Tab
import app.pistio.android.data.rememberPhoto
import app.pistio.core.Time
import app.pistio.core.activity.ActivityKind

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
            color = Color.White, fontFamily = PistioType.Display, fontSize = (size * 0.4).sp)
    }
}

/**
 * Tapping a friend (on the map or in Friends): where they are, how fresh that is, their battery,
 * how far away, and one tap to get a route to them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FriendSheet(vm: AppViewModel, friendId: String, onDismiss: () -> Unit) {
    val graph by vm.social.graph.collectAsStateWithLifecycle()
    val liveAll by vm.friends.friends.collectAsStateWithLifecycle()
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val sp = vm.container.speech()
    val saved = graph.friends.firstOrNull { it.id == friendId }
    val live = liveAll.firstOrNull { it.id == friendId }
    val name = live?.name ?: saved?.name ?: ""
    val now = Time.now()
    val canSee = live != null && !live.sharingPaused
    var confirmRemove by remember { mutableStateOf(false) }

    val fresh = canSee && live?.isStale(now) == false
    // The way to them, for "≈ 6 min · 1.2 km · 1 lift" under the button.
    val route = remember(live?.position, rec.lastPoint?.coordinate) {
        val (map, router) = vm.mapState.value ?: return@remember null
        val me = rec.lastPoint?.coordinate ?: return@remember null
        val node = live?.takeIf { canSee }?.let { map.nearestNode(it.position) } ?: return@remember null
        if (map.boundingBox?.contains(me) != true) null
        else router.directions(me, vm.navigator.ridingLift(me), node, vm.navigator.profile(), vm.container.conditions())
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 18.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // Hero: who, and what they're doing right now.
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Brand.hero).padding(18.dp),
                verticalAlignment = Alignment.CenterVertically) {
                PersonAvatar(name, saved?.picture, 68, if (fresh) Brand.Teal else Color.White.copy(alpha = 0.3f))
                Column(Modifier.padding(start = 14.dp)) {
                    Text(name.uppercase(), fontFamily = PistioType.Display, fontSize = 28.sp, color = Color.White, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (fresh) { Box(Modifier.size(8.dp).background(Brand.Teal, CircleShape)); Text("  ", fontSize = 4.sp) }
                        Text(when {
                            live == null -> saved?.let { sp.t("Not sharing location right now · friends since ${Format.day(it.since)}",
                                "Nu își partajează locația acum · prieteni din ${Format.day(it.since)}") }.orEmpty()
                            live.sharingPaused -> sp.t("Location paused", "Locație pe pauză")
                            live.isStale(now) -> sp.t("Last seen ${sp.minutes(now - live.updatedAt)} ago", "Văzut ultima dată acum ${sp.minutes(now - live.updatedAt)}")
                            else -> sp.t("Live · updated ${sp.minutes(now - live.updatedAt)} ago", "Live · actualizat acum ${sp.minutes(now - live.updatedAt)}")
                        }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.8f))
                    }
                }
            }
            if (live != null && canSee) live.heading?.let { FriendHeadingRow(it, live.updatedAt, sp) }
            if (live != null && canSee) {
                // Facts: equal columns.
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                    .padding(vertical = 14.dp)) {
                    FriendStat(Icons.Filled.DownhillSkiing, live.currentWay ?: when (live.activity) {
                        ActivityKind.SKIING -> sp.t("Skiing", "Schiază")
                        ActivityKind.LIFT -> sp.t("On a lift", "Pe teleschi")
                        else -> sp.t("Paused", "Pauză")
                    }, sp.t("Now", "Acum"), Modifier.weight(1f))
                    rec.lastPoint?.coordinate?.let { me ->
                        FriendStat(Icons.Filled.NearMe, sp.distance(me.distanceTo(live.position)), sp.t("Away", "Distanță"), Modifier.weight(1f))
                    }
                    live.battery?.let {
                        Column(Modifier.weight(1f).padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            BatteryGlyph(it, live.charging, live.updatedAt, sp, height = 13.dp)
                            Spacer(Modifier.height(4.dp))
                            Text(sp.t("Battery", "Baterie").uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Button(onClick = {
                    vm.tab.value = Tab.SKI
                    onDismiss()
                    vm.navigator.navigateTo(live.position, name, overview = true)
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Night)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Directions, null)
                            Text("  " + sp.t("Take me to $name", "Du-mă la $name"), fontWeight = FontWeight.Bold)
                        }
                        route?.let {
                            Text(app.pistio.core.routing.RouteAdvice.about(it.duration) + " · " + app.pistio.core.routing.RouteAdvice.detailLine(it, sp),
                                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            ShowOnMapButton(enabled = canSee, stale = live?.isStale(now) == true,
                ago = live?.let { sp.minutes(now - it.updatedAt) } ?: "", sp = sp) {
                vm.tab.value = Tab.SKI
                onDismiss()
                vm.showFriendOnMap.value = friendId
            }
            if (saved != null) {
                TextButton(onClick = { confirmRemove = true }, Modifier.align(Alignment.CenterHorizontally)) {
                    Text(sp.t("Remove friend", "Șterge prietenul"), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
    if (confirmRemove) AlertDialog(onDismissRequest = { confirmRemove = false },
        title = { Text(sp.t("Remove $name?", "Ștergi pe $name?")) },
        text = { Text(sp.t("You'll stop seeing each other on the map. You can add each other again anytime.",
            "Nu vă mai vedeți pe hartă. Vă puteți adăuga din nou oricând.")) },
        confirmButton = { TextButton(onClick = { vm.social.removeFriend(friendId); confirmRemove = false; onDismiss() }) { Text(sp.t("Remove", "Șterge")) } },
        dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(sp.t("Cancel", "Anulează")) } })
}

@Composable
private fun FriendStat(icon: ImageVector, value: String, label: String, modifier: Modifier, tint: Color = MaterialTheme.colorScheme.onSurface) {
    Column(modifier.padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(18.dp), tint = Brand.Blue)
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = tint, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
