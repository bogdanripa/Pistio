package app.pistio.android.ui

import android.content.Context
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.pistio.android.AppViewModel
import app.pistio.android.data.PistioServer
import app.pistio.core.i18n.Speech
import kotlinx.coroutines.launch
import kotlin.math.sqrt

private sealed interface ShakePhase {
    data object Ready : ShakePhase
    data object Searching : ShakePhase
    data class Found(val people: List<PistioServer.ShakePerson>) : ShakePhase
    data class Confirming(val person: PistioServer.ShakePerson) : ShakePhase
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
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf<ShakePhase>(ShakePhase.Ready) }
    var qrLink by remember { mutableStateOf<String?>(null) }

    fun shook() {
        phase = ShakePhase.Searching
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        val loc = lastLocation(context)
        scope.launch {
            runCatching { vm.container.connectServer(null) }
            phase = try {
                // Already friends: leave them out silently (the server does too); one new person left goes straight to confirm.
                val friendIds = vm.container.social.graph.value.friends.map { it.id }.toSet()
                val people = vm.container.server.shake(loc?.latitude, loc?.longitude, loc?.accuracy?.toDouble())
                    .filter { it.id !in friendIds }
                if (people.isEmpty()) ShakePhase.Nobody else ShakePhase.Found(people)
            } catch (e: Exception) { ShakePhase.Failed }
        }
    }

    /** Re-reads the friends list from the server: true when [id] is a friend now. */
    suspend fun alreadyFriends(id: String): Boolean = runCatching {
        val st = vm.container.server.social()
        vm.social.apply(st)
        st.friends.any { it.id == id }
    }.getOrDefault(false)

    fun confirm(p: PistioServer.ShakePerson) {
        phase = ShakePhase.Confirming(p)
        scope.launch {
            phase = try {
                val st = vm.container.server.pickShake(p.id)
                if (st != null) { vm.social.apply(st); haptics.performHapticFeedback(HapticFeedbackType.LongPress); ShakePhase.Friends(p.name) }
                else if (alreadyFriends(p.id)) ShakePhase.Friends(p.name) else ShakePhase.Declined(p.name)
            } catch (e: Exception) {
                // The answer can get lost (poor signal on a lift, a server hiccup) after the friendship
                // was made: check the friends list before saying it failed.
                if (alreadyFriends(p.id)) ShakePhase.Friends(p.name) else ShakePhase.Failed
            }
        }
    }

    val currentPhase by rememberUpdatedState(phase)
    DisposableEffect(Unit) {
        val stop = listenForShakes(context) { if (currentPhase == ShakePhase.Ready) shook() }
        onDispose { stop() }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(Brand.hero).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Spacer(Modifier.weight(0.6f))
            Text(title(phase, sp), color = Color.White, fontFamily = PistioType.Display, fontSize = 30.sp, textAlign = TextAlign.Center)
            Text(subtitle(phase, sp), color = Color.White.copy(alpha = 0.8f), textAlign = TextAlign.Center)
            when (val p = phase) {
                is ShakePhase.Found -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    p.people.forEach { person ->
                        Button(onClick = { confirm(person) }, modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                PersonAvatar(person.name, person.picture, 38)
                                Text("  " + if (p.people.size == 1) sp.t("Add ${person.name}", "Adaugă pe ${person.name}") else person.name,
                                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                Icon(Icons.Filled.PersonAdd, null)
                            }
                        }
                    }
                    TextButton(onClick = { phase = ShakePhase.Ready }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text(sp.t("None of them, shake again", "Niciunul, scutură din nou"), color = Color.White)
                    }
                }
                is ShakePhase.Friends -> Button(onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy)) { Text(sp.t("Done", "Gata")) }
                ShakePhase.Nobody, ShakePhase.Failed, is ShakePhase.Declined -> Button(onClick = { phase = ShakePhase.Ready },
                    colors = ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy)) {
                    Text(sp.t("Shake again", "Scutură din nou"))
                }
                ShakePhase.Ready -> TextButton(onClick = { shook() }) {
                    Text(sp.t("Tap instead of shaking", "Atinge în loc să scuturi"), color = Color.White.copy(alpha = 0.85f))
                }
                else -> CircularProgressIndicator(color = Color.White)
            }
            Spacer(Modifier.weight(1f))
            if (phase !is ShakePhase.Friends) {
                // Next to you but no Pistio yet: they scan this with the camera, install, and open it again.
                TextButton(onClick = { qrLink = vm.social.createInvite(vm.userId, vm.settings.current.displayName, null, vm.map?.id).link }) {
                    Icon(Icons.Filled.QrCode, null, tint = Brand.Teal)
                    Text("  " + sp.t("They don't have Pistio? Show a QR code", "N-are Pistio? Arată un cod QR"), color = Brand.Teal, fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = { onDismiss(); sendLink() }) {
                    Icon(Icons.Filled.Link, null, tint = Color.White)
                    Text("  " + sp.t("Not next to you? Send a link", "Nu e lângă tine? Trimite un link"), color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    // On top of the shake screen.
    qrLink?.let { InviteQrDialog(it, sp) { qrLink = null } }
}

@Composable
internal fun InviteQrDialog(link: String, sp: Speech, onDismiss: () -> Unit) {
    val bitmap = remember(link) { qrBitmap(link) }
    androidx.compose.material3.AlertDialog(onDismissRequest = onDismiss,
        title = { Text(sp.t("Scan with the camera", "Scanează cu camera")) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                androidx.compose.foundation.Image(bitmap.asImageBitmap(), null,
                    filterQuality = androidx.compose.ui.graphics.FilterQuality.None,
                    modifier = Modifier.size(260.dp).background(Color.White).padding(12.dp))
                Text(sp.t("Your friend points their phone camera at this code. Without Pistio they get the download page; once it's installed, they open the link again (or scan again) and you're friends on both phones.",
                    "Prietenul tău îndreaptă camera telefonului spre cod. Fără Pistio ajunge la pagina de descărcare; după instalare deschide din nou linkul (sau scanează iar) și sunteți prieteni pe ambele telefoane."))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(sp.t("Done", "Gata")) } })
}

private fun qrBitmap(text: String): android.graphics.Bitmap {
    val m = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0,
        mapOf(com.google.zxing.EncodeHintType.MARGIN to 1, com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M))
    val bmp = android.graphics.Bitmap.createBitmap(m.width, m.height, android.graphics.Bitmap.Config.RGB_565)
    for (x in 0 until m.width) for (y in 0 until m.height) bmp.setPixel(x, y, if (m.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
    return bmp
}

private fun title(p: ShakePhase, sp: Speech): String = when (p) {
    ShakePhase.Ready -> sp.t("Shake together", "Scuturați împreună")
    ShakePhase.Searching -> sp.t("Looking…", "Căutăm…")
    is ShakePhase.Found -> if (p.people.size == 1) sp.t("Found ${p.people[0].name}", "L-am găsit pe ${p.people[0].name}")
        else sp.t("Who's your friend?", "Cine e prietenul tău?")
    is ShakePhase.Confirming -> sp.t("Waiting for ${p.person.name}", "Așteptăm pe ${p.person.name}")
    is ShakePhase.Friends -> sp.t("You and ${p.name} are friends", "Tu și ${p.name} sunteți prieteni")
    ShakePhase.Nobody -> sp.t("Nobody found", "N-am găsit pe nimeni")
    is ShakePhase.Declined -> sp.t("${p.name} didn't confirm", "${p.name} n-a confirmat")
    ShakePhase.Failed -> sp.t("No connection", "Fără conexiune")
}

private fun subtitle(p: ShakePhase, sp: Speech): String = when (p) {
    ShakePhase.Ready -> sp.t("Both of you open this screen and shake your phones at the same time. Android or iPhone, it doesn't matter.",
        "Deschideți amândoi ecranul acesta și scuturați telefoanele în același timp. Android sau iPhone, nu contează.")
    ShakePhase.Searching -> sp.t("Keep this screen open for a few seconds.", "Ține ecranul deschis câteva secunde.")
    is ShakePhase.Found -> if (p.people.size == 1) sp.t("Tap to confirm. They confirm on their phone too.", "Atinge ca să confirmi. Confirmă și el pe telefonul lui.")
        else sp.t("Several people shook at the same time. Pick yours.", "Au scuturat mai mulți în același timp. Alege-l pe al tău.")
    is ShakePhase.Confirming -> sp.t("They need to confirm you on their phone.", "Trebuie să te confirme și el pe telefonul lui.")
    is ShakePhase.Friends -> sp.t("You can see each other on the map now.", "Acum vă vedeți pe hartă.")
    ShakePhase.Nobody -> sp.t("Shake at the same moment, standing next to each other.", "Scuturați în același moment, unul lângă altul.")
    is ShakePhase.Declined -> sp.t("Shake again, or send a link instead.", "Scuturați din nou sau trimite un link.")
    ShakePhase.Failed -> sp.t("Check your internet and try again.", "Verifică internetul și încearcă din nou.")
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
    val peaks = ArrayDeque<Long>()
    var above = false
    var lastShake = 0L
    val listener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val (x, y, z) = Triple(e.values[0], e.values[1], e.values[2])
            val g = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
            val now = SystemClock.elapsedRealtime()
            if (g > 2.2f) { if (!above) { peaks.addLast(now); above = true } } else if (g < 1.5f) above = false
            while (peaks.isNotEmpty() && now - peaks.first() > 1000) peaks.removeFirst()
            if (peaks.size >= 3 && now - lastShake > 3000) { peaks.clear(); lastShake = now; onShake() }
        }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }
    sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
    return { sm.unregisterListener(listener) }
}
