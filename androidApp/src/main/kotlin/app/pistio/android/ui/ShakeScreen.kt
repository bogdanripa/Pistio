package app.pistio.android.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pistio.android.AppViewModel
import app.pistio.android.Diag
import app.pistio.android.Usage
import app.pistio.android.data.PistioServer
import app.pistio.core.i18n.Speech
import app.pistio.core.net.ShakePerson
import app.pistio.core.social.AskAgain
import app.pistio.core.social.Invites
import app.pistio.core.social.ShakeCounter
import app.pistio.core.social.ShakeMoment
import app.pistio.core.social.SkiGroup
import app.pistio.core.social.SocialGraph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.sqrt

private sealed interface ShakePhase {
    data object Ready : ShakePhase
    data object Searching : ShakePhase
    data class Found(val people: List<ShakePerson>) : ShakePhase
    data class Confirming(val person: ShakePerson) : ShakePhase
    data class Friends(val name: String) : ShakePhase
    data object Nobody : ShakePhase
    data class Declined(val name: String) : ShakePhase
    data object Failed : ShakePhase
}

/**
 * Shake to add a friend who's standing next to you: both open this screen and shake. The server
 * pairs shakes by time and place (Android and iPhone alike), each side confirms, and you're friends.
 */
@Composable
fun ShakeDialog(vm: AppViewModel, sp: Speech, onDismiss: () -> Unit, sendLink: () -> Unit) {
    TrackScreen("shake")
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf<ShakePhase>(ShakePhase.Ready) }
    var qrLink by remember { mutableStateOf<String?>(null) }

    fun shook(how: String) {
        phase = ShakePhase.Searching
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        val loc = lastLocation(context)
        val began = SystemClock.elapsedRealtime()
        fun ms() = (SystemClock.elapsedRealtime() - began).toInt()
        Diag.log("friends", "shake_sent", mapOf("how" to how, "position" to (loc != null),
            "accuracy" to loc?.accuracy?.toInt(), "age_s" to loc?.let { (System.currentTimeMillis() - it.time) / 1000 }, "session" to vm.container.server.hasSession))
        scope.launch {
            // Straight to the server: the friend is shaking right now, and a full sync first costs a second or more.
            if (!vm.container.server.hasSession) runCatching { vm.container.connectServer(null) }
            // Already friends: leave them out silently (the server does too); one new person left goes straight to confirm.
            val friendIds = vm.container.social.graph.value.friends.map { it.id }.toSet()
            val search = AskAgain(AskAgain.SEARCH_S)
            var asks = 0
            var people: List<ShakePerson>
            var status: Int
            do {
                val r = runCatching {
                    vm.container.server.shake(loc?.latitude, loc?.longitude, loc?.accuracy?.toDouble(), again = asks > 0)
                }
                r.exceptionOrNull()?.let { if (it is CancellationException) throw it }
                asks++
                people = r.getOrDefault(emptyList()).filter { it.id !in friendIds }
                status = r.exceptionOrNull()?.let { PistioServer.status(it) } ?: 200
                val pause = if (people.isEmpty()) search.pauseS(ms() / 1000.0, status) else null
                if (pause != null) delay((pause * 1000).toLong())
            } while (pause != null)
            if (people.isNotEmpty() || search.answered) {
                Diag.log("friends", "shake_answer", mapOf("found" to people.size, "ms" to ms(), "asks" to asks))
            } else {
                Diag.log("friends", "shake_failed", mapOf("status" to status, "ms" to ms(), "asks" to asks), "warn")
            }
            phase = when {
                people.isNotEmpty() -> { haptics.performHapticFeedback(HapticFeedbackType.LongPress); ShakePhase.Found(people) }
                search.answered -> ShakePhase.Nobody
                else -> ShakePhase.Failed
            }
        }
    }

    /** Re-reads the friends list from the server: true when [id] is a friend now. */
    suspend fun alreadyFriends(id: String): Boolean = runCatching {
        val st = vm.container.server.social()
        vm.social.apply(st)
        st.friends.any { it.id == id }
    }.getOrDefault(false)

    fun confirm(p: ShakePerson) {
        phase = ShakePhase.Confirming(p)
        scope.launch {
            val began = SystemClock.elapsedRealtime()
            val wait = AskAgain(AskAgain.CONFIRM_S)
            var st: SocialGraph?
            do {
                val r = runCatching { vm.container.server.pickShake(p.id) }
                r.exceptionOrNull()?.let { if (it is CancellationException) throw it }
                st = r.getOrNull()
                val status = r.exceptionOrNull()?.let { PistioServer.status(it) } ?: 200
                val pause = if (st == null) wait.pauseS((SystemClock.elapsedRealtime() - began) / 1000.0, status) else null
                if (pause != null) delay((pause * 1000).toLong())
            } while (pause != null)
            phase = when {
                st != null -> { vm.social.apply(st); haptics.performHapticFeedback(HapticFeedbackType.LongPress); ShakePhase.Friends(p.name) }
                // The answer can get lost (poor signal on a lift, a server hiccup) after the friendship
                // was made: check the friends list before saying it failed.
                alreadyFriends(p.id) -> ShakePhase.Friends(p.name)
                wait.answered -> ShakePhase.Declined(p.name)
                else -> ShakePhase.Failed
            }
            Diag.log("friends", "shake_confirmed", mapOf("result" to when (phase) {
                is ShakePhase.Friends -> "friends"; is ShakePhase.Declined -> "not_confirmed"; else -> "failed"
            }))
        }
    }

    val currentPhase by rememberUpdatedState(phase)
    DisposableEffect(Unit) {
        val stop = listenForShakes(context) {
            // Shaking again after "nobody found" just works: no button to tap first while the friend is already shaking.
            when (currentPhase) {
                ShakePhase.Ready, ShakePhase.Nobody, ShakePhase.Failed, is ShakePhase.Declined -> shook("shake")
                else -> {}
            }
        }
        onDispose { stop() }
    }

    FullScreenDialog(onDismissRequest = onDismiss) {
        LightStatusBarIcons()
        val clock = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        BoxWithConstraints(Modifier.fillMaxSize().background(Brand.Night).navigationBarsPadding().padding(bottom = DialogFoot)) {
            // The picture stays, with the X on it; the words scroll under it when they have to: a small phone, large text.
            val room = maxHeight - clock
            // Smaller on a short phone, so that every way to add a friend is there without scrolling.
            val high = minOf(maxWidth * 0.8f, room * (if (LocalDensity.current.fontScale > 1.4f) 0.26f else if (room < 600.dp) 0.3f else 0.38f))
            ShakePicture(moment(phase), still = remember { !ValueAnimator.areAnimatorsEnabled() }, top = clock,
                modifier = Modifier.fillMaxWidth().height(high + clock).clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)))
            Column(
                Modifier.fillMaxWidth().padding(top = high + clock).verticalScroll(rememberScrollState()).heightIn(min = room - high)
                    .padding(horizontal = 24.dp).padding(bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Spacer(Modifier.weight(0.6f))
                Text(title(phase, sp), color = Color.White, fontFamily = PistioType.Display, fontSize = 30.sp, lineHeight = 36.sp, textAlign = TextAlign.Center)
                Text(subtitle(phase, sp), color = Color.White.copy(alpha = 0.8f), textAlign = TextAlign.Center)
                when (val p = phase) {
                    is ShakePhase.Found -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        p.people.forEach { person ->
                            Button(onClick = { Usage.tap("shake_pick_person"); confirm(person) }, modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    PersonAvatar(person.name, person.picture, 38)
                                    Text("  " + if (p.people.size == 1) sp.texts.addWithName(person.name) else person.name,
                                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    Icon(Icons.Filled.PersonAdd, null)
                                }
                            }
                        }
                        TextButton(onClick = { Usage.tap("shake_none_of_them"); phase = ShakePhase.Ready }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                            Text(sp.texts.noneOfThemShakeAgain, color = Color.White)
                        }
                    }
                    is ShakePhase.Friends -> Button(onClick = { Usage.tap("shake_done"); onDismiss() },
                        colors = ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy)) { Text(sp.texts.done) }
                    ShakePhase.Nobody, ShakePhase.Failed, is ShakePhase.Declined -> Button(onClick = { Usage.tap("shake_again"); phase = ShakePhase.Ready },
                        colors = ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy)) {
                        Text(sp.texts.shakeAgain)
                    }
                    ShakePhase.Ready -> TextButton(onClick = { Usage.tap("shake_tap_instead"); shook("tap") }) {
                        Text(sp.texts.tapInsteadOfShaking, color = Color.White.copy(alpha = 0.85f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                    else -> CircularProgressIndicator(color = Color.White)
                }
                Spacer(Modifier.weight(1f))
                if (phase !is ShakePhase.Friends) {
                    // Their own 48 dp each is room enough between them.
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        // Next to you but no Pistio yet: they scan this with the camera, install, and open it again.
                        TextButton(onClick = { Usage.tap("shake_show_qr"); qrLink = vm.social.createInvite(vm.userId, vm.settings.current.displayName, null, vm.map?.id).link }) {
                            Icon(Icons.Filled.QrCode, null, tint = Brand.Teal)
                            Spacer(Modifier.width(8.dp))
                            Text(sp.texts.theyDontHavePistioShow, color = Brand.Teal, fontWeight = FontWeight.Bold)
                        }
                        TextButton(onClick = { Usage.tap("shake_send_link"); onDismiss(); sendLink() }) {
                            Icon(Icons.Filled.Link, null, tint = Color.White)
                            Spacer(Modifier.width(8.dp))
                            Text(sp.texts.notNextToYouSend, color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            // The way out, in every state.
            IconButton(onClick = { Usage.tap("shake_close"); onDismiss() }, modifier = Modifier.align(Alignment.TopEnd).padding(top = clock).padding(8.dp).testTag("shake_close")) {
                // White, so it stands out from the night sky and the moving picture.
                Box(Modifier.size(40.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Close, sp.texts.close, tint = Brand.Night, modifier = Modifier.size(24.dp))
                }
            }
        }
    }
    // On top of the shake screen.
    qrLink?.let { InviteQrDialog(it, sp) { qrLink = null } }
}

/**
 * The shake screen of a page. Called by the page itself, never by a card on it: "Add your first friend" leaves the page
 * the moment there is a friend, and took the shake screen with it before it could say so.
 */
@Composable
fun ShakeHost(vm: AppViewModel, sp: Speech, shaking: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    if (shaking) ShakeDialog(vm, sp, onDismiss) { shareInvite(context, vm, sp, null) }
}

/** Makes a fresh invite and opens the share sheet with a ready-to-send message. */
internal fun shareInvite(context: Context, vm: AppViewModel, sp: Speech, group: SkiGroup?) {
    val r = vm.social.createInvite(vm.userId, vm.settings.current.displayName, group, vm.map?.id)
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Invites.message(r.invite, r.link, sp.lang))
        .putExtra(Intent.EXTRA_SUBJECT, sp.texts.skiWithMeOnPistio)
    Usage.shareOpened("invite")
    context.startActivity(Intent.createChooser(send, sp.texts.inviteWith))
}

@Composable
internal fun InviteQrDialog(link: String, sp: Speech, onDismiss: () -> Unit) {
    TrackScreen("invite_qr")
    val bitmap = remember(link) { qrBitmap(link) }
    androidx.compose.material3.AlertDialog(onDismissRequest = onDismiss,
        title = { Text(sp.texts.scanWithTheCamera) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                androidx.compose.foundation.Image(bitmap.asImageBitmap(), null,
                    filterQuality = androidx.compose.ui.graphics.FilterQuality.None,
                    modifier = Modifier.size(260.dp).background(Color.White).padding(12.dp))
                Text(sp.texts.yourFriendPointsTheirPhone)
            }
        },
        confirmButton = { TextButton(onClick = { Usage.tap("qr_done"); onDismiss() }) { Text(sp.texts.done) } })
}

private fun qrBitmap(text: String): android.graphics.Bitmap {
    val m = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0,
        mapOf(com.google.zxing.EncodeHintType.MARGIN to 1, com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M))
    val bmp = android.graphics.Bitmap.createBitmap(m.width, m.height, android.graphics.Bitmap.Config.RGB_565)
    for (x in 0 until m.width) for (y in 0 until m.height) bmp.setPixel(x, y, if (m.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
    return bmp
}

/** What the picture shows: a friend appears for real only once they are one. */
private fun moment(p: ShakePhase): ShakeMoment = when (p) {
    ShakePhase.Ready -> ShakeMoment.SHOW
    ShakePhase.Searching -> ShakeMoment.LOOKING
    is ShakePhase.Friends -> ShakeMoment.FRIENDS
    is ShakePhase.Found, is ShakePhase.Confirming, ShakePhase.Nobody, is ShakePhase.Declined, ShakePhase.Failed -> ShakeMoment.REST
}

private fun title(p: ShakePhase, sp: Speech): String = when (p) {
    ShakePhase.Ready -> sp.texts.shakeTogether
    ShakePhase.Searching -> sp.texts.looking
    is ShakePhase.Found -> if (p.people.size == 1) sp.texts.found(p.people[0].name)
        else sp.texts.whosYourFriend
    is ShakePhase.Confirming -> sp.texts.waitingForWithName(p.person.name)
    is ShakePhase.Friends -> sp.texts.youAndAreFriends(p.name)
    ShakePhase.Nobody -> sp.texts.nobodyFound
    is ShakePhase.Declined -> sp.texts.didntConfirm(p.name)
    ShakePhase.Failed -> sp.texts.noConnection
}

private fun subtitle(p: ShakePhase, sp: Speech): String = when (p) {
    ShakePhase.Ready -> sp.texts.bothOfYouOpenThis
    ShakePhase.Searching -> sp.texts.keepThisScreenOpenFor
    is ShakePhase.Found -> if (p.people.size == 1) sp.texts.tapToConfirmTheyConfirm
        else sp.texts.severalPeopleShookAtThe
    is ShakePhase.Confirming -> sp.texts.theyNeedToConfirmYou
    is ShakePhase.Friends -> sp.texts.youCanSeeEachOther
    ShakePhase.Nobody -> sp.texts.shakeAtTheSameMoment
    is ShakePhase.Declined -> sp.texts.shakeAgainOrSendA
    ShakePhase.Failed -> sp.texts.checkYourInternetAndTry
}

/** The freshest last-known position (no new fix needed), or null without permission. */
private fun lastLocation(context: Context): Location? = try {
    val lm = context.getSystemService(LocationManager::class.java)
    lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }
        .filter { System.currentTimeMillis() - it.time < 10 * 60_000 }
        .maxByOrNull { it.time }
} catch (e: SecurityException) { null }

/** Calls [onShake] once per shake (three strong jolts within a second). Returns a stop function. */
private fun listenForShakes(context: Context, onShake: () -> Unit): () -> Unit {
    val sm = context.getSystemService(SensorManager::class.java) ?: return {}
    val sensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return {}
    val counter = ShakeCounter()
    val listener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val (x, y, z) = Triple(e.values[0], e.values[1], e.values[2])
            val g = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
            if (counter.feed(g.toDouble(), SystemClock.elapsedRealtime() / 1000.0)) onShake()
        }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }
    sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
    return {
        sm.unregisterListener(listener)
        // A shake too gentle to count shows here and nowhere else.
        Diag.log("friends", "shake_felt", mapOf("shakes" to counter.shakeCount, "jolts" to counter.joltCount,
            "strongest_g" to Math.round(counter.strongest * 10) / 10.0))
    }
}
