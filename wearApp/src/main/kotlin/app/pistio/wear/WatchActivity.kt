package app.pistio.wear

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.GroupOff
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.TurnSlightLeft
import androidx.compose.material.icons.filled.TurnSlightRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import app.pistio.core.guidance.Turn
import app.pistio.core.guidance.VoiceGuide
import app.pistio.core.map.LiftKind
import app.pistio.core.watch.WatchState
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val BrandBlue = Color(0xFF0045FB)
private val BrandTeal = Color(0xFF00D8CC)
private val BrandNavy = Color(0xFF051840)

class WatchActivity : ComponentActivity() {
    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (result.resultCode == Activity.RESULT_OK && !text.isNullOrBlank()) {
            lifecycleScope.launch { PhoneLink.sendVoice(this@WatchActivity, text) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val state by PhoneLink.state.collectAsState()
            val connected by PhoneLink.connected.collectAsState()
            val scope = rememberCoroutineScope()
            LaunchedEffect(Unit) { PhoneLink.refresh(this@WatchActivity) }
            LaunchedEffect(state.navigating) {
                if (state.navigating) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            MaterialTheme {
                Scaffold(timeText = { TimeText() }) {
                    WatchScreen(
                        state = state,
                        connected = connected,
                        onMic = { listen() },
                        onAction = { action -> scope.launch { PhoneLink.sendAction(this@WatchActivity, action) } },
                    )
                }
            }
        }
    }

    private fun listen() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, PhoneLink.state.value.texts.whereTo)
        runCatching { speech.launch(intent) }
    }
}

@Composable
private fun WatchScreen(state: WatchState, connected: Boolean, onMic: () -> Unit, onAction: (String) -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        when {
            !connected -> Message(state.texts.openPistioOnYourPhone)
            !state.signedIn -> Message(state.texts.signInOnYourPhone)
            state.navigating -> Navigating(state)
            state.groupWaiting -> Group(state)
            else -> Idle(state, onAction)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallButton(Icons.Filled.Mic, state.texts.speak, BrandBlue, onMic)
            if (connected && state.signedIn && !state.navigating) {
                if (state.groupWaiting) SmallButton(Icons.Filled.GroupOff, state.texts.stopWaiting, Color.DarkGray) { onAction("GROUP_STOP") }
                else SmallButton(Icons.Filled.Groups, state.texts.waitForTheGroup, BrandNavy) { onAction("GROUP_START") }
            }
            when {
                state.navigating -> SmallButton(Icons.Filled.Close, state.texts.stopNavigation, Color.DarkGray) { onAction("STOP_NAVIGATION") }
                state.recording -> SmallButton(Icons.Filled.Stop, state.texts.stopRecording, Color(0xFFD32F2F)) { onAction("STOP_RECORDING") }
                connected && state.signedIn -> SmallButton(Icons.Filled.FiberManualRecord, state.texts.record, BrandNavy) { onAction("START_RECORDING") }
            }
        }
    }
}

@Composable
private fun Message(text: String) = Text(text, textAlign = TextAlign.Center, style = MaterialTheme.typography.body1)

@Composable
private fun Navigating(s: WatchState) {
    if (s.offRoute) {
        Text(s.texts.offRoute, color = Color(0xFFFFB300), fontWeight = FontWeight.Bold)
        return
    }
    if (s.rerouting) Text(s.texts.rerouting, color = Color(0xFFFFB300), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.caption1)
    // Following a friend's shared ride: who, and where to.
    s.following?.let { Text(it, color = BrandTeal, textAlign = TextAlign.Center, maxLines = 2, style = MaterialTheme.typography.caption3) }
    Icon(turnIcon(s.nextTurn), contentDescription = null, tint = BrandTeal, modifier = Modifier.size(40.dp))
    s.distanceToNext?.let {
        Text("${VoiceGuide.roundDistance(it)} m", fontSize = 22.sp, fontWeight = FontWeight.Bold)
    }
    Text(
        s.nextShort ?: s.nextText ?: s.texts.followTheRoute,
        textAlign = TextAlign.Center,
        maxLines = 2,
        style = MaterialTheme.typography.caption1,
        modifier = Modifier.fillMaxWidth(),
    )
    s.remainingSeconds?.let {
        Text("${(it / 60).roundToInt().coerceAtLeast(1)} min " + (s.destination?.let { d -> s.texts.to + d } ?: s.texts.toGo), style = MaterialTheme.typography.caption3, color = Color.LightGray)
    }
    // Only what's still ahead: lines drop off as they're done.
    s.upcoming.drop(1).take(3).forEach {
        Text(s.texts.thenPart + it, style = MaterialTheme.typography.caption3, color = Color.LightGray, maxLines = 1, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Group(s: WatchState) {
    Text(
        if (s.groupHere == s.groupTotal) s.texts.everyoneHereWithYou else s.texts.ofHere(members = s.groupHere, count = s.groupTotal),
        fontWeight = FontWeight.Bold, color = BrandTeal,
    )
    s.groupTogetherIn?.takeIf { it > 0 }?.let {
        Text(s.texts.allIn + " ~${(it / 60).roundToInt().coerceAtLeast(1)} min", fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
    s.groupConcern?.let { Text(it, color = Color(0xFFFF8A80), textAlign = TextAlign.Center, style = MaterialTheme.typography.caption1) }
}

@Composable
private fun Idle(s: WatchState, onAction: (String) -> Unit) {
    Text(s.resort ?: "Pistio", fontWeight = FontWeight.Bold, color = BrandTeal)
    if (s.recording) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            // On a lift: that lift's icon (a gondola, a chair…), the same outline as on the phone's map.
            s.lift?.let { Icon(liftIcon(LiftKind.fromKey(it)), contentDescription = null, tint = BrandTeal, modifier = Modifier.size(18.dp)) }
            Text(
                s.status ?: if (s.paused) s.texts.paused else when (s.activity) { "LIFT" -> s.texts.onTheChairlift; "SKIING" -> s.texts.onTheSlope; else -> s.texts.isRecording },
                style = MaterialTheme.typography.caption1,
            )
        }
        Text("${s.runs} ${if (s.runs == 1) s.texts.oneRunLower else s.texts.runsLower} · ${"%.1f".format(s.skiedMetres / 1000)} km", style = MaterialTheme.typography.body2)
        Text("↓ ${s.verticalMetres.roundToInt()} m · ${s.texts.maxShort} ${(s.topSpeed * 3.6).roundToInt()} km/h", style = MaterialTheme.typography.caption3, color = Color.LightGray)
        Spacer(Modifier.height(4.dp))
        if (s.paused) SmallButton(Icons.Filled.PlayArrow, s.texts.resumeRecording, BrandNavy) { onAction("RESUME_RECORDING") }
        else SmallButton(Icons.Filled.Pause, s.texts.pauseRecording, Color.DarkGray) { onAction("PAUSE_RECORDING") }
    } else {
        Text(s.texts.sayTakeMeToSlope, textAlign = TextAlign.Center, style = MaterialTheme.typography.caption2, color = Color.LightGray)
    }
}

@Composable
private fun SmallButton(icon: ImageVector, label: String, color: Color, onClick: () -> Unit) {
    Button(onClick = onClick, colors = ButtonDefaults.buttonColors(backgroundColor = color), modifier = Modifier.size(ButtonDefaults.SmallButtonSize)) {
        Icon(icon, contentDescription = label)
    }
}

/** The shared lift outlines ([app.pistio.core.map.LiftIcons]) as vectors, built once each. */
private val liftIcons: Map<LiftKind, ImageVector> = LiftKind.entries.associateWith { k ->
    ImageVector.Builder(name = "lift_${k.key}", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(addPathNodes(k.iconPath), fill = SolidColor(Color.White))
        .build()
}

private fun liftIcon(kind: LiftKind): ImageVector = liftIcons.getValue(kind)

private fun turnIcon(turn: Turn?): ImageVector = when (turn) {
    Turn.LEFT -> Icons.Filled.TurnLeft
    Turn.RIGHT -> Icons.Filled.TurnRight
    Turn.KEEP_LEFT -> Icons.Filled.TurnSlightLeft
    Turn.KEEP_RIGHT -> Icons.Filled.TurnSlightRight
    Turn.STRAIGHT -> Icons.Filled.ArrowUpward
    null -> Icons.AutoMirrored.Filled.ArrowForward
}
