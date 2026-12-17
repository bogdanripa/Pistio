package app.pistio.android.ui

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
import androidx.compose.material.icons.filled.BatteryStd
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

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 22.dp).padding(bottom = 18.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PersonAvatar(name, saved?.picture, 64, if (canSee && live?.isStale(now) == false) Brand.Teal else Color.Gray.copy(alpha = 0.4f))
                Column(Modifier.padding(start = 14.dp)) {
                    Text(name, fontFamily = PistioType.Display, fontSize = 26.sp, color = MaterialTheme.colorScheme.onSurface)
                    Text(when {
                        live == null -> saved?.let { sp.t("Not sharing location right now · friends since ${Format.day(it.since)}",
                            "Nu își partajează locația acum · prieteni din ${Format.day(it.since)}") }.orEmpty()
                        live.sharingPaused -> sp.t("Location paused", "Locație pe pauză")
                        live.isStale(now) -> sp.t("Last seen ${sp.minutes(now - live.updatedAt)} ago", "Văzut ultima dată acum ${sp.minutes(now - live.updatedAt)}")
                        else -> sp.t("Live · updated ${sp.minutes(now - live.updatedAt)} ago", "Live · actualizat acum ${sp.minutes(now - live.updatedAt)}")
                    }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (live != null && canSee) {
                // The slope name gives way (ellipsis) so the distance and battery always show in full.
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Fact(Icons.Filled.DownhillSkiing, Modifier.weight(1f, fill = false), live.currentWay ?: when (live.activity) {
                        ActivityKind.SKIING -> sp.t("Skiing", "Schiază")
                        ActivityKind.LIFT -> sp.t("On a lift", "Pe teleschi")
                        else -> sp.t("Stopped", "Oprit")
                    })
                    rec.lastPoint?.coordinate?.let { me -> Fact(Icons.Filled.NearMe, text = sp.distance(me.distanceTo(live.position))) }
                    live.battery?.let { Fact(Icons.Filled.BatteryStd, text = "$it%") }
                }
                Button(onClick = {
                    vm.tab.value = Tab.SKI
                    onDismiss()
                    vm.navigator.navigateTo(live.position, name, overview = true)
                }, modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy)) {
                    Icon(Icons.Filled.Directions, null)
                    Text("  " + sp.t("Take me to $name", "Du-mă la $name"), fontWeight = FontWeight.Bold)
                }
            }
            if (saved != null) {
                TextButton(onClick = { confirmRemove = true }) {
                    Icon(Icons.Filled.PersonRemove, null, tint = MaterialTheme.colorScheme.error)
                    Text("  " + sp.t("Remove friend", "Șterge prietenul"), color = MaterialTheme.colorScheme.error)
                }
            }
            Spacer(Modifier.height(4.dp))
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
private fun Fact(icon: ImageVector, modifier: Modifier = Modifier, text: String) {
    Row(modifier.clip(RoundedCornerShape(50)).background(Brand.Blue.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurface)
        Text(" $text", Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}
