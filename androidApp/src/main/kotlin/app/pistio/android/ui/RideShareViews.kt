package app.pistio.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.Usage
import app.pistio.core.guidance.ActiveRoute
import app.pistio.android.AppViewModel
import app.pistio.core.routing.RouteProgress
import app.pistio.core.social.RideShare
import app.pistio.core.social.RideShares

/**
 * Under the nav card: "Share ride" while I'm guided somewhere; once shared, who follows (small
 * avatars) and Stop. Following a friend's ride instead: "Following Bogdan → Rifugio Graffer", or a
 * quiet "ended" once they got there.
 */
@Composable
internal fun RideShareRow(vm: AppViewModel, route: ActiveRoute) {
    val shares = vm.container.rideShares
    val view by shares.view.collectAsStateWithLifecycle()
    val sp = vm.container.speech()
    val following = view.following
    val mine = view.mine
    when {
        following != null -> Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            PersonAvatar(following.owner.name, following.owner.picture, size = 26, ring = if (following.ended) null else Brand.Teal, ringWidth = 2)
            Spacer(Modifier.width(8.dp))
            Text(if (following.ended) RideShares.endedLine(following, sp) else RideShares.followingLine(following, sp),
                style = MaterialTheme.typography.bodyMedium, fontWeight = if (following.ended) FontWeight.Normal else FontWeight.Bold,
                color = if (following.ended) MaterialTheme.colorScheme.onSurfaceVariant else Brand.Navy,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        mine != null -> Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (mine.followers.isEmpty()) Icon(Icons.Filled.Groups, null, tint = Brand.Blue, modifier = Modifier.size(22.dp))
            else Box {
                mine.followers.take(4).forEachIndexed { i, p ->
                    Box(Modifier.offset(x = (i * 18).dp)) { PersonAvatar(p.name, p.picture, size = 26, ring = Color.White, ringWidth = 2) }
                }
                Spacer(Modifier.width((26 + 18 * (minOf(4, mine.followers.size) - 1)).dp))
            }
            Spacer(Modifier.width(8.dp))
            Text(RideShares.followersLine(mine, sp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                color = Brand.Navy, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            IconButton(onClick = { Usage.tap("share_ride_stop"); shares.endMine() }) { Icon(Icons.Filled.Close, sp.texts.stopSharing) }
        }
        shares.canShare && route.previewArea == null && route.state != RouteProgress.State.ARRIVED ->
            OutlinedButton(onClick = { Usage.tap("share_ride"); shares.share() }, colors = ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Icon(Icons.Filled.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text(sp.texts.shareRide, fontWeight = FontWeight.Bold)
            }
    }
}

/** A friend's ride: "Bogdan is heading to Rifugio Graffer · Follow?" One tap to follow, one to put away. */
@Composable
internal fun RideShareOfferCard(vm: AppViewModel, share: RideShare) {
    val sp = vm.container.speech()
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), shadowElevation = 6.dp, color = Color.Transparent) {
        Row(Modifier.background(Brand.hero).padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            PersonAvatar(share.owner.name, share.owner.picture, size = 40, ring = Brand.Teal, ringWidth = 2)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(RideShares.offerLine(share, sp), color = Color.White, fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(RideShares.followQuestion(sp), color = Brand.Teal, style = MaterialTheme.typography.bodyMedium)
            }
            Button(onClick = { Usage.tap("share_ride_follow"); vm.container.rideShares.follow(share) },
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Brand.Night)) {
                Icon(Icons.Filled.Navigation, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp))
                Text(sp.texts.followTitle, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = { Usage.tap("share_ride_not_now"); vm.container.rideShares.dismiss(share) }) {
                Icon(Icons.Filled.Close, sp.texts.notNow, tint = Color.White.copy(alpha = 0.8f))
            }
        }
    }
}
