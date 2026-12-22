package app.pistio.android.ui

import app.pistio.android.data.tr
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.nativeCanvas

import android.app.Activity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.exceptions.GetCredentialCancellationException
import app.pistio.android.AppViewModel
import app.pistio.android.BuildConfig
import app.pistio.android.R
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp

/** The website's night sky: navy gradient, a scatter of stars, two faint ridges. */
@Composable
fun NightSky(modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier.fillMaxSize()) {
        drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Brand.Night, Brand.Navy, Color(0xFF0A2F9E))))
        val rnd = java.util.Random(7)
        repeat(70) {
            val x = rnd.nextFloat() * size.width
            val y = rnd.nextFloat() * size.height * 0.6f
            drawCircle(Color.White.copy(alpha = 0.25f + rnd.nextFloat() * 0.55f), radius = (0.5f + rnd.nextFloat() * 1.3f) * density, center = androidx.compose.ui.geometry.Offset(x, y))
        }
        listOf(0.62f to listOf(0.18f to -0.10f, 0.34f to -0.02f, 0.55f to -0.16f, 0.78f to -0.05f, 1f to -0.11f),
            0.74f to listOf(0.12f to -0.04f, 0.40f to -0.12f, 0.63f to -0.03f, 0.86f to -0.10f, 1f to -0.02f)).forEachIndexed { i, (base, peaks) ->
            val p = androidx.compose.ui.graphics.Path()
            p.moveTo(0f, size.height * base)
            peaks.forEach { (px, dy) -> p.lineTo(size.width * px, size.height * (base + dy)) }
            p.lineTo(size.width, size.height); p.lineTo(0f, size.height); p.close()
            drawPath(p, Color.White.copy(alpha = if (i == 0) 0.035f else 0.05f))
        }
    }
}

/** "Powered by" + La Monitori's logo on a white tile (their colours, readable on navy). */
@Composable
fun PoweredByLaMonitori(dark: Boolean = true, modifier: Modifier = Modifier) {
    Row(modifier.semantics(mergeDescendants = true) { contentDescription = "Powered by La Monitori" },
        verticalAlignment = Alignment.CenterVertically) {
        Text("POWERED BY", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp,
            color = if (dark) Color.White.copy(alpha = 0.7f) else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.background(Color.White, RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 5.dp)) {
            Image(painterResource(R.drawable.lamonitori), contentDescription = null, Modifier.height(30.dp))
        }
    }
}

/** Cold-start splash (about 1.2 s): logo, tagline, "powered by La Monitori". */
@Composable
fun SplashScreen() {
    LightStatusIcons()
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val a by androidx.compose.animation.core.animateFloatAsState(if (shown) 1f else 0f, androidx.compose.animation.core.tween(500), label = "splash")
    Box(Modifier.fillMaxSize()) {
        NightSky()
        Column(Modifier.fillMaxSize().padding(bottom = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(1f))
            Image(painterResource(R.drawable.pistio_logo), "Pistio", Modifier.height(60.dp).graphicsLayer { alpha = a; scaleX = 0.85f + 0.15f * a; scaleY = scaleX },
                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.White))
            Spacer(Modifier.height(18.dp))
            Text(tr("YOUR CREW. YOUR RUNS.", "GAȘCA TA. PÂRTIA TA."), fontFamily = PistioType.Display, fontSize = 22.sp,
                style = androidx.compose.ui.text.TextStyle(brush = Brand.glow), modifier = Modifier.graphicsLayer { alpha = a }.obliqueLikeTheSite())
            Spacer(Modifier.weight(1f))
            PoweredByLaMonitori(modifier = Modifier.graphicsLayer { alpha = a; translationY = (1 - a) * 30f })
        }
    }
}

/** Sign in with Google, on the website's night sky with its poster headline. */
@Composable
fun SignInScreen(vm: AppViewModel) {
    TrackScreen("sign_in")
    LightStatusIcons()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        NightSky()
        // Short phones (a 5" 1080x1920, big font sizes): the headline and buttons don't fit, so the page scrolls and
        // the stretchy gaps become fixed ones. Otherwise Sign in would sit below the screen's edge, out of reach.
        val short = maxHeight < 800.dp
        Column(Modifier.fillMaxSize().then(if (short) Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()) else Modifier)
            .systemBarsPadding().padding(horizontal = 28.dp, vertical = 16.dp)) {
            Image(painterResource(R.drawable.pistio_logo), contentDescription = "Pistio", Modifier.height(40.dp),
                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.White))
            Spacer(if (short) Modifier.height(24.dp) else Modifier.weight(1f))
            Text(tr("SKI & SNOWBOARD COMPANION", "PENTRU SCHI ȘI SNOWBOARD"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp, color = Brand.Teal)
            Spacer(Modifier.height(30.dp))
            val big = androidx.compose.ui.text.TextStyle(fontFamily = PistioType.Display, fontSize = if (short) 48.sp else 60.sp,
                lineHeight = if (short) 50.sp else 62.sp)
            Column(Modifier.obliqueLikeTheSite()) {
                Text(tr("YOUR CREW.", "GAȘCA TA."), style = big, color = Color.White, maxLines = 1)
                Text(tr("YOUR RUNS.", "PÂRTIA TA."), style = big.copy(brush = Brand.glow), maxLines = 1)
                Text(tr("THE WHOLE", "TOT"), style = big, color = Color.White, maxLines = 1)
                Text(tr("MOUNTAIN.", "MUNTELE."), style = big, color = Color.White, maxLines = 1)
            }
            Spacer(Modifier.height(14.dp))
            Text(tr("Record your day, get voice directions to any slope, and always know where your friends are.", "Îți înregistrezi ziua, vocea te duce la orice pârtie și știi mereu pe unde-ți sunt prietenii."),
                style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = 0.8f))
            Spacer(if (short) Modifier.height(24.dp) else Modifier.weight(1f))
            if (busy) {
                CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally), color = Color.White)
            } else {
                // Google's guidelines: white button, Google "G", "Sign in with Google".
                androidx.compose.material3.Button(
                    onClick = {
                        error = null
                        busy = true
                        scope.launch {
                            vm.account.signIn(context as Activity).onFailure { e ->
                                if (e !is GetCredentialCancellationException) error = e.message
                            }
                            busy = false
                        }
                    },
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF1F1F1F)),
                    shape = RoundedCornerShape(26.dp),
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    GoogleG()
                    Spacer(Modifier.width(10.dp))
                    Text(tr("Sign in with Google", "Continuă cu Google"), fontWeight = FontWeight.Medium, fontSize = 17.sp)
                }
            }
            val note by vm.account.signInNote.collectAsStateWithLifecycle()
            (error ?: note)?.let { Text(it, color = Color(0xFFFFB3A6), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) }
            // Store reviewers can't use Google sign-in: a quiet email/password way in for them.
            var reviewOpen by remember { mutableStateOf(false) }
            val ro = vm.container.speech().lang == app.pistio.core.i18n.Lang.RO
            TextButton(onClick = { reviewOpen = true }, enabled = !busy, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(if (ro) "Evaluator? Conectare cu email" else "App reviewer? Sign in with email",
                    style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.55f))
            }
            if (reviewOpen) ReviewerSignInDialog(vm, ro) { reviewOpen = false }
            if (BuildConfig.DEBUG || BuildConfig.TEST_HOOKS) TextButton(onClick = { vm.account.signInDeveloper() }, Modifier.align(Alignment.CenterHorizontally)) {
                Text("Developer sign-in (debug builds only)", color = Color.White.copy(alpha = 0.7f))
            }
            Text(tr("While you ski, friends at the same ski area as you see where you are. Off anytime in Settings.", "Cât schiezi, prietenii din aceeași zonă de schi văd unde ești. Oprești oricând din Setări."),
                style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.75f), textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
            PoweredByLaMonitori(modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 18.dp))
        }
    }
}

/** Email and password for the store reviewer account; errors show under the fields. */
@Composable
private fun ReviewerSignInDialog(vm: AppViewModel, ro: Boolean, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val submit = {
        if (!busy && email.isNotBlank() && password.isNotEmpty()) {
            busy = true
            error = null
            scope.launch {
                vm.account.signInReview(email, password, ro)
                    .onSuccess { onDismiss() }
                    .onFailure { error = it.message }
                busy = false
            }
        }
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (ro) "Conectare evaluator" else "Reviewer sign-in") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                androidx.compose.material3.OutlinedTextField(
                    value = email, onValueChange = { email = it; error = null }, singleLine = true, enabled = !busy,
                    label = { Text("Email") }, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Email, imeAction = androidx.compose.ui.text.input.ImeAction.Next),
                )
                androidx.compose.material3.OutlinedTextField(
                    value = password, onValueChange = { password = it; error = null }, singleLine = true, enabled = !busy,
                    label = { Text(if (ro) "Parolă" else "Password") }, modifier = Modifier.fillMaxWidth(),
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { submit() }),
                    isError = error != null,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = { submit() }, enabled = !busy && email.isNotBlank() && password.isNotEmpty()) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text(if (ro) "Conectare" else "Sign in")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(if (ro) "Anulează" else "Cancel") } },
    )
}

/** The four-colour Google "G" mark, drawn so no extra asset is needed. */
@Composable
private fun GoogleG() {
    androidx.compose.foundation.Canvas(Modifier.size(18.dp)) {
        val stroke = size.minDimension * 0.22f
        val inset = stroke / 2
        val arc = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
        val tl = androidx.compose.ui.geometry.Offset(inset, inset)
        val style = androidx.compose.ui.graphics.drawscope.Stroke(stroke)
        drawArc(Color(0xFFEA4335), -150f, 105f, false, tl, arc, style = style)   // red, top
        drawArc(Color(0xFFFBBC05), 150f, 60f, false, tl, arc, style = style)     // yellow, left
        drawArc(Color(0xFF34A853), 45f, 105f, false, tl, arc, style = style)     // green, bottom
        drawArc(Color(0xFF4285F4), -45f, 90f, false, tl, arc, style = style)     // blue, right
        drawRect(Color(0xFF4285F4), androidx.compose.ui.geometry.Offset(size.width / 2, size.height / 2 - stroke / 2),
            androidx.compose.ui.geometry.Size(size.width / 2, stroke))
    }
}

/** The website's headline slant (`transform: skewY(-4deg)`, origin left): the line climbs to the right. */
fun Modifier.obliqueLikeTheSite(): Modifier = this.drawWithContent {
    val c = drawContext.canvas.nativeCanvas
    c.save(); c.skew(0f, kotlin.math.tan(Math.toRadians(-4.0)).toFloat()); drawContent(); c.restore()
}

/** White clock and battery while a dark screen (sign-in, splash) shows; the app's usual setting comes back after. */
@androidx.compose.runtime.Composable
fun LightStatusIcons() {
    val view = androidx.compose.ui.platform.LocalView.current
    if (view.isInEditMode) return
    androidx.compose.runtime.DisposableEffect(Unit) {
        val window = (view.context as? android.app.Activity)?.window
        val c = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        val before = c?.isAppearanceLightStatusBars
        c?.isAppearanceLightStatusBars = false
        onDispose { if (before != null) c.isAppearanceLightStatusBars = before }
    }
}
