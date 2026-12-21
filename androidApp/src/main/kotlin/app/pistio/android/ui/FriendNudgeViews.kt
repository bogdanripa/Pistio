package app.pistio.android.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DownhillSkiing
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.core.i18n.Speech
import app.pistio.core.social.FriendNudgePlace
import app.pistio.core.social.Invites

/*
 * "Skiing is better with friends": the card on Ski, the empty Friends list and the prompt after a finished day.
 * When each shows is the shared FriendNudge policy (see FriendNudgeManager).
 */

/** Three skiers, one of them you, and a "+": the nudge's picture. */
@Composable
fun FriendsIllustration(size: Dp = 120.dp) {
    val small = size * 0.42f
    val big = size * 0.56f
    Box(Modifier.width(size * 1.15f).heightIn(min = size, max = size), contentAlignment = Alignment.Center) {
        Box(Modifier.size(size).background(Brand.Teal.copy(alpha = 0.18f), CircleShape))
        Bubble(Icons.Filled.Person, Brand.Blue, Color.White, small, Modifier.offset(x = -size * 0.3f, y = size * 0.1f))
        Bubble(Icons.Filled.Person, Brand.Navy, Color.White, small, Modifier.offset(x = size * 0.3f, y = size * 0.1f))
        Bubble(Icons.Filled.DownhillSkiing, Brand.Teal, Brand.Navy, big, Modifier.offset(y = -size * 0.04f))
        Box(Modifier.offset(x = size * 0.24f, y = -size * 0.3f).size(size * 0.24f).background(Color.White, CircleShape)
            .border(2.dp, Brand.Teal, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Add, null, Modifier.size(size * 0.17f), tint = Brand.Navy)
        }
    }
}

@Composable
private fun Bubble(icon: ImageVector, fill: Color, ink: Color, d: Dp, modifier: Modifier) {
    Box(modifier.size(d).background(fill, CircleShape).border(d * 0.06f, Color.White, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(d * 0.55f), tint = ink)
    }
}

/**
 * The three ways to add a friend, one tap each: shake phones (right here), show a QR code (no Pistio yet), or send
 * an invite link (anywhere). [onDark]: on the blue card / night sheet, or on the light Friends list.
 */
@Composable
fun FriendNudgeActions(vm: AppViewModel, sp: Speech, place: FriendNudgePlace, onDark: Boolean = true, onTap: () -> Unit = {}) {
    val context = LocalContext.current
    val nudge = vm.container.friendNudge
    var shaking by remember { mutableStateOf(false) }
    var qrLink by remember { mutableStateOf<String?>(null) }
    val shareLink: () -> Unit = {
        val r = vm.social.createInvite(vm.userId, vm.settings.current.displayName, null, vm.map?.id)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Invites.message(r.invite, r.link, sp.lang))
            .putExtra(Intent.EXTRA_SUBJECT, sp.t("Ski with me on Pistio", "Hai la schi cu Pistio"))
        context.startActivity(Intent.createChooser(send, sp.t("Invite with…", "Invită prin…")))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NudgeAction(sp.t("Shake", "Scutură"), Icons.Filled.Vibration, primary = true, onDark, Modifier.weight(1f)) {
            nudge.tapped("shake", place); onTap(); shaking = true
        }
        NudgeAction(sp.t("My QR", "Codul QR"), Icons.Filled.QrCode, primary = false, onDark, Modifier.weight(1f)) {
            nudge.tapped("qr", place); onTap()
            qrLink = vm.social.createInvite(vm.userId, vm.settings.current.displayName, null, vm.map?.id).link
        }
        NudgeAction(sp.t("Send link", "Trimite link"), Icons.Filled.Share, primary = false, onDark, Modifier.weight(1f)) {
            nudge.tapped("link", place); onTap(); shareLink()
        }
    }
    if (shaking) ShakeDialog(vm, sp, onDismiss = { shaking = false }, sendLink = shareLink)
    qrLink?.let { InviteQrDialog(it, sp) { qrLink = null } }
}

@Composable
private fun NudgeAction(label: String, icon: ImageVector, primary: Boolean, onDark: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ink = if (primary || !onDark) Brand.Navy else Color.White
    val fill = when { primary -> Brand.Teal; onDark -> Color.White.copy(alpha = 0.16f); else -> Brand.Ice }
    val shape = RoundedCornerShape(14.dp)
    Column(modifier.heightIn(min = 56.dp).clip(shape).background(fill, shape)
        .then(if (onDark && !primary) Modifier.border(1.dp, Color.White.copy(alpha = 0.28f), shape) else Modifier)
        .clickable(onClick = onClick).padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, Modifier.size(20.dp), tint = ink)
        Text(label, color = ink, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, maxLines = 2,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** On the Ski home screen above Start, with fewer than two friends and not while recording. Dismissible. */
@Composable
fun FriendNudgeCard(vm: AppViewModel, sp: Speech, friends: Int) {
    val nudge = vm.container.friendNudge
    val copy = nudge.copy(FriendNudgePlace.HOME, friends, sp)
    LaunchedEffect(Unit) { nudge.shown(FriendNudgePlace.HOME) }
    val shape = RoundedCornerShape(22.dp)
    Box(Modifier.fillMaxWidth().shadow(10.dp, shape).clip(shape)
        .background(Brush.linearGradient(listOf(Brand.Blue, Color(0xFF0A2F9E))))) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                FriendsIllustration(54.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).padding(end = 36.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(copy.title.uppercase(), fontFamily = PistioType.Display, fontSize = 22.sp, lineHeight = 26.sp, color = Color.White, maxLines = 2)
                    Text(copy.text, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.88f))
                }
            }
            FriendNudgeActions(vm, sp, FriendNudgePlace.HOME)
        }
        IconButton(onClick = { nudge.dismissed(FriendNudgePlace.HOME) },
            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(36.dp)) {
            Box(Modifier.size(28.dp).background(Color.White.copy(alpha = 0.2f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Close, sp.t("Not now", "Nu acum"), Modifier.size(16.dp), tint = Color.White)
            }
        }
    }
}

/** The empty Friends list: a picture, why, and the three ways to add someone. */
@Composable
fun FriendsEmptyState(vm: AppViewModel, sp: Speech) {
    val nudge = vm.container.friendNudge
    val copy = nudge.copy(FriendNudgePlace.FRIENDS, 0, sp)
    LaunchedEffect(Unit) { nudge.shown(FriendNudgePlace.FRIENDS) }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(20.dp)).padding(vertical = 18.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FriendsIllustration(116.dp)
        Text(copy.title.uppercase(), fontFamily = PistioType.Display, fontSize = 28.sp, lineHeight = 32.sp, color = Brand.Navy, textAlign = TextAlign.Center)
        Text(copy.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        FriendNudgeActions(vm, sp, FriendNudgePlace.FRIENDS, onDark = false)
        Text(sp.t("Next to you? Shake. No Pistio yet? Show your QR. Far away? Send the link: you're friends as soon as they open it.",
            "E lângă tine? Scuturați. N-are Pistio? Arată codul QR. E departe? Trimite linkul: sunteți prieteni când îl deschide."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/** After a finished day: "Who did you ski with today?". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AfterDayFriendsSheet(vm: AppViewModel) {
    val nudge = vm.container.friendNudge
    val open by nudge.afterDay.collectAsStateWithLifecycle()
    if (!open) return
    val sp = vm.container.speech()
    val copy = nudge.copy(FriendNudgePlace.AFTER_DAY, 0, sp)
    var answered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { nudge.shown(FriendNudgePlace.AFTER_DAY) }
    val close = { notNow: Boolean ->
        // "Not now", or swiped away without choosing: a dismissal.
        if (notNow || !answered) nudge.dismissed(FriendNudgePlace.AFTER_DAY)
        nudge.afterDay.value = false
    }
    ModalBottomSheet(onDismissRequest = { close(false) }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Brand.Night, dragHandle = null) {
        Column(Modifier.fillMaxWidth().background(Brand.hero).padding(24.dp).navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            FriendsIllustration(110.dp)
            Text(copy.title.uppercase(), fontFamily = PistioType.Display, fontSize = 30.sp, lineHeight = 34.sp, color = Color.White, textAlign = TextAlign.Center)
            Text(copy.text, style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = 0.85f), textAlign = TextAlign.Center)
            FriendNudgeActions(vm, sp, FriendNudgePlace.AFTER_DAY) { answered = true }
            TextButton(onClick = { close(true) }) {
                Text(sp.t("Not now", "Nu acum"), color = Color.White.copy(alpha = 0.8f), fontWeight = FontWeight.Bold)
            }
        }
    }
}
